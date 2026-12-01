#ifndef OVERTOOTH_AUDIO_ROUTER_H
#define OVERTOOTH_AUDIO_ROUTER_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

enum {
    OT_CODEC_RATE = 48000,
    OT_BLOCK_FRAMES = 480,
    OT_STEREO_SAMPLES = OT_BLOCK_FRAMES * 2,
    OT_MIC_MAX_SAMPLES = 160,
    OT_MIC_HISTORY = 256
};

typedef struct {
    int16_t mic_history[OT_MIC_HISTORY];
    int32_t mic_dc_q8;
    unsigned mic_cursor;
    unsigned mic_decimation;
    bool voice_active;
} ot_audio_router;

typedef struct {
    size_t mic_samples;
    size_t clipped_playback_samples;
} ot_audio_block_result;

/* Use one processing context. Initialization clears all buffered audio. */
bool ot_audio_init(ot_audio_router *router, unsigned uplink_rate);

/* Microphone-only path for backends with an independently clocked playback device. */
size_t ot_audio_process_mic(ot_audio_router *router, const int16_t *mic, int16_t *uplink);

/*
 * One 10 ms block of signed 16-bit PCM at the shared 48 kHz codec clock.
 * Music and playback are interleaved left/right. Voice and mic inputs are mono.
 * NULL music means silence. NULL voice means no downlink overlay. The mic
 * input may be NULL to skip and clear the mic route. Output buffers are required.
 * Music may alias playback exactly; all other input/output buffers are disjoint.
 * Consume only the returned number of uplink samples. A closed voice link
 * clears the mic state, zeros the uplink buffer and never reads mic samples.
 */
ot_audio_block_result ot_audio_process(
    ot_audio_router *router,
    bool voice_active,
    const int16_t *music,
    const int16_t *voice,
    const int16_t *mic,
    int16_t *playback,
    int16_t *uplink);

#endif
