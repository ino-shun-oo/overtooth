#include "media_resampler.h"

#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

enum { BLOCKS = 200, WARMUP = 5 };
static const double TAU = 6.283185307179586;

static void require(bool condition, const char *reason)
{
    if (!condition) {
        fprintf(stderr, "FAIL: %s\n", reason);
        exit(EXIT_FAILURE);
    }
}

static double tone(double frequency, double time)
{
    return 12000.0 * sin(TAU * frequency * time);
}

static void verify_signal(unsigned rate, int ppm)
{
    ot_media_resampler src;
    int16_t in[OT_MEDIA_MAX_INPUT * 2];
    int16_t out[OT_STEREO_SAMPLES];
    double signal[2] = {0};
    double error[2] = {0};
    size_t total = 0;
    const double frequencies[2] = {1000.0, 19000.0};
    const double effective_rate = (double)rate * (1.0 + (double)ppm / 1000000.0);
    const double filter_delay = 39.0;

    require(ot_media_src_init(&src, rate), "valid media sample rate");
    for (size_t block = 0; block < BLOCKS; ++block) {
        size_t frames = ot_media_src_frames(&src, ppm);
        require(frames > 0 && frames <= OT_MEDIA_MAX_INPUT, "bounded source input");
        for (size_t i = 0; i < frames; ++i) {
            for (size_t channel = 0; channel < 2; ++channel) {
                in[2 * i + channel] =
                    (int16_t)lround(tone(frequencies[channel], (double)(total + i) / effective_rate));
            }
        }
        require(ot_media_src_process(&src, ppm, in, frames, out), "media block converts");
        total += frames;
        if (block < WARMUP) {
            continue;
        }
        for (size_t i = 0; i < OT_BLOCK_FRAMES; ++i) {
            double t = (double)(block * OT_BLOCK_FRAMES + i) / (double)OT_CODEC_RATE;
            t -= filter_delay / effective_rate;
            for (size_t channel = 0; channel < 2; ++channel) {
                double expected = tone(frequencies[channel], t);
                double residual = (double)out[2 * i + channel] - expected;
                signal[channel] += expected * expected;
                error[channel] += residual * residual;
            }
        }
    }

    require(fabs((double)total - effective_rate * (double)BLOCKS / 100.0) <= 1.1,
            "continuous phase consumes the expected number of samples");
    double quality_left = 10.0 * log10(signal[0] / error[0]);
    double quality_right = 10.0 * log10(signal[1] / error[1]);
    printf("%u Hz, %+d ppm: %zu input frames; 1 kHz %.1f dB and 19 kHz %.1f dB error ratios\n",
           rate, ppm, total, quality_left, quality_right);
    require(quality_left > 55.0 && quality_right > 39.0, "stereo signal matches reference");
}

static void verify_rejected_input(void)
{
    ot_media_resampler src, original;
    int16_t in[OT_MEDIA_MAX_INPUT * 2] = {0};
    int16_t out[OT_STEREO_SAMPLES] = {0};

    require(!ot_media_src_init(&src, 22050), "unsupported input rate rejected");
    require(ot_media_src_frames(&src, 0) == 0, "untuned resampler reports no frame request");
    require(ot_media_src_init(&src, 44100), "valid input rate accepted");
    memcpy(&original, &src, sizeof(src));
    require(!ot_media_src_process(&src, 0, in, 440, out), "short source block rejected");
    require(!ot_media_src_process(&src, 2001, in, 441, out), "unreasonable drift rejected");
    require(memcmp(&src, &original, sizeof(src)) == 0, "rejected input preserves state");
    require(ot_media_src_frames(&src, 0) == 441, "44.1 kHz exact frame request");
}

int main(void)
{
    verify_rejected_input();
    verify_signal(44100, 0);
    verify_signal(44100, 800);
    verify_signal(44100, -800);
    verify_signal(48000, 1200);
    verify_signal(48000, -1200);
    puts("PASS: rate conversion, continuity, both stereo channels and adaptive input demand");
    return EXIT_SUCCESS;
}
