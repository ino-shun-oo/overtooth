#include <inttypes.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "otd_opus.h"

enum { BLOCKS = 200, CODEC_STATE_BYTES = 16384, CODEC_STACK_BYTES = 28672 };

static otd_uplink link;
static otd_opus opus;
static _Alignas(max_align_t) uint8_t encoder_storage[CODEC_STATE_BYTES];
static StaticTask_t task_state;
static StackType_t task_stack[CODEC_STACK_BYTES / sizeof(StackType_t)];

static void receive(unsigned type, const char *body)
{
    uint8_t packet[OTD_PREFIX + OTD_MAX_CONTROL] = {0};
    size_t length = strlen(body);
    if (length > UINT8_MAX - OTD_HEADER) {
        abort();
    }
    packet[0] = (uint8_t)(OTD_HEADER + length);
    packet[2] = (uint8_t)type;
    memcpy(packet + OTD_PREFIX + OTD_HEADER, body, length);
    if (!otd_receive(&link, packet, OTD_PREFIX + OTD_HEADER + length)) {
        abort();
    }
}

static void test(unsigned frame_ms, unsigned complexity)
{
    otd_codec codec = otd_opus_codec(&opus);
    if (!otd_opus_init(&opus, encoder_storage, sizeof(encoder_storage), complexity)) {
        abort();
    }
    otd_open(&link, &codec, true);
    receive(1, "{\"v\":0}");
    const uint8_t *wire;
    if (!otd_peek(&link, &wire) || wire[2] != 1) {
        abort();
    }
    otd_consume(&link);
    char config[86];
    snprintf(config, sizeof(config),
             "{\"codec\":\"opus\",\"rate\":16000,\"frame_ms\":%u,\"bitrate\":24000}",
             frame_ms);
    receive(2, config);
    if (!link.active) {
        abort();
    }
    int16_t pcm[OTD_BLOCK_SAMPLES];
    for (unsigned i = 0; i < OTD_BLOCK_SAMPLES; ++i) {
        unsigned phase = i % 16u;
        unsigned level = phase < 8u ? phase : 16u - phase;
        pcm[i] = (int16_t)((int)level * 2000 - 8000);
    }
    unsigned frames = 0;
    int64_t total = 0, maximum = 0;
    for (unsigned i = 0; i < BLOCKS; ++i) {
        otd_capture_tick(&link, pcm);
        if (link.pcm_count == 0) {
            continue;
        }
        int64_t start = esp_timer_get_time();
        if (!otd_encode_one(&link)) {
            abort();
        }
        int64_t elapsed = esp_timer_get_time() - start;
        total += elapsed;
        if (elapsed > maximum) {
            maximum = elapsed;
        }
        size_t bytes = otd_peek(&link, &wire);
        if (bytes != OTD_PREFIX + OTD_HEADER + 3u * frame_ms || wire[2] != 16 ||
            wire[4] != (uint8_t)frames) {
            abort();
        }
        otd_consume(&link);
        ++frames;
        if (frames % 20u == 0) {
            vTaskDelay(1);
        }
    }
    receive(3, "");
    if (link.active || frames != BLOCKS * 10u / frame_ms || otd_peek(&link, &wire)) {
        abort();
    }
    printf("OTD %u ms complexity %u: %u frames; avg %" PRId64 " us; max %" PRId64 " us\n",
           frame_ms, complexity, frames, total / frames, maximum);
}

static void codec_task(void *argument)
{
    (void)argument;
    printf("OTD state %zu bytes; encoder state %zu bytes; task stack reserved %u bytes\n",
           sizeof(link), otd_opus_size(), CODEC_STACK_BYTES);
    test(10, 0);
    test(10, 2);
    test(20, 0);
    test(20, 2);
    printf("OTD minimum free task stack %u bytes\n", (unsigned)uxTaskGetStackHighWaterMark(NULL));
    puts("Overtooth Duplex benchmark passed");
    vTaskDelete(NULL);
}

void run_otd_benchmark(void)
{
    if (!xTaskCreateStatic(codec_task, "otd_bench", CODEC_STACK_BYTES, NULL, 4,
                           task_stack, &task_state)) {
        abort();
    }
}
