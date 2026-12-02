/*
 * Noise suppression / echo cancellation trial with speexdsp (BSD-3-Clause), for the Overtooth feasibility study.
 * Built with the NDK for Android and run on an emulator or a phone (nsbench/build.py, nsbench/run.py).
 *
 *   speex_bench ns   <in.raw> <out.raw> [noise_suppress_db]
 *   speex_bench aec  <mic.raw> <far.raw> <out.raw> [tail_ms]
 *
 * Files are raw 16 kHz mono 16-bit little-endian PCM, processed in 10 ms frames (160 samples), as the SDK delivers.
 * Prints one line: mode, frames, microseconds of processing per frame (CLOCK_MONOTONIC around the library calls).
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <speex/speex_preprocess.h>
#include <speex/speex_echo.h>

#define RATE 16000
#define FRAME 160

static short *read_all(const char *path, long *samples)
{
    FILE *f = fopen(path, "rb");
    if (!f) { perror(path); exit(1); }
    fseek(f, 0, SEEK_END);
    long bytes = ftell(f);
    fseek(f, 0, SEEK_SET);
    short *data = malloc(bytes > 0 ? (size_t)bytes : 1);
    if (fread(data, 1, (size_t)bytes, f) != (size_t)bytes) { perror("read"); exit(1); }
    fclose(f);
    *samples = bytes / 2;
    return data;
}

static double now_us(void)
{
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec * 1e6 + t.tv_nsec / 1e3;
}

int main(int argc, char **argv)
{
    if (argc >= 4 && strcmp(argv[1], "ns") == 0) {
        long n;
        short *in = read_all(argv[2], &n);
        int suppress = argc > 4 ? atoi(argv[4]) : -25;
        SpeexPreprocessState *st = speex_preprocess_state_init(FRAME, RATE);
        int on = 1, off = 0;
        speex_preprocess_ctl(st, SPEEX_PREPROCESS_SET_DENOISE, &on);
        speex_preprocess_ctl(st, SPEEX_PREPROCESS_SET_NOISE_SUPPRESS, &suppress);
        speex_preprocess_ctl(st, SPEEX_PREPROCESS_SET_AGC, &off);
        speex_preprocess_ctl(st, SPEEX_PREPROCESS_SET_VAD, &off);
        speex_preprocess_ctl(st, SPEEX_PREPROCESS_SET_DEREVERB, &off);
        long frames = n / FRAME;
        double spent = 0;
        for (long i = 0; i < frames; i++) {
            double t0 = now_us();
            speex_preprocess_run(st, in + i * FRAME);
            spent += now_us() - t0;
        }
        FILE *out = fopen(argv[3], "wb");
        fwrite(in, 2, (size_t)(frames * FRAME), out);
        fclose(out);
        speex_preprocess_state_destroy(st);
        printf("ns frames=%ld us_per_frame=%.2f suppress_db=%d\n", frames, spent / (frames ? frames : 1), suppress);
        return 0;
    }
    if (argc >= 5 && strcmp(argv[1], "aec") == 0) {
        long nm, nf;
        short *mic = read_all(argv[2], &nm);
        short *far = read_all(argv[3], &nf);
        int tail = (argc > 5 ? atoi(argv[5]) : 200) * RATE / 1000;
        long frames = (nm < nf ? nm : nf) / FRAME;
        SpeexEchoState *echo = speex_echo_state_init(FRAME, tail);
        int rate = RATE;
        speex_echo_ctl(echo, SPEEX_ECHO_SET_SAMPLING_RATE, &rate);
        SpeexPreprocessState *pre = speex_preprocess_state_init(FRAME, RATE);
        speex_preprocess_ctl(pre, SPEEX_PREPROCESS_SET_ECHO_STATE, echo);   /* residual echo suppression */
        short *out = malloc((size_t)(frames * FRAME) * 2);
        double spent = 0;
        for (long i = 0; i < frames; i++) {
            double t0 = now_us();
            speex_echo_cancellation(echo, mic + i * FRAME, far + i * FRAME, out + i * FRAME);
            speex_preprocess_run(pre, out + i * FRAME);
            spent += now_us() - t0;
        }
        FILE *f = fopen(argv[4], "wb");
        fwrite(out, 2, (size_t)(frames * FRAME), f);
        fclose(f);
        speex_echo_state_destroy(echo);
        speex_preprocess_state_destroy(pre);
        printf("aec frames=%ld us_per_frame=%.2f tail_ms=%d\n", frames, spent / (frames ? frames : 1), tail * 1000 / RATE);
        return 0;
    }
    fprintf(stderr, "usage: speex_bench ns <in> <out> [db] | aec <mic> <far> <out> [tail_ms]\n");
    return 2;
}
