#include "otd_opus.h"
#include "../audio_session.h"

#include <inttypes.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

enum { MEDIA_FRAMES = 441 };
static ot_audio_session audio;
static otd_uplink link;
static int16_t media[2 * MEDIA_FRAMES];
static uint32_t generation, media_timestamp;
static bool capture_available, delivered_pcm;
static unsigned captures, plays, encoded;
static uint64_t max_encode_ns, sum_encode_ns;
static unsigned sent, skipped;
static bool tracking;
static uint16_t expected;

static void require(bool condition, const char *reason)
{
    if (!condition) {
        fprintf(stderr, "FAIL: %s\n", reason);
        exit(EXIT_FAILURE);
    }
}

static uint32_t capabilities(void *context)
{
    (void)context;
    return OT_HAL_STEREO_PLAYBACK | OT_HAL_CAPTURE_AND_PLAY | OT_HAL_UPLINK_16K;
}

static bool play(void *context, const int16_t *pcm)
{
    (void)context;
    ++plays;
    bool signal = false;
    for (size_t i = 0; i < OT_BLOCK_FRAMES; ++i) {
        int sum = pcm[2 * i] + pcm[2 * i + 1];
        if (sum > 2 || sum < -2) {
            return false;
        }
        signal |= pcm[2 * i] != 0;
    }
    return signal;
}

static bool capture(void *context, int16_t *pcm)
{
    (void)context;
    ++captures;
    if (!capture_available) {
        return false;
    }
    /* A continuous 1 kHz triangle wave at 48 kHz in a separate signal path. */
    for (unsigned i = 0; i < OT_BLOCK_FRAMES; ++i) {
        unsigned phase = i % 48u;
        unsigned rising = phase < 24u ? phase : 48u - phase;
        pcm[i] = (int16_t)((int)rising * 780 - 9360);
    }
    return true;
}

static bool uplink(void *context, unsigned rate, const int16_t *pcm, size_t frames)
{
    (void)context;
    require(rate == OTD_RATE && frames == OTD_BLOCK_SAMPLES && !delivered_pcm,
            "one 10 ms PCM block per active tick");
    otd_capture_tick(&link, pcm);
    delivered_pcm = true;
    return true;
}

static void push_media(void)
{
    require(ot_session_media_push(&audio, generation, media_timestamp, media, MEDIA_FRAMES) ==
            MEDIA_FRAMES, "no media packet overwritten");
    media_timestamp += MEDIA_FRAMES;
}

static void start_media(void)
{
    for (size_t i = 0; i < MEDIA_FRAMES; ++i) {
        media[2 * i] = (int16_t)((int)(i % 23u) * 500 - 5500);
        media[2 * i + 1] = (int16_t)-media[2 * i];
    }
    const ot_audio_hal hal = {NULL, capabilities, play, capture, uplink};
    require(ot_session_init(&audio, &hal), "initialize PCM engine");
    generation = ot_session_media_start(&audio, 44100, 0, 3 * MEDIA_FRAMES, 0);
    require(generation != 0, "start media");
    push_media();
    push_media();
}

static uint64_t wall_ns(void)
{
    struct timespec now;
    if (timespec_get(&now, TIME_UTC) != TIME_UTC) {
        return 0;
    }
    return (uint64_t)now.tv_sec * UINT64_C(1000000000) + (uint64_t)now.tv_nsec;
}

static void tick(bool capture_ok, bool encode_now)
{
    capture_available = capture_ok;
    delivered_pcm = false;
    push_media();
    if ((audio.voice_rate != 0) != link.active) {
        require(ot_session_set_voice(&audio, link.active ? OTD_RATE : 0u), "switch mic gate");
    }
    require(ot_session_tick(&audio), "keep stereo playback alive");
    if (link.active && !delivered_pcm) {
        otd_capture_tick(&link, NULL);
    }
    /* Illustrates the scheduler boundary. The codec never runs in the HAL callback. */
    if (encode_now && link.pcm_count) {
        uint64_t start = wall_ns();
        require(otd_encode_one(&link), "encode valid Opus frame");
        uint64_t end = wall_ns();
        if (end >= start) {
            uint64_t elapsed = end - start;
            sum_encode_ns += elapsed;
            if (elapsed > max_encode_ns) {
                max_encode_ns = elapsed;
            }
        }
        ++encoded;
    }
}

static void drain(bool output)
{
    const uint8_t *packet;
    size_t bytes;
    while ((bytes = otd_peek(&link, &packet)) != 0) {
        if (packet[2] == 16) {
            uint16_t sequence = (uint16_t)((unsigned)packet[4] | ((unsigned)packet[5] << 8));
            unsigned gap = (uint16_t)(sequence - expected);
            require(gap < 32768u && ((packet[3] == 1u) == (!tracking || gap != 0)),
                    "valid wrapped sequence and loss flag");
            tracking = true;
            expected = (uint16_t)(sequence + 1u);
            skipped += gap;
            ++sent;
        }
        if (output) {
            for (size_t i = 0; i < bytes; ++i) {
                printf("%02x", (unsigned)packet[i]);
            }
            putchar('\n');
        }
        otd_consume(&link);
    }
}

static unsigned hex_value(int byte)
{
    if (byte >= '0' && byte <= '9') return (unsigned)(byte - '0');
    if (byte >= 'a' && byte <= 'f') return (unsigned)(byte - 'a') + 10u;
    require(false, "input must use lowercase hex");
    return 0;
}

