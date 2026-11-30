#ifndef OVERTOOTH_VOICE_FRAMER_H
#define OVERTOOTH_VOICE_FRAMER_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

enum { OT_VOICE_CAPACITY = 512, OT_VOICE_PACKET_MAX = 320 };

typedef struct {
    int16_t pcm[OT_VOICE_CAPACITY];
    uint64_t discarded;
    uint32_t epoch;
    unsigned read;
    unsigned count;
    unsigned packet_frames;
} ot_voice_framer;

/*
 * Packetize mono PCM before the backend's encoder or proven PCM SDK boundary.
 * Zero-initialize or open before the first callback. Use a single context.
 * A distinct, nonzero epoch is owned by the codec binding for each stream.
 */
bool ot_voice_framer_open(ot_voice_framer *framer, uint32_t epoch, unsigned packet_frames);

void ot_voice_framer_close(ot_voice_framer *framer, uint32_t epoch);

/* Backpressure drops stale queued samples before accepting a complete fresh block. */
size_t ot_voice_framer_push(ot_voice_framer *framer, uint32_t epoch,
                            const int16_t *pcm, size_t frames);

/* Drain one configured packet of PCM, or zero when none is available. */
size_t ot_voice_framer_pop(ot_voice_framer *framer, uint32_t epoch,
                           int16_t *output, size_t output_frames);

#endif
