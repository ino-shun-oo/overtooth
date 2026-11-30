#include "voice_framer.h"

#include <stdio.h>
#include <stdlib.h>

static void require(bool condition, const char *reason)
{
    if (!condition) {
        fprintf(stderr, "FAIL: %s\n", reason);
        exit(EXIT_FAILURE);
    }
}

static void verify_clock(unsigned block_frames, unsigned packet_frames)
{
    ot_voice_framer framer;
    int16_t input[160], output[160];
    unsigned produced = 0;
    require(ot_voice_framer_open(&framer, 1, packet_frames), "start voice epoch");

    for (unsigned block = 0; block < 30; ++block) {
        for (unsigned sample = 0; sample < block_frames; ++sample) {
            input[sample] = (int16_t)(block * block_frames + sample);
        }
        require(ot_voice_framer_push(&framer, 1, input, block_frames) == block_frames,
                "whole PCM block accepted");
        size_t frames;
        while ((frames = ot_voice_framer_pop(&framer, 1, output, 160)) != 0) {
            require(frames == packet_frames, "complete packet delivered");
            for (size_t i = 0; i < frames; ++i) {
                require(output[i] == (int16_t)produced++, "no skipped or repeated sample");
            }
        }
    }
    require(produced == 30 * block_frames && framer.discarded == 0,
            "rate alignment holds across wraps");
}

static void verify_reconnect_and_backpressure(void)
{
    ot_voice_framer framer;
    int16_t older[OT_VOICE_CAPACITY] = {0};
    int16_t fresh[OT_VOICE_PACKET_MAX];
    int16_t output[OT_VOICE_PACKET_MAX];
    for (size_t i = 0; i < OT_VOICE_PACKET_MAX; ++i) {
        fresh[i] = -100;
    }
    require(!ot_voice_framer_open(&framer, 0, 60), "zero generation rejected");
    require(ot_voice_framer_open(&framer, 1, 60), "initialize");
    require(ot_voice_framer_push(&framer, 1, older, OT_VOICE_CAPACITY) == OT_VOICE_CAPACITY,
            "fill old audio");
    require(ot_voice_framer_push(&framer, 1, fresh, 80) == 80, "accept fresh block under pressure");
    require(framer.discarded == OT_VOICE_CAPACITY, "bounded backlog counts stale frames");
    require(ot_voice_framer_pop(&framer, 1, output, 59) == 0, "reject short output buffer");
    require(ot_voice_framer_pop(&framer, 1, output, 60) == 60, "consume fresh media instead");
    require(output[0] == -100 && output[59] == -100, "no stale samples replayed");
    require(!ot_voice_framer_open(&framer, 2, OT_VOICE_PACKET_MAX + 1), "invalid size rejected");
    require(framer.count == 20 && framer.epoch == 1, "invalid update preserves route");
    ot_voice_framer_close(&framer, 3);
    require(framer.count == 20 && framer.epoch == 1, "stale close cannot interrupt a new epoch");
    ot_voice_framer_close(&framer, 1);
    require(ot_voice_framer_pop(&framer, 1, output, 60) == 0, "closed route never submits old PCM");
    require(ot_voice_framer_open(&framer, 2, 120), "wideband opens a new epoch");
    require(ot_voice_framer_push(&framer, 1, older, 60) == 0, "old route rejected after reconnect");
    require(ot_voice_framer_push(&framer, 2, fresh, 160) == 160, "new route accepts PCM");
    require(ot_voice_framer_pop(&framer, 2, output, 120) == 120, "wideband frame submitted");
    require(output[0] == -100 && output[119] == -100, "new stream excludes closed mic data");
}

int main(void)
{
    verify_clock(80, 60);
    verify_clock(160, 120);
    verify_reconnect_and_backpressure();
    printf("PASS: PCM framing, epochs and backpressure; framer storage %zu bytes\n", sizeof(ot_voice_framer));
    return EXIT_SUCCESS;
}
