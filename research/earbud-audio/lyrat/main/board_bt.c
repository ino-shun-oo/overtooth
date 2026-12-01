#include "board.h"
#include "otd_opus.h"

#include <inttypes.h>
#include <stdatomic.h>
#include <stdlib.h>
#include <string.h>

#include "esp_a2dp_api.h"
#include "esp_aac_dec.h"
#include "esp_attr.h"
#include "esp_bt.h"
#include "esp_bt_main.h"
#include "esp_gap_bt_api.h"
#include "esp_heap_caps.h"
#include "esp_log.h"
#include "esp_sbc_dec.h"
#include "esp_sdp_api.h"
#include "esp_spp_api.h"
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/queue.h"
#include "freertos/task.h"
#include "nvs_flash.h"
#include "sdkconfig.h"

#ifndef CONFIG_OTD_TRACE
#define CONFIG_OTD_TRACE 0
#endif

enum {
    SERIAL_OPEN, SERIAL_CLOSE, SERIAL_RX, SERIAL_DONE, SERIAL_CONGESTION,
    MEDIA_NONE = 0, SBC_44 = 1, SBC_48, AAC_44, AAC_48, MEDIA_MASK = 7,
    SERIAL_LIMIT = 10, ENCODED_LIMIT = 7
};
typedef struct {
    uint64_t event_us;
    uint32_t handle;
    unsigned type, bytes;
    bool congested, failed;
    uint8_t data[OTD_PREFIX + OTD_MAX_CONTROL];
} serial_event;

typedef struct {
    uint32_t key;
    esp_a2d_audio_buff_t *audio;
} encoded_event;

static const char *TAG = "otd-bt";
static esp_bd_addr_t peer;
static esp_timer_handle_t reconnect_avdtp;
static atomic_bool have_acl, a2dp_pending;
static atomic_uint encoded_key, encoded_handle, cancel_handle;
static unsigned media_serial, selected_format;
static QueueHandle_t serial_queue, encoded_queue;
static StaticQueue_t serial_control, encoded_control;
EXT_RAM_BSS_ATTR static uint8_t serial_storage[SERIAL_LIMIT * sizeof(serial_event)];
static uint8_t encoded_storage[ENCODED_LIMIT * sizeof(encoded_event)];
EXT_RAM_BSS_ATTR static otd_uplink link;
static otd_opus encoder;
EXT_RAM_BSS_ATTR static _Alignas(max_align_t) uint8_t encoder_memory[16384];
static uint8_t in_flight[OTD_PREFIX + OTD_MAX_CONTROL];
EXT_RAM_BSS_ATTR static int16_t stereo_pcm[2 * 1024];

static unsigned hex_digit(char value)
{
    if (value >= '0' && value <= '9') return (unsigned)(value - '0');
    if (value >= 'a' && value <= 'f') return (unsigned)(value - 'a') + 10u;
    if (value >= 'A' && value <= 'F') return (unsigned)(value - 'A') + 10u;
    return 16;
}

bool board_parse_address(const char *value, uint8_t bytes[6])
{
    if (strlen(value) != 17) {
        return false;
    }
    bool nonzero = false;
    for (unsigned i = 0; i < 6; ++i) {
        unsigned high = hex_digit(value[3u * i]);
        unsigned low = hex_digit(value[3u * i + 1]);
        if (high >= 16 || low >= 16 || (i < 5 && value[3u * i + 2] != ':')) {
            return false;
        }
        bytes[i] = (uint8_t)(16u * high + low);
        nonzero |= bytes[i] != 0;
    }
    return nonzero;
}

static bool is_peer(const uint8_t *address)
{
    return memcmp(peer, address, sizeof(peer)) == 0;
}

static void activate_media(unsigned format)
{
    uint32_t key = 0;
    if (format) {
        key = ((++media_serial & (UINT32_MAX >> 3)) << 3) | format;
    }
    board_stereo_epoch(key);
    atomic_store(&encoded_key, key);
}

