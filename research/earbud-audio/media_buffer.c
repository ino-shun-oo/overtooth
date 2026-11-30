#include "media_buffer.h"

#include <string.h>

static const uint32_t TIMESTAMP_HALF_RANGE = UINT32_C(0x80000000);

enum {
    OT_FADE_FRAMES = 96,
    OT_LEVEL_SMOOTHING = 64,
    OT_SLEW_PPM = 60,
    OT_EMPTY_BLOCK_LIMIT = 3,
};

_Static_assert((OT_MEDIA_CAPACITY & (OT_MEDIA_CAPACITY - 1)) == 0, "queue must be a power of two");
_Static_assert(OT_MEDIA_CAPACITY % 8 == 0, "occupancy bitmap must hold the queue");

static int clamp(int value, int limit)
{
    if (value > limit) {
        return limit;
    }
    if (value < -limit) {
        return -limit;
    }
    return value;
}

static bool test_slot(const ot_media_buffer *buffer, unsigned slot)
{
    return (buffer->occupied[slot / 8] & (1u << (slot % 8))) != 0;
}

bool ot_media_buffer_start(ot_media_buffer *buffer, unsigned rate, uint32_t first_timestamp,
                           unsigned preroll, int max_correction_ppm)
{
    if (preroll < OT_MEDIA_MIN_PREROLL || preroll > OT_MEDIA_CAPACITY / 2 ||
        max_correction_ppm < 0 || max_correction_ppm > OT_MEDIA_MAX_PPM ||
        (rate != 44100 && rate != 48000)) {
        return false;
    }
    memset(buffer, 0, sizeof(*buffer));
    if (!ot_media_src_init(&buffer->src, rate)) {
        return false;
    }
    buffer->read_timestamp = first_timestamp;
    buffer->preroll = preroll;
    buffer->source_rate = rate;
    buffer->queue_estimate_q8 = (int)preroll * 256;
    buffer->max_correction = max_correction_ppm;
    return true;
}

size_t ot_media_buffer_push(ot_media_buffer *buffer, uint32_t timestamp,
                            const int16_t *input, size_t frames)
{
    uint32_t offset = timestamp - buffer->read_timestamp;
    if (offset >= TIMESTAMP_HALF_RANGE) {
        size_t late = (size_t)(buffer->read_timestamp - timestamp);
        if (late >= frames) {
            buffer->stats.late += frames;
            return 0;
        }
        buffer->stats.late += late;
        timestamp += (uint32_t)late;
        input += late * 2;
        frames -= late;
        offset = 0;
    }
    if (buffer->rebuffering && buffer->queued == 0 && offset >= OT_MEDIA_CAPACITY && frames > 0) {
        buffer->read_timestamp = timestamp;
        offset = 0;
    }
    if (offset >= OT_MEDIA_CAPACITY) {
        buffer->stats.overflow += frames;
        return 0;
    }
    size_t room = OT_MEDIA_CAPACITY - offset;
    if (frames > room) {
        buffer->stats.overflow += frames - room;
        frames = room;
    }

    unsigned slot = timestamp & (OT_MEDIA_CAPACITY - 1u);
    size_t stored = 0;
    for (size_t i = 0; i < frames; ++i) {
        if (test_slot(buffer, slot)) {
            ++buffer->stats.duplicates;
        } else {
            buffer->samples[slot][0] = input[2 * i];
            buffer->samples[slot][1] = input[2 * i + 1];
            buffer->occupied[slot / 8] |= (uint8_t)(1u << (slot % 8));
            ++stored;
        }
        slot = (slot + 1u) & (OT_MEDIA_CAPACITY - 1u);
    }
    buffer->stats.received += stored;
    buffer->queued += (unsigned)stored;
    if (buffer->queued > buffer->stats.peak_frames) {
        buffer->stats.peak_frames = buffer->queued;
    }
    return stored;
}

