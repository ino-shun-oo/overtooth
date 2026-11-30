#include "board.h"
#include "audio_session.h"

#include <stdatomic.h>
#include <stdlib.h>
#include <string.h>

#include "driver/i2c_master.h"
#include "driver/i2s_std.h"
#include "esp_attr.h"
#include "esp_codec_dev.h"
#include "esp_codec_dev_defaults.h"
#include "es8388_codec.h"
#include "esp_log.h"
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/queue.h"
#include "freertos/task.h"
#include "sdkconfig.h"

enum { MEDIA_CHUNK = 256, MEDIA_CAPACITY = 8, MIC_CAPACITY = 3 };

typedef struct {
    uint32_t epoch, timestamp;
    unsigned rate, frames;
    int16_t pcm[2 * MEDIA_CHUNK];
} media_chunk;

static i2s_chan_handle_t tx, rx;
static QueueHandle_t media_queue, mic_queue;
static StaticQueue_t media_control, mic_control;
EXT_RAM_BSS_ATTR static uint8_t media_storage[MEDIA_CAPACITY * sizeof(media_chunk)];
static uint8_t mic_storage[MIC_CAPACITY * sizeof(board_mic_block)];
static atomic_uint media_epoch, capture_epoch;
static ot_audio_session audio;
static int16_t adc[OT_STEREO_SAMPLES];
static uint64_t capture_us;
static bool capture_ok, capture_delivered, wired;
static uint32_t next_mic_index, current_capture;
static unsigned wired_ticks, wired_left, wired_right;
static int16_t wired_output[OT_STEREO_SAMPLES];

static void i2s_setup(void)
{
    i2s_chan_config_t channel = I2S_CHANNEL_DEFAULT_CONFIG(I2S_NUM_0, I2S_ROLE_MASTER);
    channel.dma_desc_num = 3;
    channel.dma_frame_num = 240;
    ESP_ERROR_CHECK(i2s_new_channel(&channel, &tx, &rx));
    i2s_std_config_t pins = {
        .clk_cfg = I2S_STD_CLK_DEFAULT_CONFIG(OT_CODEC_RATE),
        .slot_cfg = I2S_STD_PHILIPS_SLOT_DEFAULT_CONFIG(I2S_DATA_BIT_WIDTH_16BIT, I2S_SLOT_MODE_STEREO),
        .gpio_cfg = {.mclk = GPIO_NUM_0, .bclk = GPIO_NUM_5, .ws = GPIO_NUM_25,
                     .dout = GPIO_NUM_26, .din = GPIO_NUM_35},
    };
    ESP_ERROR_CHECK(i2s_channel_init_std_mode(tx, &pins));
    ESP_ERROR_CHECK(i2s_channel_init_std_mode(rx, &pins));
    i2c_master_bus_config_t bus = {
        .i2c_port = I2C_NUM_0, .sda_io_num = GPIO_NUM_18, .scl_io_num = GPIO_NUM_23,
        .clk_source = I2C_CLK_SRC_DEFAULT, .glitch_ignore_cnt = 7,
        .flags.enable_internal_pullup = true,
    };
    i2c_master_bus_handle_t handle;
    ESP_ERROR_CHECK(i2c_new_master_bus(&bus, &handle));
    audio_codec_i2c_cfg_t ctrl = {
        .addr = ES8388_CODEC_DEFAULT_ADDR, .bus_handle = handle, .clock_speed_hz = 400000,
    };
    audio_codec_i2s_cfg_t data = {.port = 0, .rx_handle = rx, .tx_handle = tx};
    es8388_codec_cfg_t es8388 = {
        .ctrl_if = audio_codec_new_i2c_ctrl(&ctrl),
        .codec_mode = ESP_CODEC_DEV_WORK_MODE_BOTH,
        .pa_pin = -1,  /* Use headphone output for first trials. */
    };
    const audio_codec_data_if_t *data_if = audio_codec_new_i2s_data(&data);
    if (!es8388.ctrl_if || !data_if) {
        ESP_ERROR_CHECK(ESP_ERR_NO_MEM);
    }
    const audio_codec_if_t *codec = es8388_codec_new(&es8388);
    if (!codec) {
        ESP_ERROR_CHECK(ESP_FAIL);
    }
    esp_codec_dev_cfg_t settings = {
        .dev_type = ESP_CODEC_DEV_TYPE_IN_OUT, .codec_if = codec, .data_if = data_if,
    };
    esp_codec_dev_handle_t device = esp_codec_dev_new(&settings);
    esp_codec_dev_sample_info_t format = {
        .sample_rate = OT_CODEC_RATE, .channel = 2, .bits_per_sample = 16, .mclk_multiple = 256,
    };
    if (!device || esp_codec_dev_open(device, &format) != 0 ||
        esp_codec_dev_set_in_gain(device, 12.0f) != 0 || esp_codec_dev_set_out_vol(device, 12) != 0) {
        ESP_ERROR_CHECK(ESP_FAIL);
    }
}

static uint32_t supported(void *context)
{
    (void)context;
    return OT_HAL_STEREO_PLAYBACK | OT_HAL_CAPTURE_AND_PLAY | OT_HAL_UPLINK_16K;
}

