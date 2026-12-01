#include "audio_session.h"

#include <string.h>

bool ot_session_init(ot_audio_session *session, const ot_audio_hal *hal)
{
    memset(session, 0, sizeof(*session));
    if (!hal->detect || !hal->play) {
        return false;
    }
    session->hal = *hal;
    session->capabilities = hal->detect(hal->context);
    if (!hal->capture || !hal->uplink) {
        session->capabilities &= ~(uint32_t)(OT_HAL_CAPTURE_AND_PLAY |
                                             OT_HAL_UPLINK_8K | OT_HAL_UPLINK_16K);
    }
    return (session->capabilities & OT_HAL_STEREO_PLAYBACK) != 0;
}

uint32_t ot_session_media_start(ot_audio_session *session, unsigned source_rate,
                                uint32_t first_timestamp, unsigned preroll, int max_ppm)
{
    if (!ot_media_buffer_start(&session->media, source_rate, first_timestamp, preroll, max_ppm)) {
        return 0;
    }
    ++session->media_generation;
    if (session->media_generation == 0) {
        ++session->media_generation;
    }
    session->media_active = true;
    return session->media_generation;
}

void ot_session_media_stop(ot_audio_session *session, uint32_t generation)
{
    if (generation == session->media_generation) {
        session->media_active = false;
    }
}

size_t ot_session_media_push(ot_audio_session *session, uint32_t generation,
                             uint32_t timestamp, const int16_t *pcm, size_t frames)
{
    if (!session->media_active || generation != session->media_generation) {
        return 0;
    }
    return ot_media_buffer_push(&session->media, timestamp, pcm, frames);
}

bool ot_session_set_voice(ot_audio_session *session, unsigned rate)
{
    if (rate == 0) {
        (void)ot_audio_init(&session->router, 8000);
        session->voice_rate = 0;
        return true;
    }
    uint32_t needed;
    switch (rate) {
    case 8000: needed = OT_HAL_UPLINK_8K | OT_HAL_CAPTURE_AND_PLAY; break;
    case 16000: needed = OT_HAL_UPLINK_16K | OT_HAL_CAPTURE_AND_PLAY; break;
    default: return false;
    }
    if ((session->capabilities & needed) != needed) {
        return false;
    }
    if (rate != session->voice_rate) {
        if (!ot_audio_init(&session->router, rate)) {
            return false;
        }
        session->voice_rate = rate;
    }
    return true;
}

bool ot_session_tick(ot_audio_session *session)
{
    const int16_t *music = NULL;
    const int16_t *mic = NULL;
    void *context = session->hal.context;
    bool voice_active = session->voice_rate != 0;
    ++session->stats.blocks;

    if (session->media_active) {
        if (!ot_media_buffer_render(&session->media, session->stereo)) {
            return false;
        }
        music = session->stereo;
    }
    if (voice_active) {
        if (session->hal.capture(context, session->mic)) {
            mic = session->mic;
        } else {
            ++session->stats.capture_failures;
        }
    }
    ot_audio_block_result result = ot_audio_process(&session->router, voice_active, music,
                                                    NULL, mic, session->stereo, session->uplink);
    bool success = session->hal.play(context, session->stereo);
    if (!success) {
        ++session->stats.playback_failures;
    }
    if (result.mic_samples > 0) {
        if (session->hal.uplink(context, session->voice_rate, session->uplink, result.mic_samples)) {
            session->stats.uplink_frames += result.mic_samples;
        } else {
            ++session->stats.uplink_failures;
        }
    }
    return success;
}
