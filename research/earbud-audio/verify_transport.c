#include "audio_session.h"

#include <inttypes.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>

enum { PACKET_FRAMES = 147, PREROLL = 4 * 441 };

typedef struct {
    uint32_t capabilities;
    unsigned played;
    unsigned captured;
    unsigned uplink_8k;
    unsigned uplink_16k;
    bool fail_capture;
} virtual_hal;

typedef enum { NO_LOSS, PACKET_LOSS, BLACKOUT } fault_mode;

typedef struct {
    int64_t arrival_us;
    uint32_t timestamp;
    bool repeat;
} packet_event;

static void require(bool condition, const char *reason)
{
    if (!condition) {
        fprintf(stderr, "FAIL: %s\n", reason);
        exit(EXIT_FAILURE);
    }
}

static uint32_t virtual_detect(void *context)
{
    return ((virtual_hal *)context)->capabilities;
}

static bool virtual_play(void *context, const int16_t *stereo)
{
    virtual_hal *backend = context;
    for (size_t frame = 0; frame < OT_BLOCK_FRAMES; ++frame) {
        require(stereo[2 * frame] == -stereo[2 * frame + 1], "playback must preserve stereo mapping");
    }
    ++backend->played;
    return true;
}

static bool virtual_capture(void *context, int16_t *mono)
{
    virtual_hal *backend = context;
    ++backend->captured;
    if (backend->fail_capture) {
        return false;
    }
    for (size_t i = 0; i < OT_BLOCK_FRAMES; ++i) {
        mono[i] = (int16_t)(((int)(i % 48) - 24) * 320);
    }
    return true;
}

static bool virtual_uplink(void *context, unsigned rate, const int16_t *mono, size_t frames)
{
    virtual_hal *backend = context;
    bool nonzero = false;
    require(frames == rate / 100, "uplink feeds a whole codec block");
    for (size_t i = 0; i < frames; ++i) {
        nonzero |= mono[i] != 0;
    }
    require(nonzero, "synthetic microphone signal delivered");
    if (rate == 8000) {
        backend->uplink_8k += (unsigned)frames;
    } else {
        backend->uplink_16k += (unsigned)frames;
    }
    return true;
}

static int compare_arrival(const void *a, const void *b)
{
    const packet_event *left = a;
    const packet_event *right = b;
    return (left->arrival_us > right->arrival_us) - (left->arrival_us < right->arrival_us);
}

static ot_media_stats run(unsigned seconds, int source_ppm, int max_ppm, fault_mode faults)
{
    static ot_audio_session session;
    const uint32_t first = UINT32_MAX - 1400;
    const size_t max_events = (size_t)seconds * 301 + 50;
    packet_event *events = malloc(max_events * sizeof(*events));
    require(events != NULL, "allocate virtual event stream");
    virtual_hal backend = {
        .capabilities = OT_HAL_STEREO_PLAYBACK | OT_HAL_CAPTURE_AND_PLAY |
                        OT_HAL_UPLINK_8K | OT_HAL_UPLINK_16K,
    };
    const ot_audio_hal hal = {
        &backend, virtual_detect, virtual_play, virtual_capture, virtual_uplink,
    };
    require(ot_session_init(&session, &hal), "initialize virtual device");
    uint32_t generation = ot_session_media_start(&session, 44100, first, PREROLL, max_ppm);
    require(generation != 0, "start virtual media epoch");
    require(!ot_session_set_voice(&session, 12000), "unsupported voice coding rejected");

    size_t event_count = 0;
    const int jitter[] = {0, -4750, 3100, -2100, 4100, -3700, 2500};
    for (size_t i = 0; i < max_events; ++i) {
        if ((faults == PACKET_LOSS && (i == 121 || i == 122)) ||
            (faults == BLACKOUT && i >= 380 && i < 580)) {
            continue;
        }
        int64_t sent = (int64_t)i * INT64_C(1000000000000) /
                       (INT64_C(300) * (1000000 + source_ppm));
        int64_t delay = faults == PACKET_LOSS && i == 170 ? 85000 : 0;
        events[event_count++] = (packet_event){
            sent + 12000 + jitter[i % (sizeof(jitter) / sizeof(jitter[0]))] + delay,
            first + (uint32_t)(i * PACKET_FRAMES),
            faults == PACKET_LOSS && i == 80,
        };
    }
    qsort(events, event_count, sizeof(*events), compare_arrival);

    int16_t pcm[PACKET_FRAMES * 2];
    for (size_t i = 0; i < PACKET_FRAMES; ++i) {
        pcm[i * 2] = 8000;
        pcm[i * 2 + 1] = -8000;
    }
    size_t next = 0;
    unsigned ticks = seconds * 100;
    for (unsigned block = 0; block < ticks; ++block) {
        int64_t now = (int64_t)block * 10000;
        while (next < event_count && events[next].arrival_us <= now) {
            uint32_t ts = events[next].timestamp;
            (void)ot_session_media_push(&session, generation, ts, pcm, PACKET_FRAMES);
            if (events[next].repeat) {
                (void)ot_session_media_push(&session, generation, ts, pcm, PACKET_FRAMES);
            }
            ++next;
        }

        if (block == 100) {
            require(ot_session_set_voice(&session, 8000), "narrowband opens independently");
        } else if (block == 200) {
            require(ot_session_set_voice(&session, 16000), "wideband renegotiates");
        } else if (block == 300) {
            require(ot_session_set_voice(&session, 0), "voice closes independently");
        }
        backend.fail_capture = block == 213;
        require(ot_session_tick(&session), "DAC cadence uninterrupted");
    }
    free(events);

    require(backend.played == ticks, "one DAC block per tick including packet loss");
    require(backend.captured == 200, "no mic capture outside an open voice route");
    require(backend.uplink_8k == 8000 && backend.uplink_16k == 15840,
            "uplink accounting isolates one intentionally missed capture");
    require(session.stats.capture_failures == 1, "capture failure accounted");
    require(session.media.stats.preroll_blocks <= 6, "bounded startup in virtual conditions");
    if (faults == BLACKOUT) {
        require(session.media.stats.rebuffers > 0 && session.media.playing, "playback recovers after blackout");
        require(session.media.last_playable[0] == 8000, "post-blackout output recovers");
    }
    printf("%us %+d ppm, max correction %d: concealed %" PRIu64 ", late %" PRIu64
           ", overflow %" PRIu64 ", peak %u, end ppm %+d, startup %" PRIu64
           " ticks, rebuffers %" PRIu64 " (%" PRIu64 " ticks)\n",
           seconds, source_ppm, max_ppm, session.media.stats.concealed,
           session.media.stats.late, session.media.stats.overflow,
           session.media.stats.peak_frames, session.media.correction,
           session.media.stats.preroll_blocks, session.media.stats.rebuffers,
           session.media.stats.rebuffer_blocks);
    return session.media.stats;
}

