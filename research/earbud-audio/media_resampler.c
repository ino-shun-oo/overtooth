#include "media_resampler.h"
#include "media_filter.h"

enum {
    SUBPHASES = 65536,
    PHASE_WRAP = OT_MEDIA_PHASES * SUBPHASES,
    Q15_SCALE = 32768,
};

_Static_assert((OT_MEDIA_HISTORY & (OT_MEDIA_HISTORY - 1)) == 0, "history must be a power of two");
_Static_assert(OT_MEDIA_HISTORY >= (int)OT_MEDIA_TAPS, "history must hold one filter window");

static unsigned phase_step(const ot_media_resampler *src, int ppm)
{
    if (src->base_step == 0 || ppm < -OT_MEDIA_MAX_PPM || ppm > OT_MEDIA_MAX_PPM) {
        return 0;
    }
    int64_t correction = (int64_t)src->base_step * ppm;
    correction += correction >= 0 ? 500000 : -500000;
    return (unsigned)((int64_t)src->base_step + correction / 1000000);
}

static size_t input_needed(const ot_media_resampler *src, unsigned step)
{
    /* The largest validated step and 479 frames fit in uint64_t. */
    uint64_t phase_at_last_output = src->phase + (uint64_t)step * (OT_BLOCK_FRAMES - 1);
    return src->pending_input + (size_t)(phase_at_last_output / PHASE_WRAP);
}

static void sample_pair(const ot_media_resampler *src, unsigned phase, int64_t result[2])
{
    bool reflected = phase > OT_MEDIA_PHASES / 2;
    unsigned row = reflected ? OT_MEDIA_PHASES - phase : phase;
    unsigned cursor = reflected ? src->cursor - (OT_MEDIA_TAPS - 2u) : src->cursor;
    unsigned walk = reflected ? 1u : (unsigned)-1;
    cursor &= OT_MEDIA_HISTORY - 1u;
    result[0] = 0;
    result[1] = 0;

    for (size_t tap = 0; tap < OT_MEDIA_TAPS - 1; ++tap) {
        int32_t coefficient = ot_media_filter[row][tap];
        result[0] += coefficient * src->history[cursor][0];
        result[1] += coefficient * src->history[cursor][1];
        cursor = (cursor + walk) & (OT_MEDIA_HISTORY - 1u);
    }
}

static int16_t to_pcm(int64_t value)
{
    value += value >= 0 ? Q15_SCALE / 2 : -(Q15_SCALE / 2);
    value /= Q15_SCALE;
    if (value > INT16_MAX) {
        return INT16_MAX;
    }
    if (value < INT16_MIN) {
        return INT16_MIN;
    }
    return (int16_t)value;
}

bool ot_media_src_init(ot_media_resampler *src, unsigned source_rate)
{
    *src = (ot_media_resampler){0};
    if (source_rate != 44100 && source_rate != 48000) {
        return false;
    }
    src->base_step = (source_rate == 44100 ? 147u : 160u) * SUBPHASES;
    src->pending_input = 1;
    return true;
}

size_t ot_media_src_frames(const ot_media_resampler *src, int ppm)
{
    unsigned step = phase_step(src, ppm);
    return step ? input_needed(src, step) : 0;
}

bool ot_media_src_process(ot_media_resampler *src, int ppm,
                          const int16_t *input, size_t input_frames, int16_t *output)
{
    unsigned step = phase_step(src, ppm);
    if (step == 0 || input_frames != input_needed(src, step)) {
        return false;
    }

    for (size_t frame = 0; frame < OT_BLOCK_FRAMES; ++frame) {
        for (unsigned i = 0; i < src->pending_input; ++i) {
            src->cursor = (src->cursor + 1u) & (OT_MEDIA_HISTORY - 1u);
            src->history[src->cursor][0] = *input++;
            src->history[src->cursor][1] = *input++;
        }

        unsigned phase = src->phase / SUBPHASES;
        unsigned fraction = src->phase % SUBPHASES;
        int64_t sum[2];
        sample_pair(src, phase, sum);

        if (fraction != 0) {
            int64_t next[2];
            sample_pair(src, phase + 1, next);
            for (size_t channel = 0; channel < 2; ++channel) {
                sum[channel] += (next[channel] - sum[channel]) * fraction / SUBPHASES;
            }
        }
        *output++ = to_pcm(sum[0]);
        *output++ = to_pcm(sum[1]);
        src->phase += step;
        src->pending_input = src->phase / PHASE_WRAP;
        src->phase %= PHASE_WRAP;
    }
    return true;
}
