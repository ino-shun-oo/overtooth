#include "audio_router.h"
#include "mic_filters.h"

_Static_assert((OT_MIC_HISTORY & (OT_MIC_HISTORY - 1)) == 0, "mic history must be a power of two");
_Static_assert(OT_BLOCK_FRAMES % 6 == 0, "each block must end on a decimation boundary");

enum { Q15_ONE = 32768, VOICE_ATTENUATION_DIVISOR = 4 };

static int16_t saturate_s16(int32_t sample)
{
    if (sample > INT16_MAX) {
        return INT16_MAX;
    }
    if (sample < INT16_MIN) {
        return INT16_MIN;
    }
    return (int16_t)sample;
}

static size_t render_playback(
    const int16_t *music, const int16_t *voice, int16_t *playback)
{
    size_t clipped = 0;

    for (size_t frame = 0; frame < OT_BLOCK_FRAMES; ++frame) {
        int32_t overlay = voice ? voice[frame] / VOICE_ATTENUATION_DIVISOR : 0;
        for (size_t channel = 0; channel < 2; ++channel) {
            size_t sample = frame * 2 + channel;
            int32_t mixed = (music ? music[sample] : 0) + overlay;
            playback[sample] = saturate_s16(mixed);
            clipped += playback[sample] != mixed;
        }
    }
    return clipped;
}

static int16_t filter_mic(
    const ot_audio_router *router, const int16_t *coefficients, size_t taps)
{
    int64_t acc = 0;
    unsigned cursor = router->mic_cursor;

    for (size_t tap = 0; tap < taps; ++tap) {
        acc += (int32_t)coefficients[tap] * router->mic_history[cursor];
        cursor = (cursor - 1u) & (OT_MIC_HISTORY - 1u);
    }
    acc += acc >= 0 ? Q15_ONE / 2 : -(Q15_ONE / 2);
    return saturate_s16((int32_t)(acc / Q15_ONE));
}

static void reset_mic(ot_audio_router *router)
{
    for (size_t sample = 0; sample < OT_MIC_HISTORY; ++sample) {
        router->mic_history[sample] = 0;
    }
    router->mic_cursor = 0;
    router->mic_dc_q8 = 0;
}

static size_t capture_mic(
    ot_audio_router *router, const int16_t *mic, int16_t *uplink)
{
    unsigned decimation = router->mic_decimation;
    const int16_t *coefficients = decimation == 3 ? mic_fir_16k : mic_fir_8k;
    size_t taps = decimation == 3 ? OT_FIR_16K_TAPS : OT_FIR_8K_TAPS;
    size_t written = 0;

    /* A 10 ms block contains a whole number of decimation groups at either rate. */
    for (size_t frame = 0; frame < OT_BLOCK_FRAMES; frame += decimation) {
        for (unsigned offset = 0; offset < decimation; ++offset) {
            int32_t input = mic[frame + offset];
            router->mic_dc_q8 += (input * 256 - router->mic_dc_q8) / 256;
            router->mic_cursor = (router->mic_cursor + 1u) & (OT_MIC_HISTORY - 1u);
            router->mic_history[router->mic_cursor] =
                saturate_s16(input - router->mic_dc_q8 / 256);
        }
        uplink[written++] = filter_mic(router, coefficients, taps);
    }
    return written;
}

bool ot_audio_init(ot_audio_router *router, unsigned uplink_rate)
{
    router->voice_active = false;
    router->mic_decimation = 0;
    reset_mic(router);

    if (uplink_rate != 8000 && uplink_rate != 16000) {
        return false;
    }
    router->mic_decimation = OT_CODEC_RATE / uplink_rate;
    return true;
}

size_t ot_audio_process_mic(ot_audio_router *router, const int16_t *mic, int16_t *uplink)
{
    size_t samples = 0;
    if (mic && router->mic_decimation != 0) {
        samples = capture_mic(router, mic, uplink);
    } else if (router->voice_active) {
        reset_mic(router);
    }
    router->voice_active = samples != 0;

    for (size_t i = samples; i < OT_MIC_MAX_SAMPLES; ++i) {
        uplink[i] = 0;
    }
    return samples;
}

ot_audio_block_result ot_audio_process(
    ot_audio_router *router,
    bool voice_active,
    const int16_t *music,
    const int16_t *voice,
    const int16_t *mic,
    int16_t *playback,
    int16_t *uplink)
{
    ot_audio_block_result result;
    result.clipped_playback_samples =
        render_playback(music, voice_active ? voice : NULL, playback);
    result.mic_samples = ot_audio_process_mic(router, voice_active ? mic : NULL, uplink);
    return result;
}