static unsigned media_format(const esp_a2d_mcc_t *codec)
{
    if (codec->type == ESP_A2D_MCT_SBC) {
        const esp_a2d_cie_sbc_t sbc = codec->cie.sbc_info;
        if (sbc.ch_mode == ESP_A2D_SBC_CIE_CH_MODE_MONO) return MEDIA_NONE;
        if (sbc.samp_freq == ESP_A2D_SBC_CIE_SF_44K) return SBC_44;
        if (sbc.samp_freq == ESP_A2D_SBC_CIE_SF_48K) return SBC_48;
    } else if (codec->type == ESP_A2D_MCT_M24) {
        const esp_a2d_cie_m24_t aac = codec->cie.m24_info;
        if (!(aac.obj_type & (ESP_A2D_M24_CIE_OBJ_TYPE_2_AAC_LC | ESP_A2D_M24_CIE_OBJ_TYPE_4_AAC_LC)) ||
            aac.ch != ESP_A2D_M24_CIE_CH_2) return MEDIA_NONE;
        if (aac.samp_freq1 == ESP_A2D_M24_CIE_SF1_44K && !aac.samp_freq2) return AAC_44;
        if (aac.samp_freq2 == ESP_A2D_M24_CIE_SF2_48K && !aac.samp_freq1) return AAC_48;
    }
    return MEDIA_NONE;
}

static void process_media(uint32_t key, unsigned rate, bool aac, void *decoder, esp_a2d_audio_buff_t *packet)
{
    esp_audio_dec_in_raw_t input = {.buffer = packet->data, .len = packet->data_len};
    uint32_t timestamp = packet->timestamp;
    while (input.len) {
        esp_audio_dec_out_frame_t output = {.buffer = (uint8_t *)stereo_pcm, .len = sizeof(stereo_pcm)};
        esp_audio_dec_info_t info = {0};
        input.consumed = 0;
        esp_audio_err_t result = aac ? esp_aac_dec_decode(decoder, &input, &output, &info)
                                     : esp_sbc_dec_decode(decoder, &input, &output, &info);
        if (result != ESP_AUDIO_ERR_OK || !input.consumed || input.consumed > input.len ||
            output.decoded_size > sizeof(stereo_pcm) || output.decoded_size % 4u) {
            return;
        }
        if (output.decoded_size && info.channel == 2 && info.bits_per_sample == 16 && info.sample_rate == rate) {
            size_t frames = output.decoded_size / (2u * sizeof(*stereo_pcm));
            board_stereo_push(key, timestamp, rate, stereo_pcm, frames);
            timestamp += (uint32_t)frames;
        }
        input.len -= input.consumed;
        input.buffer += input.consumed;
    }
}