static void update_clock(ot_media_buffer *buffer)
{
    if (buffer->max_correction == 0) {
        return;
    }
    int instant = (int)buffer->queued * 256;
    buffer->queue_estimate_q8 += (instant - buffer->queue_estimate_q8) / OT_LEVEL_SMOOTHING;
    int error_q8 = buffer->queue_estimate_q8 - (int)buffer->preroll * 256;
    int target = clamp(error_q8 * 6 / 256, buffer->max_correction);
    buffer->correction += clamp(target - buffer->correction, OT_SLEW_PPM);
}

static void consume_frame(ot_media_buffer *buffer, int16_t *dest)
{
    unsigned slot = buffer->read_timestamp++ & (OT_MEDIA_CAPACITY - 1u);

    if (test_slot(buffer, slot)) {
        buffer->occupied[slot / 8] &= (uint8_t)~(1u << (slot % 8));
        --buffer->queued;
        if (buffer->missing_run > 0) {
            int gain = (int)(OT_FADE_FRAMES - buffer->missing_run);
            for (size_t channel = 0; channel < 2; ++channel) {
                buffer->recovery_origin[channel] =
                    (int16_t)((int)buffer->last_playable[channel] * gain / OT_FADE_FRAMES);
            }
            buffer->missing_run = 0;
            buffer->recovery_remaining = OT_FADE_FRAMES;
        }
        unsigned gain = OT_FADE_FRAMES - buffer->recovery_remaining;
        for (size_t channel = 0; channel < 2; ++channel) {
            int mixed = (int)buffer->samples[slot][channel] * (int)gain +
                        (int)buffer->recovery_origin[channel] * (int)buffer->recovery_remaining;
            dest[channel] = (int16_t)(mixed / OT_FADE_FRAMES);
            buffer->last_playable[channel] = dest[channel];
        }
        if (buffer->recovery_remaining > 0) {
            --buffer->recovery_remaining;
        }
    } else {
        if (buffer->missing_run < OT_FADE_FRAMES) {
            ++buffer->missing_run;
        }
        unsigned gain = OT_FADE_FRAMES - buffer->missing_run;
        for (size_t channel = 0; channel < 2; ++channel) {
            dest[channel] = (int16_t)((int)buffer->last_playable[channel] * (int)gain / OT_FADE_FRAMES);
        }
        ++buffer->stats.concealed;
    }
    ++buffer->stats.played;
}

bool ot_media_buffer_render(ot_media_buffer *buffer, int16_t *output)
{
    if (!buffer->playing && buffer->queued < buffer->preroll) {
        for (size_t i = 0; i < OT_STEREO_SAMPLES; ++i) {
            output[i] = 0;
        }
        if (buffer->rebuffering) {
            ++buffer->stats.rebuffer_blocks;
        } else {
            ++buffer->stats.preroll_blocks;
        }
        return true;
    }
    buffer->playing = true;
    buffer->rebuffering = false;
    update_clock(buffer);
    size_t frames = ot_media_src_frames(&buffer->src, buffer->correction);
    if (frames == 0 || frames > OT_MEDIA_MAX_INPUT) {
        return false;
    }
    uint64_t previous_concealed = buffer->stats.concealed;
    for (size_t i = 0; i < frames; ++i) {
        consume_frame(buffer, &buffer->pending[2 * i]);
    }
    if (!ot_media_src_process(&buffer->src, buffer->correction, buffer->pending, frames, output)) {
        return false;
    }
    if (buffer->stats.concealed - previous_concealed == frames) {
        ++buffer->empty_blocks;
    } else {
        buffer->empty_blocks = 0;
    }
    if (buffer->empty_blocks == OT_EMPTY_BLOCK_LIMIT) {
        buffer->playing = false;
        buffer->rebuffering = true;
        buffer->empty_blocks = 0;
        buffer->correction = 0;
        buffer->queue_estimate_q8 = (int)buffer->preroll * 256;
        ++buffer->stats.rebuffers;
        (void)ot_media_src_init(&buffer->src, buffer->source_rate);
    }
    return true;
}
