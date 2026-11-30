#include "pi_pcm.h"

#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

_Static_assert((unsigned)OT_MIC_MAX_SAMPLES == (unsigned)OTD_BLOCK_SAMPLES,
               "the Linux HAL produces one portable 10 ms voice block");

uint64_t pi_now_us(void)
{
    struct timespec now;
    if (clock_gettime(CLOCK_MONOTONIC, &now) != 0) {
        return 0;
    }
    return (uint64_t)now.tv_sec * UINT64_C(1000000) + (uint64_t)now.tv_nsec / 1000u;
}

void pi_pcm_close(pi_pcm *capture)
{
    if (capture->device) {
        snd_pcm_close(capture->device);
    }
    memset(capture, 0, sizeof(*capture));
}

static int configure(snd_pcm_t *device)
{
    snd_pcm_hw_params_t *hw;
    snd_pcm_sw_params_t *sw;
    snd_pcm_hw_params_alloca(&hw);
    snd_pcm_sw_params_alloca(&sw);
    unsigned rate = OT_CODEC_RATE;
    snd_pcm_uframes_t period = OT_BLOCK_FRAMES;
    snd_pcm_uframes_t buffer = 4 * OT_BLOCK_FRAMES;
    int err;
    if ((err = snd_pcm_hw_params_any(device, hw)) < 0 ||
        (err = snd_pcm_hw_params_set_access(device, hw, SND_PCM_ACCESS_RW_INTERLEAVED)) < 0 ||
        (err = snd_pcm_hw_params_set_format(device, hw, SND_PCM_FORMAT_S16_LE)) < 0 ||
        (err = snd_pcm_hw_params_set_channels(device, hw, 1)) < 0 ||
        (err = snd_pcm_hw_params_set_rate_near(device, hw, &rate, NULL)) < 0 ||
        (err = snd_pcm_hw_params_set_period_size_near(device, hw, &period, NULL)) < 0 ||
        (err = snd_pcm_hw_params_set_buffer_size_near(device, hw, &buffer)) < 0 ||
        (err = snd_pcm_hw_params(device, hw)) < 0) {
        return err;
    }
    if (rate != OT_CODEC_RATE) {
        return -EINVAL;
    }
    if (snd_pcm_sw_params_current(device, sw) == 0 &&
        snd_pcm_sw_params_set_tstamp_mode(device, sw, SND_PCM_TSTAMP_ENABLE) == 0 &&
        snd_pcm_sw_params_set_tstamp_type(device, sw, SND_PCM_TSTAMP_TYPE_MONOTONIC) == 0) {
        (void)snd_pcm_sw_params(device, sw);
    }
    if (snd_pcm_get_params(device, &buffer, &period) == 0) {
        printf("OTD_PCM rate=%u period_frames=%lu buffer_frames=%lu\n", rate, period, buffer);
    }
    return snd_pcm_start(device);
}

bool pi_pcm_open(pi_pcm *capture, const char *name)
{
    int err = snd_pcm_open(&capture->device, name, SND_PCM_STREAM_CAPTURE, SND_PCM_NONBLOCK);
    if (err >= 0) {
        err = configure(capture->device);
    }
    if (err < 0) {
        fprintf(stderr, "capture_open_failed %s\n", snd_strerror(err));
        pi_pcm_close(capture);
        return false;
    }
    return ot_audio_init(&capture->dsp, OTD_RATE);
}

static int recover(pi_pcm *capture, int err)
{
    if (err == -EAGAIN || err == -EINTR) {
        return 0;
    }
    if (err == -EPIPE || err == -ESTRPIPE) {
        if (snd_pcm_prepare(capture->device) == 0 &&
            snd_pcm_start(capture->device) == 0) {
            capture->filled = 0;
            (void)ot_audio_init(&capture->dsp, OTD_RATE);
            return -1;
        }
    }
    fprintf(stderr, "capture_read_failed %s\n", snd_strerror(err));
    return -2;
}

int pi_pcm_read(pi_pcm *capture, uint64_t *first_us)
{
    snd_pcm_sframes_t ready = snd_pcm_avail_update(capture->device);
    if (ready < 0) {
        return recover(capture, (int)ready);
    }
    unsigned needed = OT_BLOCK_FRAMES - capture->filled;
    if (ready < (snd_pcm_sframes_t)needed) {
        return 0;
    }
    snd_htimestamp_t stamp;
    snd_pcm_uframes_t available;
    uint64_t now = pi_now_us();
    uint64_t clock_us = now;
    if (snd_pcm_htimestamp(capture->device, &available, &stamp) == 0 && stamp.tv_sec >= 0) {
        uint64_t candidate = (uint64_t)stamp.tv_sec * UINT64_C(1000000) + (uint64_t)stamp.tv_nsec / 1000u;
        if (candidate <= now + 1000u && candidate + 100000u >= now) {
            clock_us = candidate;
            ready = (snd_pcm_sframes_t)available;
        }
    }
    uint64_t queued = (uint64_t)ready * UINT64_C(1000000) / OT_CODEC_RATE;
    if (!capture->filled) {
        capture->first_us = clock_us > queued ? clock_us - queued : 1u;
    }
    snd_pcm_sframes_t frames = snd_pcm_readi(capture->device, capture->microphone + capture->filled, needed);
    if (frames < 0) {
        return recover(capture, (int)frames);
    }
    capture->filled += (unsigned)frames;
    if (capture->filled < OT_BLOCK_FRAMES) {
        return 0;
    }
    *first_us = capture->first_us;
    capture->filled = 0;
    size_t samples = ot_audio_process_mic(&capture->dsp, capture->microphone, capture->pcm);
    for (unsigned i = 0; i < OTD_BLOCK_SAMPLES; ++i) {
        unsigned absolute = (unsigned)abs((int)capture->pcm[i]);
        if (absolute > capture->level) {
            capture->level = absolute;
        }
    }
    return samples == OTD_BLOCK_SAMPLES ? 1 : -2;
}
