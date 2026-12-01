#include "otd_uplink.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static const char hello[] = "{\"v\":0}";
static const char start10[] = "{\"bitrate\":24000, \"rate\":16000,\"frame_ms\":10,\"codec\":\"opus\"}";
static const char start20[] = "{\"codec\":\"opus\",\"rate\":16000,\"frame_ms\":20,\"bitrate\":24000}";

static void require(bool condition, const char *reason)
{
    if (!condition) {
        fprintf(stderr, "FAIL: %s\n", reason);
        exit(EXIT_FAILURE);
    }
}

static size_t control(uint8_t *output, uint8_t command, const char *body)
{
    size_t bytes = strlen(body);
    memset(output, 0, OTD_PREFIX + OTD_HEADER);
    output[0] = (uint8_t)(OTD_HEADER + bytes);
    output[2] = command;
    memcpy(output + OTD_PREFIX + OTD_HEADER, body, bytes);
    return OTD_PREFIX + OTD_HEADER + bytes;
}

static bool send_command(otd_uplink *link, uint8_t command, const char *body)
{
    uint8_t wire[OTD_PREFIX + OTD_MAX_CONTROL];
    size_t bytes = control(wire, command, body);
    return otd_receive(link, wire, bytes);
}

static bool configure(void *context)
{
    unsigned *starts = context;
    ++*starts;
    return true;
}

static int fake_encode(void *context, const int16_t *pcm, unsigned frames,
                       uint8_t *output, unsigned bytes)
{
    (void)context;
    if (pcm[0] == -1) {
        return -1;
    }
    memset(output, 0, bytes);
    output[0] = (uint8_t)pcm[0];
    output[1] = (uint8_t)pcm[frames - 1u];
    return (int)bytes;
}

static void check_audio(otd_uplink *link, unsigned payload, unsigned seq,
                        uint32_t time, unsigned flags, unsigned head, unsigned tail)
{
    const uint8_t *packet = NULL;
    size_t bytes = otd_peek(link, &packet);
    require(bytes == OTD_PREFIX + OTD_HEADER + payload, "expected encoded frame length");
    require(packet[0] == OTD_HEADER + payload && packet[1] == 0 &&
            packet[2] == 16 && packet[3] == flags, "RFCOMM framing and flags");
    uint32_t stamp = (uint32_t)packet[6] | ((uint32_t)packet[7] << 8) |
                     ((uint32_t)packet[8] << 16) | ((uint32_t)packet[9] << 24);
    require(packet[4] == (uint8_t)seq && packet[5] == (uint8_t)(seq >> 8) &&
            stamp == time, "sequence and time");
    require(packet[10] == head && packet[11] == tail, "samples routed to correct encoder frame");
    otd_consume(link);
}

