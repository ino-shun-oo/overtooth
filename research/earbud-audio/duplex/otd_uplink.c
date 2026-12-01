#include "otd_uplink.h"

#include <inttypes.h>
#include <stdio.h>
#include <string.h>

enum { HELLO = 1, START = 2, STOP = 3, PING = 4, PONG = 5, AUDIO = 16, RESET = 1 };
enum { VERSION_FIELD = 1, CODEC_FIELD = 2, RATE_FIELD = 4, TIME_FIELD = 8, BITRATE_FIELD = 16, ID_FIELD = 32 };

#define HELLO_PAYLOAD \
    "{\"v\":0,\"codecs\":[{\"codec\":\"opus\",\"rate\":16000,\"frame_ms\":20,\"bitrate\":24000}," \
    "{\"codec\":\"opus\",\"rate\":16000,\"frame_ms\":10,\"bitrate\":24000}," \
    "{\"codec\":\"opus\",\"rate\":16000,\"frame_ms\":40,\"bitrate\":24000}]}"

enum { HELLO_BODY_BYTES = sizeof(HELLO_PAYLOAD) - 1u };
_Static_assert(OTD_HEADER + HELLO_BODY_BYTES <= UINT8_MAX, "HELLO length fits low prefix byte");

static const struct {
    uint8_t header[OTD_PREFIX + OTD_HEADER];
    char body[sizeof(HELLO_PAYLOAD)];
} hello_reply = {
    {OTD_HEADER + HELLO_BODY_BYTES, 0, HELLO},
    HELLO_PAYLOAD
};

typedef struct {
    const uint8_t *next, *end;
} json_cursor;

static void spaces(json_cursor *json)
{
    while (json->next != json->end && (*json->next == ' ' || *json->next == '\t' ||
           *json->next == '\r' || *json->next == '\n')) {
        ++json->next;
    }
}

static bool take(json_cursor *json, uint8_t wanted)
{
    spaces(json);
    if (json->next == json->end || *json->next != wanted) {
        return false;
    }
    ++json->next;
    return true;
}

static bool token(json_cursor *json, const uint8_t **text, size_t *length)
{
    if (!take(json, '"')) {
        return false;
    }
    *text = json->next;
    while (json->next != json->end && *json->next >= 0x20 && *json->next < 0x7f &&
           *json->next != '\\' && *json->next != '"') {
        ++json->next;
    }
    *length = (size_t)(json->next - *text);
    if (json->next == json->end || *json->next != '"') {
        return false;
    }
    ++json->next;
    return true;
}

static bool equal(const uint8_t *text, size_t length, const char *value)
{
    return strlen(value) == length && memcmp(text, value, length) == 0;
}

static bool number(json_cursor *json, uint32_t *value)
{
    spaces(json);
    if (json->next == json->end || *json->next < '0' || *json->next > '9') {
        return false;
    }
    if (*json->next == '0' && json->end - json->next > 1 &&
        json->next[1] >= '0' && json->next[1] <= '9') {
        return false;
    }
    *value = 0;
    while (json->next != json->end && *json->next >= '0' && *json->next <= '9') {
        uint32_t digit = (uint32_t)(*json->next++ - '0');
        if (*value > (UINT32_MAX - digit) / 10u) {
            return false;
        }
        *value = 10u * *value + digit;
    }
    return true;
}

static unsigned field(const uint8_t *name, size_t length)
{
    if (equal(name, length, "v")) return VERSION_FIELD;
    if (equal(name, length, "codec")) return CODEC_FIELD;
    if (equal(name, length, "rate")) return RATE_FIELD;
    if (equal(name, length, "frame_ms")) return TIME_FIELD;
    if (equal(name, length, "bitrate")) return BITRATE_FIELD;
    if (equal(name, length, "id")) return ID_FIELD;
    return 0;
}

static bool parse_config(const uint8_t *payload, size_t count, unsigned needed, uint32_t *selection)
{
    json_cursor json = {payload, payload + count};
    unsigned seen = 0;
    if (!take(&json, '{')) {
        return false;
    }
    do {
        const uint8_t *text;
        size_t length;
        if (!token(&json, &text, &length) || !take(&json, ':')) {
            return false;
        }
        unsigned key = field(text, length);
        if (!(key & needed) || (key & seen)) {
            return false;
        }
        seen |= key;
        if (key == CODEC_FIELD) {
            if (!token(&json, &text, &length) || !equal(text, length, "opus")) {
                return false;
            }
            continue;
        }
        uint32_t value;
        if (!number(&json, &value)) {
            return false;
        }
        if ((key == VERSION_FIELD && value != 0) ||
            (key == RATE_FIELD && value != OTD_RATE) ||
            (key == BITRATE_FIELD && value != OTD_BITRATE)) {
            return false;
        }
        if (key == TIME_FIELD) {
            if (value != 10 && value != 20 && value != 40) {
                return false;
            }
        }
        if (key == TIME_FIELD || key == ID_FIELD) {
            *selection = value;
        }
    } while (take(&json, ','));
    if (!take(&json, '}')) {
        return false;
    }
    spaces(&json);
    return seen == needed && json.next == json.end;
}