static void media_worker(void *unused)
{
    (void)unused;
    void *decoder = NULL;
    uint32_t current = 0;
    unsigned rate = 0;
    bool aac = false;
    unsigned blocks = 0;
    uint64_t total_us = 0, max_us = 0;
    for (;;) {
        encoded_event event;
        bool queued = xQueueReceive(encoded_queue, &event, pdMS_TO_TICKS(10)) == pdTRUE;
        uint32_t wanted = atomic_load(&encoded_key);
        if (wanted != current) {
            if (decoder) {
                if (aac) esp_aac_dec_close(decoder);
                else esp_sbc_dec_close(decoder);
                decoder = NULL;
            }
            current = wanted;
            blocks = 0;
            total_us = max_us = 0;
            unsigned format = current & MEDIA_MASK;
            aac = format == AAC_44 || format == AAC_48;
            rate = format == AAC_44 || format == SBC_44 ? 44100u : 48000u;
            if (current) {
                if (aac) {
                    esp_aac_dec_cfg_t cfg = {.sample_rate = (int32_t)rate, .channel = 2,
                                             .bits_per_sample = 16, .no_adts_header = true};
                    if (esp_aac_dec_open(&cfg, sizeof(cfg), &decoder) != ESP_AUDIO_ERR_OK) decoder = NULL;
                } else {
                    esp_sbc_dec_cfg_t cfg = {.sbc_mode = ESP_SBC_MODE_STD, .ch_num = 2};
                    if (esp_sbc_dec_open(&cfg, sizeof(cfg), &decoder) != ESP_AUDIO_ERR_OK) decoder = NULL;
                }
                ESP_LOGI(TAG, "media codec=%s rate=%u decoder_ready=%u", aac ? "AAC-LC" : "SBC",
                         rate, (unsigned)(decoder != NULL));
            }
        }
        if (queued) {
            if (decoder && event.key == current) {
                uint64_t began = (uint64_t)esp_timer_get_time();
                process_media(current, rate, aac, decoder, event.audio);
                uint64_t elapsed = (uint64_t)esp_timer_get_time() - began;
                total_us += elapsed;
                if (elapsed > max_us) max_us = elapsed;
                if (++blocks == 100) {
                    ESP_LOGI(TAG, "OTD_MEDIA codec=%s mean_us=%" PRIu64 " max_us=%" PRIu64 " task_stack=%u",
                             aac ? "aac" : "sbc", total_us / blocks, max_us,
                             (unsigned)uxTaskGetStackHighWaterMark(NULL));
                    blocks = 0;
                    total_us = max_us = 0;
                }
            }
            esp_a2d_audio_buff_free(event.audio);
        }
    }
}

static void media_rx(esp_a2d_conn_hdl_t handle, esp_a2d_audio_buff_t *audio)
{
    encoded_event event = {.key = atomic_load(&encoded_key), .audio = audio};
    if (!event.key || atomic_load(&encoded_handle) != handle ||
        xQueueSend(encoded_queue, &event, 0) != pdTRUE) {
        esp_a2d_audio_buff_free(audio);
    }
}

static void advertise_media(void)
{
    const esp_a2d_mcc_t sbc = {.type = ESP_A2D_MCT_SBC, .cie.sbc_info = {
        .samp_freq = ESP_A2D_SBC_CIE_SF_44K | ESP_A2D_SBC_CIE_SF_48K,
        .ch_mode = ESP_A2D_SBC_CIE_CH_MODE_DUAL_CHANNEL | ESP_A2D_SBC_CIE_CH_MODE_STEREO |
                   ESP_A2D_SBC_CIE_CH_MODE_JOINT_STEREO,
        .block_len = ESP_A2D_SBC_CIE_BLOCK_LEN_4 | ESP_A2D_SBC_CIE_BLOCK_LEN_8 |
                     ESP_A2D_SBC_CIE_BLOCK_LEN_12 | ESP_A2D_SBC_CIE_BLOCK_LEN_16,
        .num_subbands = ESP_A2D_SBC_CIE_NUM_SUBBANDS_4 | ESP_A2D_SBC_CIE_NUM_SUBBANDS_8,
        .alloc_mthd = ESP_A2D_SBC_CIE_ALLOC_MTHD_LOUDNESS | ESP_A2D_SBC_CIE_ALLOC_MTHD_SNR,
        .min_bitpool = 2, .max_bitpool = 53,
    }};
    const esp_a2d_mcc_t aac = {.type = ESP_A2D_MCT_M24, .cie.m24_info = {
        .obj_type = ESP_A2D_M24_CIE_OBJ_TYPE_2_AAC_LC | ESP_A2D_M24_CIE_OBJ_TYPE_4_AAC_LC,
        .samp_freq1 = ESP_A2D_M24_CIE_SF1_44K, .samp_freq2 = ESP_A2D_M24_CIE_SF2_48K,
        .ch = ESP_A2D_M24_CIE_CH_2, .vbr = ESP_A2D_M24_CIE_VBR_SUPPORT,
        .br1 = 0x04, .br2 = 0xe2, .br3 = 0x00, /* 320 kbit/s */
    }};
    ESP_ERROR_CHECK(esp_a2d_sink_register_stream_endpoint(1, &sbc));
    ESP_ERROR_CHECK(esp_a2d_sink_register_stream_endpoint(0, &aac));
}

