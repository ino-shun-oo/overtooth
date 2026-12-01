#include "audio_router.h"

#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static const double TWO_PI = 6.283185307179586;

static void check(bool condition, const char *message)
{
    if (!condition) {
        fprintf(stderr, "FAIL: %s\n", message);
        exit(EXIT_FAILURE);
    }
}

static void check_mixer(void)
{
    ot_audio_router router;
    int16_t music[OT_STEREO_SAMPLES];
    int16_t voice[OT_BLOCK_FRAMES];
    int16_t playback[OT_STEREO_SAMPLES];
    int16_t uplink[OT_MIC_MAX_SAMPLES];

    check(!ot_audio_init(&router, 44100), "invalid uplink rate must be rejected");
    check(ot_audio_init(&router, 16000), "init mixer");
    for (size_t frame = 0; frame < OT_BLOCK_FRAMES; ++frame) {
        music[2 * frame] = 18000;
        music[2 * frame + 1] = -1000;
        voice[frame] = 10000;
    }
    music[0] = INT16_MAX;
    music[2] = INT16_MIN;
    voice[1] = -10000;

    ot_audio_block_result result = ot_audio_process(
        &router, true, music, voice, NULL, playback, uplink);
    check(result.mic_samples == 0, "missing mic block must not publish stale samples");
    check(result.clipped_playback_samples == 2, "both clipping rails counted");
    check(playback[0] == INT16_MAX && playback[2] == INT16_MIN, "saturating mixer");
    check(playback[4] == 20500 && playback[5] == 1500, "mono overlay at one quarter gain");

    result = ot_audio_process(&router, false, music, voice, NULL, playback, uplink);
    check(result.mic_samples == 0, "closed voice link must not generate mic samples");
    check(memcmp(music, playback, sizeof(music)) == 0, "inactive voice must leave stereo unchanged");

    result = ot_audio_process(&router, true, NULL, voice, NULL, playback, uplink);
    check(playback[4] == 2500 && playback[5] == 2500, "voice continues on A2DP underflow");
    result = ot_audio_process(&router, false, NULL, NULL, NULL, playback, uplink);
    for (size_t i = 0; i < OT_STEREO_SAMPLES; ++i) {
        check(playback[i] == 0, "neither stream should result in silence");
    }
    puts("mixer: L/R preserved, optional voice gain verified, saturation and underflow verified");
}

static double test_mic_tone(unsigned rate, double frequency)
{
    enum { BLOCKS = 100, WARMUP_BLOCKS = 5 };
    ot_audio_router router;
    int16_t music[OT_STEREO_SAMPLES];
    int16_t playback[OT_STEREO_SAMPLES];
    int16_t mic[OT_BLOCK_FRAMES];
    int16_t uplink[OT_MIC_MAX_SAMPLES];
    double energy = 0.0;
    size_t count = 0;

    check(ot_audio_init(&router, rate), "init mic test");
    for (size_t i = 0; i < OT_BLOCK_FRAMES; ++i) {
        music[2 * i] = (int16_t)(22000.0 * sin(TWO_PI * 1000.0 * (double)i / (double)OT_CODEC_RATE));
        music[2 * i + 1] = (int16_t)(17000.0 * sin(TWO_PI * 7500.0 * (double)i / (double)OT_CODEC_RATE));
    }

    for (size_t block = 0; block < BLOCKS; ++block) {
        for (size_t i = 0; i < OT_BLOCK_FRAMES; ++i) {
            double tick = (double)(block * OT_BLOCK_FRAMES + i);
            mic[i] = (int16_t)(12000.0 * sin(TWO_PI * frequency * tick / (double)OT_CODEC_RATE));
        }
        ot_audio_block_result result = ot_audio_process(
            &router, true, music, NULL, mic, playback, uplink);
        check(result.mic_samples == rate / 100, "uplink clock and sample count");
        check(result.clipped_playback_samples == 0, "no clipping on clean path");
        check(memcmp(music, playback, sizeof(music)) == 0, "bit-exact stereo while mic is active");

        if (block >= WARMUP_BLOCKS) {
            for (size_t i = 0; i < result.mic_samples; ++i) {
                double sample = uplink[i];
                energy += sample * sample;
                ++count;
            }
        }
    }

    ot_audio_block_result result = ot_audio_process(
        &router, false, music, NULL, NULL, playback, uplink);
    check(result.mic_samples == 0, "closing voice link stops uplink");
    for (size_t i = 0; i < OT_MIC_MAX_SAMPLES; ++i) {
        check(uplink[i] == 0, "closing voice link clears residual uplink");
    }
    memset(mic, 0, sizeof(mic));
    result = ot_audio_process(&router, true, music, NULL, mic, playback, uplink);
    check(result.mic_samples == rate / 100, "voice can reopen");
    for (size_t i = 0; i < result.mic_samples; ++i) {
        check(uplink[i] == 0, "reopening must not replay mic history");
    }
    return sqrt(energy / (double)count);
}

static void check_mic_band(unsigned rate, double stop_frequency)
{
    double pass = test_mic_tone(rate, 1000.0);
    double stop = test_mic_tone(rate, stop_frequency);
    double attenuation = 20.0 * log10(fmax(stop, 0.01) / pass);

    check(pass > 8100.0 && pass < 8800.0, "1 kHz passband gain");
    check(attenuation < -60.0, "decimation suppresses selected alias test tone");

    printf("%u Hz mic: 1 kHz RMS %.2f, %.0f Hz input rejection %.1f dB, %u samples/block\n",
           rate, pass, stop_frequency, attenuation, rate / 100);
}

int main(void)
{
    check_mixer();
    check_mic_band(8000, 5000.0);
    check_mic_band(16000, 10000.0);
    puts("PASS: four one-second simulations, stereo stayed bit-exact with mic active");
    return EXIT_SUCCESS;
}
