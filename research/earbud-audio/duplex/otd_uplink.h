#ifndef OVERTOOTH_OTD_UPLINK_H
#define OVERTOOTH_OTD_UPLINK_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#define OTD_SERVICE_UUID "0f7e0001-4f54-4455-504c-455800000000"

enum {
    OTD_RATE = 16000,
    OTD_BITRATE = 24000,
    OTD_BLOCK_SAMPLES = 160,
    OTD_MAX_SAMPLES = 640,
    OTD_MAX_CONTROL = 256,
    OTD_PCM_DEPTH = 2,
    OTD_TX_DEPTH = 6,
    OTD_HEADER = 8,
    OTD_PREFIX = 2,
    OTD_MAX_AUDIO = 120,
    OTD_MAX_WIRE_AUDIO = OTD_PREFIX + OTD_HEADER + OTD_MAX_AUDIO
};

typedef struct {
    void *context;
    bool (*configure)(void *context);
    int (*encode)(void *context, const int16_t *pcm, unsigned frames,
                  uint8_t *output, unsigned bytes);
} otd_codec;

typedef struct {
    uint64_t captured_us;
    uint32_t tick;
    uint16_t sequence;
    int16_t samples[OTD_MAX_SAMPLES];
} otd_pcm_slot;

typedef struct {
    uint64_t captured_us;
    uint8_t data[OTD_MAX_WIRE_AUDIO];
} otd_tx_slot;

typedef struct {
    uint32_t invalid_control;
    uint32_t missing_capture;
    uint32_t pcm_drops;
    uint32_t packet_drops;
    uint32_t expired_packets;
    uint32_t encode_failures;
} otd_stats;

typedef struct {
    otd_codec codec;
    otd_stats stats;
    uint8_t receive[OTD_PREFIX + OTD_MAX_CONTROL];
    uint8_t pong[64];
    int16_t partial[OTD_MAX_SAMPLES - OTD_BLOCK_SAMPLES];
    otd_pcm_slot pcm[OTD_PCM_DEPTH];
    otd_tx_slot tx[OTD_TX_DEPTH];
    uint64_t tick, partial_us;
    uint32_t stream_serial;
    uint16_t sequence, expected_sent;
    unsigned rx_used, rx_goal, pong_bytes, partial_frames;
    unsigned frame_samples, packet_bytes, pcm_read, pcm_count, tx_read, tx_count;
    bool connected, greeted, hello_pending, active, partial_ok, first_sent;
} otd_uplink;

/*
 * One serialized owner. The backend binds a channel to its authorized peer and
 * filters stale events. Only an authorized connection may issue control commands.
 */
void otd_open(otd_uplink *link, const otd_codec *codec, bool authorized);
void otd_close(otd_uplink *link);

/* Returns false for a disconnected stream or an invalid RFCOMM length. */
bool otd_receive(otd_uplink *link, const uint8_t *bytes, size_t count);

/* Call once each 10 ms while active. NULL records a missing capture block. */
void otd_capture_tick(otd_uplink *link, const int16_t *pcm);
void otd_capture_timed(otd_uplink *link, const int16_t *pcm, uint64_t first_sample_us);

/* Run outside the audio deadline. Encodes at most one complete PCM group. */
bool otd_encode_one(otd_uplink *link);

/* Copy the next entire frame to transport-owned storage before consuming it. */
size_t otd_peek(otd_uplink *link, const uint8_t **bytes);
uint64_t otd_peek_capture_us(const otd_uplink *link);
void otd_consume(otd_uplink *link);

/* Evict stale unsent audio. Zero timestamps (untimed tests) are exempt. */
void otd_expire(otd_uplink *link, uint64_t now_us, unsigned age_budget_us);

#endif