static void a2dp_event(esp_a2d_cb_event_t id, esp_a2d_cb_param_t *data)
{
    switch (id) {
    case ESP_A2D_PROF_STATE_EVT:
        if (data->a2d_prof_stat.init_state == ESP_A2D_INIT_SUCCESS) advertise_media();
        break;
    case ESP_A2D_SEP_REG_STATE_EVT:
        ESP_LOGI(TAG, "SEP index=%u status=%u", data->a2d_sep_reg_stat.seid,
                 (unsigned)data->a2d_sep_reg_stat.reg_state);
        break;
    case ESP_A2D_CONNECTION_STATE_EVT:
        if (!is_peer(data->conn_stat.remote_bda)) {
            if (data->conn_stat.state == ESP_A2D_CONNECTION_STATE_CONNECTED) {
                (void)esp_a2d_sink_disconnect(data->conn_stat.remote_bda);
            }
            return;
        }
        atomic_store(&a2dp_pending, data->conn_stat.state != ESP_A2D_CONNECTION_STATE_DISCONNECTED);
        if (data->conn_stat.state == ESP_A2D_CONNECTION_STATE_DISCONNECTED) {
            selected_format = MEDIA_NONE;
            activate_media(MEDIA_NONE);
        }
        break;
    case ESP_A2D_AUDIO_CFG_EVT:
        if (!is_peer(data->audio_cfg.remote_bda)) return;
        atomic_store(&encoded_handle, data->audio_cfg.conn_hdl);
        selected_format = media_format(&data->audio_cfg.mcc);
        activate_media(selected_format);
        break;
    case ESP_A2D_AUDIO_STATE_EVT:
        if (is_peer(data->audio_stat.remote_bda)) {
            bool active = data->audio_stat.state == ESP_A2D_AUDIO_STATE_STARTED;
            activate_media(active ? selected_format : MEDIA_NONE);
        }
        break;
    default:
        break;
    }
}

static void avdtp_if_missing(void *unused)
{
    (void)unused;
    if (atomic_load(&have_acl) && !atomic_exchange(&a2dp_pending, true)) {
        if (esp_a2d_sink_connect(peer) != ESP_OK) atomic_store(&a2dp_pending, false);
    }
}

static void gap_event(esp_bt_gap_cb_event_t id, esp_bt_gap_cb_param_t *data)
{
    if (id == ESP_BT_GAP_CFM_REQ_EVT) {
        (void)esp_bt_gap_ssp_confirm_reply(data->cfm_req.bda, is_peer(data->cfm_req.bda));
    } else if (id == ESP_BT_GAP_ACL_CONN_CMPL_STAT_EVT &&
               data->acl_conn_cmpl_stat.stat == ESP_BT_STATUS_SUCCESS &&
               is_peer(data->acl_conn_cmpl_stat.bda)) {
        atomic_store(&have_acl, true);
        (void)esp_timer_stop(reconnect_avdtp);
        (void)esp_timer_start_once(reconnect_avdtp, 2000000u);
    } else if (id == ESP_BT_GAP_ACL_DISCONN_CMPL_STAT_EVT && is_peer(data->acl_disconn_cmpl_stat.bda)) {
        atomic_store(&have_acl, false);
        atomic_store(&a2dp_pending, false);
    }
}

static char service_name[] = "Overtooth Duplex";