static void verify_epoch_and_caps(void)
{
    static ot_audio_session session;
    virtual_hal backend = {.capabilities = OT_HAL_STEREO_PLAYBACK | OT_HAL_UPLINK_16K};
    const ot_audio_hal hal = {
        &backend, virtual_detect, virtual_play, virtual_capture, virtual_uplink,
    };
    require(ot_session_init(&session, &hal), "playback-only backend supported");
    require(!ot_session_set_voice(&session, 16000), "a codec flag is insufficient for duplex");
    uint32_t first = ot_session_media_start(&session, 44100, 0, PREROLL, 0);
    uint32_t second = ot_session_media_start(&session, 48000, 123, PREROLL, 0);
    require(first != 0 && second != 0 && first != second, "fresh negotiated epoch");
    int16_t one_frame[] = {8000, -8000};
    require(ot_session_media_push(&session, first, 123, one_frame, 1) == 0,
            "previous callback rejected after renegotiation");
    ot_session_media_stop(&session, first);
    require(ot_session_media_push(&session, second, 123, one_frame, 1) == 1,
            "stale close does not stop new epoch");
    ot_session_media_stop(&session, second);
    require(ot_session_media_push(&session, second, 124, one_frame, 1) == 0,
            "closed generation cannot feed playout");
    require(ot_session_tick(&session), "closed media still produces a silence block");
    require(backend.captured == 0, "playback-only profile cannot open mic");
}

int main(void)
{
    ot_media_stats faults = run(5, 0, 0, PACKET_LOSS);
    require(faults.concealed >= 2 * PACKET_FRAMES, "lost media counted");
    require(faults.duplicates == PACKET_FRAMES && faults.late > 0, "duplicate and late handling");
    require(faults.overflow == 0, "bounded jitter stays inside queue");
    (void)run(5, 0, 1800, BLACKOUT);
    ot_media_stats slow_fixed = run(70, -950, 0, NO_LOSS);
    ot_media_stats slow_adaptive = run(70, -950, 1800, NO_LOSS);
    require(slow_fixed.concealed > 500 && slow_adaptive.concealed == 0,
            "clock correction prevents slow-source underruns");
    ot_media_stats fast_fixed = run(70, 950, 0, NO_LOSS);
    ot_media_stats fast_adaptive = run(70, 950, 1800, NO_LOSS);
    require(fast_fixed.overflow > 100 && fast_adaptive.overflow == 0,
            "clock correction prevents fast-source overflow");
    verify_epoch_and_caps();
    printf("Audio session storage: %zu bytes\n", sizeof(ot_audio_session));
    puts("PASS: synthetic transport, rate renegotiation, fault isolation and HAL capabilities");
    return EXIT_SUCCESS;
}
