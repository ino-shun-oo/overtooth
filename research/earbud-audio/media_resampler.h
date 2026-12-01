#ifndef OVERTOOTH_MEDIA_RESAMPLER_H
#define OVERTOOTH_MEDIA_RESAMPLER_H

#include "audio_router.h"

enum { OT_MEDIA_HISTORY = 128, OT_MEDIA_MAX_INPUT = 482, OT_MEDIA_MAX_PPM = 2000 };

typedef struct {
    int16_t history[OT_MEDIA_HISTORY][2];
    unsigned cursor;
    unsigned base_step;
    unsigned phase;
    unsigned pending_input;
} ot_media_resampler;

/* Input PCM is interleaved int16 stereo, with no allocation or I/O. */
bool ot_media_src_init(ot_media_resampler *src, unsigned source_rate);

/* Returns the exact source frames needed for the next 480-frame output. */
size_t ot_media_src_frames(const ot_media_resampler *src, int ppm);

/*
 * ppm raises the source-consumption rate when positive. Use the same ppm
 * with ot_media_src_frames and this function. Buffers must be disjoint.
 * A wrong frame count or unsupported ppm returns false without changing state.
 */
bool ot_media_src_process(ot_media_resampler *src, int ppm,
                          const int16_t *input, size_t input_frames, int16_t *output);

#endif
