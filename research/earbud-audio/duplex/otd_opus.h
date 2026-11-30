#ifndef OVERTOOTH_OTD_OPUS_H
#define OVERTOOTH_OTD_OPUS_H

#include "otd_uplink.h"
#include <opus.h>

typedef struct {
    OpusEncoder *encoder;
    unsigned complexity;
} otd_opus;

size_t otd_opus_size(void);

/* Storage must be aligned for max_align_t and remain live for the connection. */
bool otd_opus_init(otd_opus *opus, void *storage, size_t bytes, unsigned complexity);
otd_codec otd_opus_codec(otd_opus *opus);

#endif