static void receive_hex(const char *hex)
{
    uint8_t pcm[2 * (OTD_PREFIX + OTD_MAX_CONTROL)];
    size_t size = strlen(hex);
    require(size % 2u == 0 && size / 2u <= sizeof(pcm), "bounded exchange input");
    for (size_t i = 0; i < size / 2u; ++i) {
        pcm[i] = (uint8_t)((hex_value(hex[2 * i]) << 4) | hex_value(hex[2 * i + 1]));
    }
    bool previous = link.active;
    require(otd_receive(&link, pcm, size / 2u), "valid stream length");
    if (!previous && link.active) {
        tracking = false;
        expected = 0;
    }
}

static void exchange(void)
{
    char line[4 * (OTD_PREFIX + OTD_MAX_CONTROL) + 16];
    while (fgets(line, sizeof(line), stdin)) {
        line[strcspn(line, "\r\n")] = '\0';
        if (strncmp(line, "rx ", 3) == 0) {
            receive_hex(line + 3);
        } else if (strncmp(line, "tick ", 5) == 0) {
            char *end;
            unsigned long blocks = strtoul(line + 5, &end, 10);
            require(*end == '\0' && blocks > 0 && blocks <= 10000, "valid exercise ticks");
            for (unsigned long i = 0; i < blocks; ++i) {
                tick(true, true);
                drain(true);
            }
        } else if (strcmp(line, "drain") == 0) {
            drain(true);
        } else if (strcmp(line, "mark") == 0) {
            puts(".");
            fflush(stdout);
        } else if (strcmp(line, "close") == 0) {
            otd_close(&link);
        } else if (strcmp(line, "open") == 0) {
            const otd_codec codec = link.codec;
            otd_open(&link, &codec, true);
        } else {
            require(false, "unknown host harness command");
        }
    }
    fprintf(stderr, "plays=%u captures=%u sent=%u\n", plays, captures, sent);
}

static void stress(unsigned ms, unsigned blocks, unsigned complexity)
{
    uint8_t hello[] = {15, 0, 1, 0, 0, 0, 0, 0, 0, 0, '{', '"', 'v', '"', ':', '0', '}'};
    require(otd_receive(&link, hello, sizeof(hello)), "HELLO");
    char start[96];
    int body = snprintf(start + OTD_PREFIX + OTD_HEADER,
                        sizeof(start) - (OTD_PREFIX + OTD_HEADER),
                        "{\"codec\":\"opus\",\"rate\":16000,\"frame_ms\":%u,\"bitrate\":24000}", ms);
    require(body > 0 && OTD_PREFIX + OTD_HEADER + (size_t)body < sizeof(start), "stress config");
    memset(start, 0, OTD_PREFIX + OTD_HEADER);
    start[0] = (char)(OTD_HEADER + body);
    start[2] = 2;
    require(otd_receive(&link, (const uint8_t *)start, (size_t)body + OTD_PREFIX + OTD_HEADER) &&
            link.active, "START");
    uint64_t begin = wall_ns();
    for (unsigned i = 0; i < blocks; ++i) {
        bool mute = i % 10000u >= 7500u && i % 10000u < 7512u;
        bool encoder_busy = i % 5000u >= 4000u && i % 5000u < 4014u;
        bool congested = i % 1000u >= 300u && i % 1000u < 350u;
        tick(!mute, !encoder_busy);
        if (!congested) {
            drain(false);
        }
    }
    while (link.pcm_count > 0) {
        require(otd_encode_one(&link), "drain final encoder blocks");
    }
    drain(false);
    uint64_t elapsed = wall_ns() - begin;
    unsigned expected_frames = blocks / (ms / 10u);
    require(plays == blocks && captures == blocks && audio.stats.playback_failures == 0 &&
            audio.media.stats.overflow == 0 && audio.media.stats.concealed == 0, "continuous stereo");
    require(sent + skipped == expected_frames &&
            skipped == link.stats.missing_capture + link.stats.pcm_drops + link.stats.packet_drops &&
            link.stats.encode_failures == 0, "all holes accounted for");
    printf("frame_ms=%u complexity=%u simulated_blocks=%u elapsed_ms=%" PRIu64
           " sent=%u gaps=%u capture_gaps=%" PRIu32 " pcm_drops=%" PRIu32 " tx_drops=%" PRIu32
           " encoder_mean_ns=%" PRIu64 " encoder_max_ns=%" PRIu64
           " portable_state=%zu encoder_state=%zu audio_state=%zu\n",
           ms, complexity, blocks, elapsed / UINT64_C(1000000), sent, skipped,
           link.stats.missing_capture, link.stats.pcm_drops, link.stats.packet_drops,
           encoded ? sum_encode_ns / encoded : 0, max_encode_ns,
           sizeof(link), otd_opus_size(), sizeof(audio));
}

int main(int argc, char **argv)
{
    unsigned complexity = 2;
    if (argc == 5) {
        complexity = (unsigned)strtoul(argv[4], NULL, 10);
    }
    void *storage = malloc(otd_opus_size());
    otd_opus encoder;
    require(otd_opus_init(&encoder, storage, otd_opus_size(), complexity), "allocate codec state once");
    otd_codec codec = otd_opus_codec(&encoder);
    otd_open(&link, &codec, true);
    start_media();
    if (argc == 2 && strcmp(argv[1], "exchange") == 0) {
        exchange();
    } else if (argc == 5 && strcmp(argv[1], "stress") == 0) {
        unsigned ms = (unsigned)strtoul(argv[2], NULL, 10);
        unsigned blocks = (unsigned)strtoul(argv[3], NULL, 10);
        require((ms == 10 || ms == 20 || ms == 40) && blocks > 0 && blocks % (ms / 10u) == 0,
                "10, 20 or 40 ms with a positive whole-frame block count");
        stress(ms, blocks, complexity);
    } else {
        require(false, "use exchange or stress FRAME_MS BLOCKS COMPLEXITY");
    }
    free(storage);
    return EXIT_SUCCESS;
}