int main(void)
{
    otd_uplink link;
    unsigned starts = 0;
    const otd_codec codec = {&starts, configure, fake_encode};
    const uint8_t *out;
    int16_t pcm[OTD_BLOCK_SAMPLES] = {19};
    pcm[OTD_BLOCK_SAMPLES - 1] = 37;
    otd_open(&link, &codec, false);
    require(!send_command(&link, 1, hello) && !link.active && starts == 0, "authorize before protocol");
    otd_open(&link, &codec, true);
    require(otd_peek(&link, &out) == 0, "no unsolicited greeting");
    require(send_command(&link, 2, start20) && !link.active, "START before HELLO ignored");
    require(send_command(&link, 1, "{\"v\":1}") && otd_peek(&link, &out) == 0, "bad version ignored");
    uint8_t wire[2 * (OTD_PREFIX + OTD_MAX_CONTROL)];
    size_t first = control(wire, 1, hello);
    size_t all = first + control(wire + first, 2, start10);
    require(otd_receive(&link, wire, 1) && otd_receive(&link, wire + 1, all - 1),
            "fragmented prefix and coalesced control packets");
    require(otd_peek(&link, &out) > 10 && out[2] == 1, "greeting has priority");
    otd_consume(&link);
    require(link.active && starts == 1, "10 ms starts after HELLO");
    otd_capture_tick(&link, pcm);
    require(otd_encode_one(&link), "encode 10 ms");
    check_audio(&link, 30, 0, 0, 1, 19, 37);
    require(send_command(&link, 2, start20) && starts == 1, "duplicate START cannot reset");
    otd_capture_tick(&link, NULL);
    otd_capture_tick(&link, pcm);
    require(otd_encode_one(&link), "encode after capture loss");
    check_audio(&link, 30, 2, 320, 1, 19, 37);

    link.tick = UINT32_MAX - 159u;
    link.sequence = UINT16_MAX;
    otd_capture_tick(&link, pcm);
    require(otd_encode_one(&link), "last frame before wraps");
    check_audio(&link, 30, UINT16_MAX, UINT32_MAX - 159u, 1, 19, 37);
    otd_capture_tick(&link, pcm);
    require(otd_encode_one(&link), "frame after wraps");
    check_audio(&link, 30, 0, 0, 0, 19, 37);

    for (unsigned i = 0; i < 9; ++i) {
        otd_capture_tick(&link, pcm);
        require(otd_encode_one(&link), "produce under transport congestion");
    }
    require(link.tx_count == 6 && link.stats.packet_drops == 3, "oldest encoded audio dropped");
    check_audio(&link, 30, 4, 640, 1, 19, 37);
    for (unsigned i = 0; i < 5; ++i) {
        otd_capture_tick(&link, pcm);
    }
    require(link.pcm_count == 2 && link.stats.pcm_drops == 3, "bounded PCM while encoding stalls");
    require(send_command(&link, 3, "") && !link.active && otd_peek(&link, &out) == 0 &&
            link.pcm_count == 0, "STOP drops pending audio");
    require(send_command(&link, 2, "{\"codec\":\"opus\",\"rate\":16000,\"rate\":16000,\"frame_ms\":20,\"bitrate\":24000}") &&
            !link.active, "duplicate fields rejected");
    require(send_command(&link, 2, start20) && link.active && starts == 2, "20 ms restart");
    otd_capture_tick(&link, pcm);
    require(!otd_encode_one(&link), "one 10 ms block cannot encode a 20 ms frame");
    pcm[0] = 52;
    pcm[OTD_BLOCK_SAMPLES - 1] = 75;
    otd_capture_tick(&link, pcm);
    require(otd_encode_one(&link), "two captured blocks form 20 ms");
    check_audio(&link, 60, 0, 0, 1, 19, 75);
    pcm[0] = -1;
    otd_capture_tick(&link, pcm);
    otd_capture_tick(&link, pcm);
    require(!otd_encode_one(&link) && link.stats.encode_failures == 1, "codec failure drops one frame");
    otd_capture_tick(&link, pcm);
    uint8_t invalid_length[] = {1, 2};
    require(!otd_receive(&link, invalid_length, sizeof(invalid_length)) && !link.connected &&
            !link.active && !link.partial_frames && otd_peek(&link, &out) == 0, "malformed length closes and clears");
    otd_open(&link, &codec, true);
    require(send_command(&link, 1, hello), "reconnect");
    otd_consume(&link);
    require(send_command(&link, 4, "{\"id\":4294967296}") && otd_peek(&link, &out) == 0,
            "out-of-range PING is rejected");
    require(send_command(&link, 2, start10), "timed START");
    pcm[0] = 52;
    otd_capture_timed(&link, pcm, 1000);
    require(otd_encode_one(&link) && otd_peek_capture_us(&link) == 1000, "capture time survives encode");
    otd_expire(&link, 30999, 30000);
    require(otd_peek_capture_us(&link) == 1000, "just inside the deadline");
    otd_expire(&link, 31000, 30000);
    require(otd_peek(&link, &out) == 0 && link.stats.expired_packets == 1, "stale frame removed");
    otd_capture_timed(&link, pcm, 11000);
    require(otd_encode_one(&link), "encode after expiry");
    check_audio(&link, 30, 1, 160, 1, 52, 75);
    printf("PASS: OTD lifecycle, framing, bounded queues and wraps (%zu bytes)\n", sizeof(link));
}
