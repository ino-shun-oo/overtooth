#ifndef OVERTOOTH_AUDIO_SESSION_H
#define OVERTOOTH_AUDIO_SESSION_H

#include "audio_hal.h"
#include "media_buffer.h"

typedef struct {
    uint64_t blocks;
    uint64_t playback_failures;
    uint64_t capture_failures;
    uint64_t uplink_failures;
    uint64_t uplink_frames;
} ot_session_stats;

typedef struct {
    ot_audio_hal hal;
    ot_audio_router router;
    ot_media_buffer media;
    ot_session_stats stats;
    uint32_t capabilities;
    uint32_t media_generation;
    unsigned voice_rate;
    bool media_active;
    int16_t stereo[OT_STEREO_SAMPLES];
    int16_t mic[OT_BLOCK_FRAMES];
    int16_t uplink[OT_MIC_MAX_SAMPLES];
} ot_audio_session;

/*
 * Control and DSP are called in one audio task. Network/codec callbacks send
 * work to that task through a bounded backend mailbox instead of sharing state.
 */
bool ot_session_init(ot_audio_session *session, const ot_audio_hal *hal);

/* Returns a nonzero epoch token, or zero for an unsupported configuration. */
uint32_t ot_session_media_start(ot_audio_session *session, unsigned source_rate,
                                uint32_t first_timestamp, unsigned preroll, int max_ppm);

void ot_session_media_stop(ot_audio_session *session, uint32_t generation);

/* Only frames carrying the active epoch token reach the playout queue. */
size_t ot_session_media_push(ot_audio_session *session, uint32_t generation,
                             uint32_t timestamp, const int16_t *pcm, size_t frames);

/* Zero closes voice. An unsupported rate leaves the previous route in place. */
bool ot_session_set_voice(ot_audio_session *session, unsigned rate);

/* The backend calls this once per 10 ms DAC interval. */
bool ot_session_tick(ot_audio_session *session);

#endif
