#ifndef OVERTOOTH_AUDIO_HAL_H
#define OVERTOOTH_AUDIO_HAL_H

#include "audio_router.h"

enum {
    OT_HAL_STEREO_PLAYBACK = 1u << 0,
    OT_HAL_CAPTURE_AND_PLAY = 1u << 1,
    OT_HAL_UPLINK_8K = 1u << 2,
    OT_HAL_UPLINK_16K = 1u << 3,
};

/*
 * Backends report capabilities established for their own board and configuration.
 * Playback and mic PCM use the shared 48 kHz codec clock.
 * A callback owns the buffer only for the duration of the call.
 */
typedef struct {
    void *context;
    uint32_t (*detect)(void *context);
    bool (*play)(void *context, const int16_t *stereo);
    bool (*capture)(void *context, int16_t *mono);
    bool (*uplink)(void *context, unsigned rate, const int16_t *mono, size_t frames);
} ot_audio_hal;

#endif