static void register_record(uint8_t channel)
{
    esp_bluetooth_sdp_record_t record = {.raw.hdr = {
        .type = ESP_SDP_TYPE_RAW, .uuid = {.len = ESP_UUID_LEN_128, .uuid.uuid128 = {
            0x0f, 0x7e, 0x00, 0x01, 0x4f, 0x54, 0x44, 0x55,
            0x50, 0x4c, 0x45, 0x58, 0x00, 0x00, 0x00, 0x00,
        }},
        .service_name_length = sizeof(service_name) - 1u, .service_name = service_name,
        .rfcomm_channel_number = channel, .l2cap_psm = -1, .profile_version = 0x0102,
    }};
    ESP_ERROR_CHECK(esp_sdp_create_record(&record));
}

static bool serial_post(const serial_event *event)
{
    if (xQueueSend(serial_queue, event, 0) == pdTRUE) return true;
    atomic_store(&cancel_handle, event->handle);
    return false;
}

static void spp_event(esp_spp_cb_event_t type, esp_spp_cb_param_t *data)
{
    serial_event event = {0};
    switch (type) {
    case ESP_SPP_INIT_EVT: {
        if (data->init.status != ESP_SPP_SUCCESS) return;
        const esp_spp_start_srv_cfg_t server = {
            .sec_mask = ESP_SPP_SEC_AUTHENTICATE | ESP_SPP_SEC_ENCRYPT, .role = ESP_SPP_ROLE_SLAVE,
            .local_scn = 0, .name = service_name, .create_spp_record = false,
        };
        ESP_ERROR_CHECK(esp_spp_start_srv_with_cfg(&server));
        return;
    }
    case ESP_SPP_START_EVT:
        if (data->start.status == ESP_SPP_SUCCESS) register_record(data->start.scn);
        return;
    case ESP_SPP_SRV_OPEN_EVT:
        if (data->srv_open.status != ESP_SPP_SUCCESS) return;
        event.type = SERIAL_OPEN;
        event.handle = data->srv_open.handle;
        if (!is_peer(data->srv_open.rem_bda) || !serial_post(&event)) {
            (void)esp_spp_disconnect(event.handle);
        }
        return;
    case ESP_SPP_CLOSE_EVT:
        event.type = SERIAL_CLOSE;
        event.handle = data->close.handle;
        break;
    case ESP_SPP_WRITE_EVT:
        event.type = SERIAL_DONE;
        event.handle = data->write.handle;
        event.congested = data->write.cong;
        event.failed = data->write.status != ESP_SPP_SUCCESS || data->write.len <= 0;
        event.bytes = event.failed ? 0u : (unsigned)data->write.len;
        event.event_us = (uint64_t)esp_timer_get_time();
        break;
    case ESP_SPP_CONG_EVT:
        event.type = SERIAL_CONGESTION;
        event.handle = data->cong.handle;
        event.congested = data->cong.cong;
        break;
    case ESP_SPP_DATA_IND_EVT:
        event.type = SERIAL_RX;
        event.handle = data->data_ind.handle;
        for (unsigned offset = 0; offset < data->data_ind.len;) {
            unsigned size = data->data_ind.len - offset;
            event.bytes = size > sizeof(event.data) ? sizeof(event.data) : size;
            memcpy(event.data, data->data_ind.data + offset, event.bytes);
            if (!serial_post(&event)) return;
            offset += event.bytes;
        }
        return;
    default:
        return;
    }
    (void)serial_post(&event);
}

static void sdp_event(esp_sdp_cb_event_t id, esp_sdp_cb_param_t *data)
{
    if (id == ESP_SDP_INIT_EVT && data->init.status == ESP_SDP_SUCCESS) {
        const esp_spp_cfg_t cfg = BT_SPP_DEFAULT_CONFIG();
        ESP_ERROR_CHECK(esp_spp_enhanced_init(&cfg));
    } else if (id == ESP_SDP_CREATE_RECORD_COMP_EVT) {
        ESP_LOGI(TAG, "custom SDP registered=%u", (unsigned)(data->create_record.status == ESP_SDP_SUCCESS));
    }
}