static bool render(void *context, const int16_t *pcm)
{
    (void)context;
    if (wired) {
        for (unsigned i = 0; i < OT_BLOCK_FRAMES; ++i) {
            const unsigned side = (wired_ticks / 100u) % 2u;
            const int16_t tone = (i % 48u < 24u) ? 300 : -300;
            wired_output[2u * i] = side == 0 ? tone : 0;
            wired_output[2u * i + 1u] = side == 1 ? tone : 0;
        }
        pcm = wired_output;
    }
    size_t bytes = 0;
    return i2s_channel_write(tx, pcm, sizeof(adc), &bytes, 4) == ESP_OK && bytes == sizeof(adc);
}

static bool capture(void *context, int16_t *mono)
{
    (void)context;
    if (!capture_ok) {
        return false;
    }
    for (unsigned i = 0; i < OT_BLOCK_FRAMES; ++i) {
        mono[i] = adc[2u * i + CONFIG_OTD_MIC_SLOT];
    }
    return true;
}

static void queue_mic(const int16_t *pcm)
{
    board_mic_block block = {
        .epoch = current_capture, .index = next_mic_index++, .first_us = capture_us, .valid = pcm != NULL,
    };
    if (pcm) {
        memcpy(block.pcm, pcm, sizeof(block.pcm));
    }
    (void)xQueueSend(mic_queue, &block, 0);
}

static bool deliver_mic(void *context, unsigned rate, const int16_t *pcm, size_t frames)
{
    (void)context;
    if (rate != OTD_RATE || frames != OTD_BLOCK_SAMPLES) {
        return false;
    }
    queue_mic(pcm);
    capture_delivered = true;
    return true;
}

static void wired_peaks(void)
{
    for (unsigned i = 0; i < OT_BLOCK_FRAMES; ++i) {
        unsigned left = (unsigned)abs((int)adc[2u * i]);
        unsigned right = (unsigned)abs((int)adc[2u * i + 1u]);
        if (left > wired_left) wired_left = left;
        if (right > wired_right) wired_right = right;
    }
    if (++wired_ticks % 100u == 0) {
        ESP_LOGI("otd-audio", "wired adc_peak_left=%u adc_peak_right=%u", wired_left, wired_right);
        wired_left = wired_right = 0;
    }
}

static void audio_task(void *context)
{
    (void)context;
    const ot_audio_hal hal = {NULL, supported, render, capture, deliver_mic};
    if (!ot_session_init(&audio, &hal)) {
        ESP_ERROR_CHECK(ESP_FAIL);
    }
    uint32_t live_media = 0, generation = 0;
    for (;;) {
        size_t bytes = 0;
        capture_ok = i2s_channel_read(rx, adc, sizeof(adc), &bytes, 15) == ESP_OK && bytes == sizeof(adc);
        uint64_t now = (uint64_t)esp_timer_get_time();
        capture_us = now > 10000u ? now - 10000u : 1u;
        if (wired && capture_ok) {
            wired_peaks();
        }
        uint32_t requested_capture = atomic_load(&capture_epoch);
        if (requested_capture != current_capture) {
            (void)ot_session_set_voice(&audio, 0);
            current_capture = requested_capture;
            next_mic_index = 0;
            if (current_capture) {
                (void)ot_session_set_voice(&audio, OTD_RATE);
            }
        }
        uint32_t requested_media = atomic_load(&media_epoch);
        if (requested_media != live_media) {
            ot_session_media_stop(&audio, generation);
            live_media = requested_media;
            generation = 0;
        }
        media_chunk data;
        for (unsigned i = 0; i < MEDIA_CAPACITY && xQueueReceive(media_queue, &data, 0); ++i) {
            if (data.epoch == 0 || data.epoch != live_media) {
                continue;
            }
            if (!generation) {
                generation = ot_session_media_start(&audio, data.rate, data.timestamp, data.rate / 25u, 1800);
            }
            (void)ot_session_media_push(&audio, generation, data.timestamp, data.pcm, data.frames);
        }
        capture_delivered = false;
        (void)ot_session_tick(&audio);
        if (current_capture && !capture_delivered) {
            queue_mic(NULL);
        }
    }
}

void board_audio_start(bool wired_test)
{
    wired = wired_test;
    media_queue = xQueueCreateStatic(MEDIA_CAPACITY, sizeof(media_chunk), media_storage, &media_control);
    mic_queue = xQueueCreateStatic(MIC_CAPACITY, sizeof(board_mic_block), mic_storage, &mic_control);
    i2s_setup();
    if (xTaskCreatePinnedToCore(audio_task, "otd_audio", 5120, NULL, 9, NULL, 1) != pdPASS) {
        ESP_ERROR_CHECK(ESP_ERR_NO_MEM);
    }
}

void board_capture_gate(uint32_t epoch)
{
    atomic_store(&capture_epoch, epoch);
}

bool board_capture_receive(board_mic_block *block)
{
    return xQueueReceive(mic_queue, block, 0) == pdTRUE;
}

void board_stereo_epoch(uint32_t epoch)
{
    atomic_store(&media_epoch, epoch);
}

void board_stereo_push(uint32_t epoch, uint32_t timestamp, unsigned rate,
                       const int16_t *pcm, size_t frames)
{
    media_chunk message = {.epoch = epoch, .timestamp = timestamp, .rate = rate};
    while (frames) {
        unsigned count = (unsigned)(frames > MEDIA_CHUNK ? MEDIA_CHUNK : frames);
        message.frames = count;
        memcpy(message.pcm, pcm, 2u * count * sizeof(*pcm));
        if (xQueueSend(media_queue, &message, 0) != pdTRUE) {
            break;
        }
        pcm += 2u * count;
        message.timestamp += count;
        frames -= count;
    }
}
