#include "voice_framer.h"

#include <string.h>

_Static_assert((OT_VOICE_CAPACITY & (OT_VOICE_CAPACITY - 1)) == 0, "voice queue must be a power of two");

bool ot_voice_framer_open(ot_voice_framer *framer, uint32_t epoch, unsigned packet_frames)
{
    if (epoch == 0 || packet_frames == 0 || packet_frames > OT_VOICE_PACKET_MAX) {
        return false;
    }
    memset(framer, 0, sizeof(*framer));
    framer->epoch = epoch;
    framer->packet_frames = packet_frames;
    return true;
}

void ot_voice_framer_close(ot_voice_framer *framer, uint32_t epoch)
{
    if (epoch != 0 && framer->epoch == epoch) {
        memset(framer->pcm, 0, sizeof(framer->pcm));
        framer->read = 0;
        framer->count = 0;
        framer->packet_frames = 0;
        framer->epoch = 0;
    }
}

size_t ot_voice_framer_push(ot_voice_framer *framer, uint32_t epoch,
                            const int16_t *pcm, size_t frames)
{
    if (epoch == 0 || framer->epoch != epoch) {
        return 0;
    }
    if (frames > OT_VOICE_CAPACITY) {
        framer->discarded += frames;
        return 0;
    }
    if (frames > OT_VOICE_CAPACITY - framer->count) {
        framer->discarded += framer->count;
        framer->count = 0;
    }
    unsigned write = (framer->read + framer->count) & (OT_VOICE_CAPACITY - 1u);
    for (size_t i = 0; i < frames; ++i) {
        framer->pcm[write] = pcm[i];
        write = (write + 1u) & (OT_VOICE_CAPACITY - 1u);
    }
    framer->count += (unsigned)frames;
    return frames;
}

size_t ot_voice_framer_pop(ot_voice_framer *framer, uint32_t epoch,
                           int16_t *output, size_t output_frames)
{
    unsigned frames = framer->packet_frames;
    if (epoch == 0 || framer->epoch != epoch || frames > output_frames || frames > framer->count) {
        return 0;
    }
    for (unsigned i = 0; i < frames; ++i) {
        output[i] = framer->pcm[framer->read];
        framer->read = (framer->read + 1u) & (OT_VOICE_CAPACITY - 1u);
    }
    framer->count -= frames;
    return frames;
}