static void drop_session(uint32_t handle, bool disconnect)
{
    if (disconnect) (void)esp_spp_disconnect(handle);
    board_capture_gate(0);
    ESP_LOGI(TAG, "otd_stop missed=%" PRIu32 " pcm_drop=%" PRIu32 " tx_drop=%" PRIu32
                  " expired=%" PRIu32 " encode_error=%" PRIu32,
             link.stats.missing_capture, link.stats.pcm_drops, link.stats.packet_drops,
             link.stats.expired_packets, link.stats.encode_failures);
    otd_close(&link);
}

static void serial_worker(void *unused)
{
    (void)unused;
    uint32_t handle = 0, next_epoch = 0, capture = 0, serial = 0, mic_index = 0;
    unsigned pending = 0;
    uint64_t pending_capture = 0;
    bool congested = false;
    unsigned encoded = 0;
    uint64_t total_us = 0, max_us = 0;
    otd_codec codec = otd_opus_codec(&encoder);
    for (;;) {
        serial_event event;
        bool received = xQueueReceive(serial_queue, &event, pdMS_TO_TICKS(1)) == pdTRUE;
        uint32_t cancel = atomic_exchange(&cancel_handle, 0u);
        if (handle && cancel == handle) {
            drop_session(handle, true);
            handle = 0;
        }
        if (received && event.type == SERIAL_OPEN) {
            if (handle) {
                (void)esp_spp_disconnect(event.handle);
            } else if (event.handle != cancel) {
                handle = event.handle;
                otd_open(&link, &codec, true);
                capture = serial = pending = 0;
                congested = false;
            }
        } else if (received && handle && event.handle == handle) {
            if (event.type == SERIAL_CLOSE || (event.type == SERIAL_RX && !otd_receive(&link, event.data, event.bytes))) {
                drop_session(handle, event.type != SERIAL_CLOSE);
                handle = 0;
            } else if (event.type == SERIAL_DONE) {
                if (event.failed || event.bytes > pending) {
                    drop_session(handle, true);
                    handle = 0;
                } else {
                    pending -= event.bytes;
                    congested = event.congested;
                    if (CONFIG_OTD_TRACE && !pending && pending_capture) {
                        ESP_LOGI(TAG, "OTD_DONE age_est_us=%" PRIu64,
                                 event.event_us - pending_capture);
                    }
                }
            } else if (event.type == SERIAL_CONGESTION) {
                congested = event.congested;
            }
        }
        if (!handle) continue;
        if (!link.active && capture) {
            capture = 0;
            board_capture_gate(0);
        } else if (link.active && link.stream_serial != serial) {
            serial = link.stream_serial;
            if (++next_epoch == 0) ++next_epoch;
            capture = next_epoch;
            mic_index = 0;
            encoded = 0;
            total_us = max_us = 0;
            board_capture_gate(capture);
        }
        board_mic_block block;
        for (unsigned i = 0; i < 3 && board_capture_receive(&block); ++i) {
            if (block.epoch != capture || !capture) continue;
            uint32_t missing = block.index - mic_index;
            if (missing > 100) {
                drop_session(handle, true);
                handle = 0;
                break;
            }
            while (missing--) otd_capture_tick(&link, NULL);
            mic_index = block.index + 1u;
            otd_capture_timed(&link, block.valid ? block.pcm : NULL, block.first_us);
        }
        if (!handle) continue;
        if (link.pcm_count) {
            uint64_t began = (uint64_t)esp_timer_get_time();
            if (otd_encode_one(&link)) {
                uint64_t elapsed = (uint64_t)esp_timer_get_time() - began;
                total_us += elapsed;
                if (elapsed > max_us) max_us = elapsed;
                if (++encoded == 100) {
                    ESP_LOGI(TAG, "OTD_ENCODE frame_ms=%u mean_us=%" PRIu64 " max_us=%" PRIu64
                                 " task_stack=%u min_heap=%u",
                             link.frame_samples / 16u, total_us / encoded, max_us,
                             (unsigned)uxTaskGetStackHighWaterMark(NULL),
                             (unsigned)heap_caps_get_minimum_free_size(MALLOC_CAP_INTERNAL | MALLOC_CAP_8BIT));
                    encoded = 0;
                    total_us = max_us = 0;
                }
            }
        }
        uint64_t now = (uint64_t)esp_timer_get_time();
        otd_expire(&link, now, link.frame_samples > 320u ? 60000u : 30000u);
        if (pending || congested) continue;
        const uint8_t *bytes;
        size_t count = otd_peek(&link, &bytes);
        if (!count) continue;
        memcpy(in_flight, bytes, count);
        if (esp_spp_write(handle, (int)count, in_flight) == ESP_OK) {
            pending = (unsigned)count;
            pending_capture = otd_peek_capture_us(&link);
            if (CONFIG_OTD_TRACE && pending_capture) {
                ESP_LOGI(TAG, "OTD_TX age_est_us=%" PRIu64 " frame_ms=%u seq=%u",
                         now - pending_capture, link.frame_samples / 16u,
                         (unsigned)in_flight[4] | ((unsigned)in_flight[5] << 8));
            }
            otd_consume(&link);
        }
    }
}

