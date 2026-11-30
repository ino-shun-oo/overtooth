#ifndef OVERTOOTH_PI_PCM_H
#define OVERTOOTH_PI_PCM_H

#include "audio_router.h"
#include "otd_uplink.h"
#include <alsa/asoundlib.h>

typedef struct {
    snd_pcm_t *device;
    ot_audio_router dsp;
    int16_t microphone[OT_BLOCK_FRAMES];
    int16_t pcm[OTD_BLOCK_SAMPLES];
    uint64_t first_us;
    unsigned filled;
    unsigned level;
} pi_pcm;

bool pi_pcm_open(pi_pcm *capture, const char *name);
void pi_pcm_close(pi_pcm *capture);

/* 1 = a block, 0 = no complete block yet, -1 = recoverable gap, -2 = lost device. */
int pi_pcm_read(pi_pcm *capture, uint64_t *first_us);
uint64_t pi_now_us(void);

#endif
