#include "otd_opus.h"

size_t otd_opus_size(void)
{
    int bytes = opus_encoder_get_size(1);
    return bytes > 0 ? (size_t)bytes : 0u;
}

bool otd_opus_init(otd_opus *opus, void *storage, size_t bytes, unsigned complexity)
{
    size_t required = otd_opus_size();
    if (!storage || !required || bytes < required ||
        (uintptr_t)storage % _Alignof(max_align_t) != 0 || complexity > 10u) {
        return false;
    }
    opus->encoder = storage;
    opus->complexity = complexity;
    return true;
}

static bool configure(void *context)
{
    otd_opus *opus = context;
    return opus_encoder_init(opus->encoder, OTD_RATE, 1, OPUS_APPLICATION_VOIP) == OPUS_OK &&
           opus_encoder_ctl(opus->encoder, OPUS_SET_BITRATE(OTD_BITRATE)) == OPUS_OK &&
           opus_encoder_ctl(opus->encoder, OPUS_SET_VBR(0)) == OPUS_OK &&
           opus_encoder_ctl(opus->encoder, OPUS_SET_DTX(0)) == OPUS_OK &&
           opus_encoder_ctl(opus->encoder, OPUS_SET_COMPLEXITY((int)opus->complexity)) == OPUS_OK &&
           opus_encoder_ctl(opus->encoder, OPUS_SET_MAX_BANDWIDTH(OPUS_BANDWIDTH_WIDEBAND)) == OPUS_OK;
}

static int encode(void *context, const int16_t *pcm, unsigned frames,
                  uint8_t *output, unsigned bytes)
{
    otd_opus *opus = context;
    return opus_encode(opus->encoder, pcm, (int)frames, output, (opus_int32)bytes);
}

otd_codec otd_opus_codec(otd_opus *opus)
{
    return (otd_codec) {opus, configure, encode};
}