void board_bt_start(const uint8_t address[6])
{
    memcpy(peer, address, sizeof(peer));
    ESP_ERROR_CHECK(nvs_flash_init());
    if (!otd_opus_init(&encoder, encoder_memory, sizeof(encoder_memory), CONFIG_OTD_OPUS_COMPLEXITY)) {
        ESP_ERROR_CHECK(ESP_ERR_NO_MEM);
    }
    serial_queue = xQueueCreateStatic(SERIAL_LIMIT, sizeof(serial_event), serial_storage, &serial_control);
    encoded_queue = xQueueCreateStatic(ENCODED_LIMIT, sizeof(encoded_event), encoded_storage, &encoded_control);
    if (xTaskCreatePinnedToCore(serial_worker, "otd_rfcomm", 32768, NULL, 7, NULL, 1) != pdPASS ||
        xTaskCreatePinnedToCore(media_worker, "otd_media", 8192, NULL, 8, NULL, 1) != pdPASS) {
        ESP_ERROR_CHECK(ESP_ERR_NO_MEM);
    }
    const esp_timer_create_args_t timer = {.callback = avdtp_if_missing, .name = "otd_avdtp"};
    ESP_ERROR_CHECK(esp_timer_create(&timer, &reconnect_avdtp));
    esp_bt_controller_config_t config = BT_CONTROLLER_INIT_CONFIG_DEFAULT();
    ESP_ERROR_CHECK(esp_bt_controller_init(&config));
    ESP_ERROR_CHECK(esp_bt_controller_enable(ESP_BT_MODE_CLASSIC_BT));
    ESP_ERROR_CHECK(esp_bluedroid_init());
    ESP_ERROR_CHECK(esp_bluedroid_enable());
    ESP_ERROR_CHECK(esp_bt_gap_register_callback(gap_event));
    ESP_ERROR_CHECK(esp_bt_gap_set_device_name("Overtooth LyraT"));
    esp_bt_io_cap_t capability = ESP_BT_IO_CAP_NONE;
    ESP_ERROR_CHECK(esp_bt_gap_set_security_param(ESP_BT_SP_IOCAP_MODE, &capability, sizeof(capability)));
    ESP_ERROR_CHECK(esp_spp_register_callback(spp_event));
    ESP_ERROR_CHECK(esp_sdp_register_callback(sdp_event));
    ESP_ERROR_CHECK(esp_sdp_init());
    ESP_ERROR_CHECK(esp_a2d_register_callback(a2dp_event));
    ESP_ERROR_CHECK(esp_a2d_sink_register_audio_data_callback(media_rx));
    ESP_ERROR_CHECK(esp_a2d_sink_init());
    ESP_ERROR_CHECK(esp_bt_gap_set_scan_mode(ESP_BT_CONNECTABLE, ESP_BT_GENERAL_DISCOVERABLE));
}
