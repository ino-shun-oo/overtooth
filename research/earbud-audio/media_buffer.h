#ifndef OVERTOOTH_MEDIA_BUFFER_H
#define OVERTOOTH_MEDIA_BUFFER_H

#include "media_resampler.h"

enum { OT_MEDIA_CAPACITY = 4096, OT_MEDIA_MIN_PREROLL = OT_MEDIA_MAX_INPUT };

typedef struct {
    uint64_t received;
    uint64_t duplicates;
    uint64_t late;
    uint64_t overflow;
    uint64_t concealed;
    uint64_t played;
    uint64_t preroll_blocks;
    uint64_t rebuffers;
    uint64_t rebuffer_blocks;
    unsigned peak_frames;
} ot_media_stats;

typedef struct {
    ot_media_resampler src;
    ot_media_stats stats;
    int16_t samples[OT_MEDIA_CAPACITY][2];
    uint8_t occupied[OT_MEDIA_CAPACITY / 8];
    int16_t pending[OT_MEDIA_MAX_INPUT * 2];
    int16_t last_playable[2];
    int16_t recovery_origin[2];
    uint32_t read_timestamp;
    unsigned queued;
    unsigned preroll;
    unsigned source_rate;
    unsigned empty_blocks;
    unsigned missing_run;
    unsigned recovery_remaining;
    int queue_estimate_q8;
    int correction;
    int max_correction;
    bool playing;
    bool rebuffering;
} ot_media_buffer;

/* Caller normalizes timestamps to source PCM frames in a single stream epoch. */
bool ot_media_buffer_start(ot_media_buffer *buffer, unsigned rate, uint32_t first_timestamp,
                           unsigned preroll, int max_correction_ppm);

/* Returns the number of newly stored frames, omitting duplicates and either edge of the window. */
size_t ot_media_buffer_push(ot_media_buffer *buffer, uint32_t timestamp,
                            const int16_t *input, size_t frames);

/* Advances playout by one DAC block, with silence before preroll and fades across gaps. */
bool ot_media_buffer_render(ot_media_buffer *buffer, int16_t *output);

#endif
