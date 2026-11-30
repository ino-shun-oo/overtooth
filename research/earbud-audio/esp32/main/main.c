#include <inttypes.h>
#include <stdio.h>
#include <stdlib.h>

#include "audio_session.h"
#include "esp_timer.h"
#include "voice_framer.h"

#ifdef OVERTOOTH_DUPLEX_BENCH
void run_otd_benchmark(void);
#endif

enum { BENCHMARK_BLOCKS = 100 };

typedef struct {
    unsigned blocks_played;
    unsigned mic_frames;
    unsigned framed_samples;
    unsigned packet_frames;
} bench_codec;

typedef struct {
    int64_t total;
    int64_t maximum;
} timer_stats;

static ot_audio_session session;
static ot_media_resampler src;
static ot_voice_framer framer;
static int16_t packet[OT_MEDIA_MAX_INPUT * 2];
static int16_t output[OT_STEREO_SAMPLES];

static uint32_t codec_capabilities(void *context)
{
    (void)context;
    return OT_HAL_STEREO_PLAYBACK | OT_HAL_CAPTURE_AND_PLAY | OT_HAL_UPLINK_8K | OT_HAL_UPLINK_16K;
}

static bool codec_play(void *context, const int16_t *stereo)
{
    bench_codec *codec = context;
    for (size_t i = 0; i < OT_BLOCK_FRAMES; ++i) {
        if (stereo[2 * i] != -stereo[2 * i + 1]) {
            return false;
        }
    }
    ++codec->blocks_played;
    return true;
}

static bool codec_capture(void *context, int16_t *mono)
{
    (void)context;
    for (size_t i = 0; i < OT_BLOCK_FRAMES; ++i) {
        mono[i] = (int16_t)((int)(i % 48) * 400 - 9600);
    }
    return true;
}

static bool codec_uplink(void *context, unsigned rate, const int16_t *mono, size_t frames)
{
    bench_codec *codec = context;
    bool received_signal = false;
    for (size_t i = 0; i < frames; ++i) {
        received_signal |= mono[i] > 100 || mono[i] < -100;
    }
    if (frames != rate / 100 || !received_signal ||
        ot_voice_framer_push(&framer, 1, mono, frames) != frames) {
        return false;
    }
    codec->mic_frames += (unsigned)frames;
    int16_t packet_pcm[OT_VOICE_PACKET_MAX];
    size_t written;
    while ((written = ot_voice_framer_pop(&framer, 1, packet_pcm, OT_VOICE_PACKET_MAX)) != 0) {
        if (written != codec->packet_frames) {
            return false;
        }
        codec->framed_samples += (unsigned)written;
    }
    return true;
}

static void observe(timer_stats *stats, int64_t start)
{
    int64_t elapsed = esp_timer_get_time() - start;
    stats->total += elapsed;
    if (elapsed > stats->maximum) {
        stats->maximum = elapsed;
    }
}

static void print_timing(const char *test, int variation, timer_stats stats)
{
    printf("%s %d: avg %" PRId64 " us; max %" PRId64 " us; 10000 us block interval\n",
           test, variation, stats.total / BENCHMARK_BLOCKS, stats.maximum);
}

static void run_src(int ppm)
{
    timer_stats stats = {0};
    if (!ot_media_src_init(&src, 44100)) {
        abort();
    }
    for (unsigned block = 0; block < BENCHMARK_BLOCKS; ++block) {
        size_t frames = ot_media_src_frames(&src, ppm);
        int64_t start = esp_timer_get_time();
        if (frames > OT_MEDIA_MAX_INPUT || !ot_media_src_process(&src, ppm, packet, frames, output)) {
            abort();
        }
        observe(&stats, start);
    }
    print_timing("Media SRC ppm", ppm, stats);
}

static void push(uint32_t generation, uint32_t *timestamp, size_t count)
{
    if (ot_session_media_push(&session, generation, *timestamp, packet, count) != count) {
        abort();
    }
    *timestamp += (uint32_t)count;
}

static void run_session(unsigned voice_rate)
{
    bench_codec codec = {.packet_frames = voice_rate == 8000 ? 60 : 120};
    const ot_audio_hal hal = {
        &codec, codec_capabilities, codec_play, codec_capture, codec_uplink,
    };
    const unsigned preroll = 3 * 441;
    timer_stats stats = {0};
    uint32_t timestamp = UINT32_MAX - preroll + 100;
    if (!ot_session_init(&session, &hal) || !ot_voice_framer_open(&framer, 1, codec.packet_frames)) {
        abort();
    }
    uint32_t generation = ot_session_media_start(&session, 44100, timestamp, preroll, 1800);
    if (!generation || !ot_session_set_voice(&session, voice_rate)) {
        abort();
    }
    for (unsigned i = 0; i < 2; ++i) {
        push(generation, &timestamp, 441);
    }

    for (unsigned i = 0; i < BENCHMARK_BLOCKS; ++i) {
        int64_t start = esp_timer_get_time();
        push(generation, &timestamp, i % 3 == 0 ? 442 : 441);
        if (!ot_session_tick(&session)) {
            abort();
        }
        observe(&stats, start);
    }
    if (codec.blocks_played != BENCHMARK_BLOCKS || codec.mic_frames != voice_rate ||
        codec.framed_samples + framer.count != voice_rate || framer.discarded ||
        session.stats.uplink_failures || session.media.stats.concealed ||
        session.media.stats.preroll_blocks || session.media.stats.overflow) {
        abort();
    }
    print_timing("Duplex session uplink Hz", (int)voice_rate, stats);
    printf("Uplink %u Hz: %u framed PCM samples and %u queued\n",
           voice_rate, codec.framed_samples, framer.count);
}

void app_main(void)
{
    for (size_t i = 0; i < OT_MEDIA_MAX_INPUT; ++i) {
        packet[2 * i] = (int16_t)((int)(i % 19) * 800 - 7200);
        packet[2 * i + 1] = (int16_t)-packet[2 * i];
    }
    printf("Audio session storage: %zu bytes\n", sizeof(session));
    run_src(0);
    run_src(950);
    run_session(8000);
    run_session(16000);
    puts("Overtooth audio benchmark passed");
#ifdef OVERTOOTH_DUPLEX_BENCH
    run_otd_benchmark();
#endif
}