static void put16(uint8_t *output, unsigned value)
{
    output[0] = (uint8_t)value;
    output[1] = (uint8_t)(value >> 8);
}

static void wire_header(uint8_t *output, unsigned type, unsigned body,
                        uint16_t sequence, uint32_t timestamp)
{
    put16(output, OTD_HEADER + body);
    output[2] = (uint8_t)type;
    output[3] = 0;
    put16(output + 4, sequence);
    put16(output + 6, (uint16_t)timestamp);
    put16(output + 8, (uint16_t)(timestamp >> 16));
}

static void stop(otd_uplink *link)
{
    link->active = false;
    link->partial_frames = 0;
    link->pcm_read = link->pcm_count = 0;
    link->tx_read = link->tx_count = 0;
    memset(link->partial, 0, sizeof(link->partial));
    memset(link->pcm, 0, sizeof(link->pcm));
    memset(link->tx, 0, sizeof(link->tx));
}

void otd_open(otd_uplink *link, const otd_codec *codec, bool authorized)
{
    memset(link, 0, sizeof(*link));
    link->codec = *codec;
    link->connected = authorized && codec->configure && codec->encode;
    link->rx_goal = OTD_PREFIX;
}

void otd_close(otd_uplink *link)
{
    stop(link);
    link->connected = link->greeted = false;
    link->rx_used = 0;
    link->hello_pending = false;
    link->pong_bytes = 0;
    link->rx_goal = OTD_PREFIX;
}

static bool prepare_pong(otd_uplink *link, uint32_t id)
{
    char *body = (char *)link->pong + OTD_PREFIX + OTD_HEADER;
    size_t capacity = sizeof(link->pong) - (OTD_PREFIX + OTD_HEADER);
    int bytes = link->active
        ? snprintf(body, capacity, "{\"id\":%" PRIu32 ",\"pos\":%" PRIu64 "}", id, link->tick)
        : snprintf(body, capacity, "{\"id\":%" PRIu32 ",\"pos\":null}", id);
    if (bytes < 0 || (size_t)bytes >= capacity) {
        link->pong_bytes = 0;
        return false;
    }
    wire_header(link->pong, PONG, (unsigned)bytes, 0, 0);
    link->pong_bytes = OTD_PREFIX + OTD_HEADER + (unsigned)bytes;
    return true;
}

static bool command(otd_uplink *link, const uint8_t *data, size_t count)
{
    const uint8_t *body = data + OTD_HEADER;
    size_t length = count - OTD_HEADER;
    uint32_t selection = 0;
    for (unsigned i = 1; i < OTD_HEADER; ++i) {
        if (data[i] != 0) {
            return false;
        }
    }
    switch (data[0]) {
    case HELLO:
        if (!parse_config(body, length, VERSION_FIELD, &selection)) {
            return false;
        }
        link->greeted = true;
        link->hello_pending = true;
        return true;
    case START:
        if (!link->greeted || link->active ||
            !parse_config(body, length, CODEC_FIELD | RATE_FIELD | TIME_FIELD | BITRATE_FIELD, &selection) ||
            !link->codec.configure(link->codec.context)) {
            return false;
        }
        link->frame_samples = OTD_RATE * selection / 1000u;
        link->packet_bytes = OTD_BITRATE * selection / 8000u;
        link->pong_bytes = 0;
        link->sequence = link->expected_sent = 0;
        link->tick = 0;
        ++link->stream_serial;
        link->first_sent = false;
        link->active = true;
        return true;
    case STOP:
        if (length != 0) {
            return false;
        }
        stop(link);
        link->pong_bytes = 0;
        return true;
    case PING:
        return link->greeted && parse_config(body, length, ID_FIELD, &selection) && prepare_pong(link, selection);
    default:
        return false;
    }
}

bool otd_receive(otd_uplink *link, const uint8_t *bytes, size_t count)
{
    if (!link->connected) {
        return false;
    }
    while (count > 0) {
        size_t take_bytes = link->rx_goal - link->rx_used;
        if (take_bytes > count) {
            take_bytes = count;
        }
        memcpy(link->receive + link->rx_used, bytes, take_bytes);
        bytes += take_bytes;
        count -= take_bytes;
        link->rx_used += (unsigned)take_bytes;
        if (link->rx_used != link->rx_goal) {
            continue;
        }
        if (link->rx_goal == OTD_PREFIX) {
            unsigned length = (unsigned)link->receive[0] | ((unsigned)link->receive[1] << 8);
            if (length < OTD_HEADER || length > OTD_MAX_CONTROL) {
                ++link->stats.invalid_control;
                otd_close(link);
                return false;
            }
            link->rx_goal = length + OTD_PREFIX;
        } else {
            if (!command(link, link->receive + OTD_PREFIX, link->rx_goal - OTD_PREFIX)) {
                ++link->stats.invalid_control;
            }
            link->rx_goal = OTD_PREFIX;
            link->rx_used = 0;
        }
    }
    return true;
}

void otd_capture_tick(otd_uplink *link, const int16_t *pcm)
{
    otd_capture_timed(link, pcm, 0);
}

void otd_capture_timed(otd_uplink *link, const int16_t *pcm, uint64_t first_sample_us)
{
    if (!link->active) {
        return;
    }
    link->tick += OTD_BLOCK_SAMPLES;
    if (link->partial_frames == 0) {
        link->partial_us = first_sample_us;
        link->partial_ok = true;
    }
    unsigned offset = link->partial_frames;
    link->partial_ok = link->partial_ok && pcm != NULL;
    const size_t block_bytes = OTD_BLOCK_SAMPLES * sizeof(*pcm);
    if (offset + OTD_BLOCK_SAMPLES < link->frame_samples) {
        if (link->partial_ok) {
            memcpy(link->partial + offset, pcm, block_bytes);
        }
        link->partial_frames += OTD_BLOCK_SAMPLES;
        return;
    }
    uint16_t sequence = link->sequence++;
    link->partial_frames = 0;
    if (!link->partial_ok) {
        ++link->stats.missing_capture;
        return;
    }
    if (link->pcm_count == OTD_PCM_DEPTH) {
        ++link->stats.pcm_drops;
        link->pcm_read = (link->pcm_read + 1u) % OTD_PCM_DEPTH;
        --link->pcm_count;
    }
    otd_pcm_slot *slot = &link->pcm[(link->pcm_read + link->pcm_count) % OTD_PCM_DEPTH];
    slot->sequence = sequence;
    slot->tick = (uint32_t)(link->tick - link->frame_samples);
    slot->captured_us = link->partial_us;
    if (offset) {
        memcpy(slot->samples, link->partial, offset * sizeof(*pcm));
    }
    memcpy(slot->samples + offset, pcm, block_bytes);
    ++link->pcm_count;
}

bool otd_encode_one(otd_uplink *link)
{
    if (!link->active || !link->pcm_count) {
        return false;
    }
    const otd_pcm_slot *pcm = &link->pcm[link->pcm_read];
    link->pcm_read = (link->pcm_read + 1u) % OTD_PCM_DEPTH;
    --link->pcm_count;
    uint8_t payload[OTD_MAX_AUDIO];
    int written = link->codec.encode(link->codec.context, pcm->samples, link->frame_samples,
                                     payload, link->packet_bytes);
    if (written != (int)link->packet_bytes) {
        ++link->stats.encode_failures;
        return false;
    }
    if (link->tx_count == OTD_TX_DEPTH) {
        ++link->stats.packet_drops;
        link->tx_read = (link->tx_read + 1u) % OTD_TX_DEPTH;
        --link->tx_count;
    }
    otd_tx_slot *slot = &link->tx[(link->tx_read + link->tx_count) % OTD_TX_DEPTH];
    slot->captured_us = pcm->captured_us;
    uint8_t *packet = slot->data;
    wire_header(packet, AUDIO, link->packet_bytes, pcm->sequence, pcm->tick);
    memcpy(packet + OTD_PREFIX + OTD_HEADER, payload, link->packet_bytes);
    ++link->tx_count;
    return true;
}

size_t otd_peek(otd_uplink *link, const uint8_t **bytes)
{
    if (link->hello_pending) {
        *bytes = (const uint8_t *)&hello_reply;
        return OTD_PREFIX + OTD_HEADER + HELLO_BODY_BYTES;
    }
    if (link->pong_bytes) {
        *bytes = link->pong;
        return link->pong_bytes;
    }
    if (!link->active || !link->tx_count) {
        *bytes = NULL;
        return 0;
    }
    uint8_t *packet = link->tx[link->tx_read].data;
    unsigned sequence = (unsigned)packet[4] | ((unsigned)packet[5] << 8);
    packet[3] = (uint8_t)((!link->first_sent || sequence != link->expected_sent) ? RESET : 0);
    *bytes = packet;
    return OTD_PREFIX + OTD_HEADER + link->packet_bytes;
}

uint64_t otd_peek_capture_us(const otd_uplink *link)
{
    if (link->hello_pending || link->pong_bytes || !link->active || !link->tx_count) {
        return 0;
    }
    return link->tx[link->tx_read].captured_us;
}

void otd_expire(otd_uplink *link, uint64_t now_us, unsigned age_budget_us)
{
    while (link->tx_count) {
        uint64_t captured = link->tx[link->tx_read].captured_us;
        if (captured == 0 || captured > now_us || now_us - captured < age_budget_us) {
            break;
        }
        link->tx_read = (link->tx_read + 1u) % OTD_TX_DEPTH;
        --link->tx_count;
        ++link->stats.expired_packets;
    }
}

void otd_consume(otd_uplink *link)
{
    if (link->hello_pending) {
        link->hello_pending = false;
    } else if (link->pong_bytes) {
        link->pong_bytes = 0;
    } else if (link->active && link->tx_count) {
        const uint8_t *packet = link->tx[link->tx_read].data;
        unsigned sequence = (unsigned)packet[4] | ((unsigned)packet[5] << 8);
        link->expected_sent = (uint16_t)(sequence + 1u);
        link->first_sent = true;
        link->tx_read = (link->tx_read + 1u) % OTD_TX_DEPTH;
        --link->tx_count;
    }
}
