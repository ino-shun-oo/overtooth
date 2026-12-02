/*
 * Native part of the Overtooth Built-in SDK: Opus through libopus (linked statically).
 *
 * The decoder is what the microphone path needs: besides decoding it conceals a missing frame and can rebuild a frame
 * from the redundant copy in the next packet. The encoder is offered for apps that send their own voice somewhere
 * (the Showcase app's call uses it); the SDK's microphone path does not use it.
 *
 * Memory safety (QA-001, 2026-12-03): libopus never sees a Java array's memory. Every call checks its handle, its
 * arrays (null, length) and every count against the real array length, then works on fixed-size local buffers that
 * the JVM fills and empties with Get/Set<Type>ArrayRegion, which are bounds-checked by the JVM itself. A wrong
 * argument returns OPUS_BAD_ARG; nothing outside the arrays and the local buffers can be read or written, whatever
 * the caller passes. The Java side (OpusCodec, OpusFrameDecoder) checks the same things first and throws.
 */
#include <jni.h>
#include <stdint.h>
#include <opus.h>

#define NAME(f) Java_dev_overtooth_sdk_internal_NativeOpus_##f

/* The largest frame Opus has: 120 ms at 48 kHz, mono. */
#define MAX_FRAME_SAMPLES 5760
/* The largest packet libopus produces or accepts for one frame, with room to spare (RFC 6716: 1275 bytes per frame;
   a packet of several frames is at most 3 * 1275 + headers). */
#define MAX_PACKET_BYTES 4000

JNIEXPORT jlong JNICALL NAME(decoderOpen)(JNIEnv *env, jclass cls, jint rate)
{
    (void)env; (void)cls;
    int error = 0;
    OpusDecoder *decoder = opus_decoder_create(rate, 1, &error);
    return error == OPUS_OK ? (jlong)(intptr_t)decoder : 0;
}

/* mode 0: decode. mode 1: no packet, conceal. mode 2: rebuild the previous frame from this packet's redundancy.
   Writes at most `samples` samples to the start of `out`. Returns the samples written, or a negative Opus error. */
JNIEXPORT jint JNICALL NAME(decode)(JNIEnv *env, jclass cls, jlong handle, jbyteArray data, jint length,
                                    jshortArray out, jint samples, jint mode)
{
    (void)cls;
    jshort pcm[MAX_FRAME_SAMPLES];
    unsigned char packet[MAX_PACKET_BYTES];
    if (handle == 0) return OPUS_INVALID_STATE;
    if (out == NULL || mode < 0 || mode > 2) return OPUS_BAD_ARG;
    if (samples <= 0 || samples > MAX_FRAME_SAMPLES || samples > (*env)->GetArrayLength(env, out)) return OPUS_BAD_ARG;
    const unsigned char *in = NULL;
    jint inLength = 0;
    if (mode != 1 && data != NULL) {
        if (length < 0 || length > MAX_PACKET_BYTES || length > (*env)->GetArrayLength(env, data)) return OPUS_BAD_ARG;
        if (length > 0) {
            (*env)->GetByteArrayRegion(env, data, 0, length, (jbyte *)packet);
            if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); return OPUS_BAD_ARG; }
            in = packet;
            inLength = length;
        }
    }
    int got = opus_decode((OpusDecoder *)(intptr_t)handle, in, inLength, pcm, samples, mode == 2);
    if (got > samples) return OPUS_INTERNAL_ERROR;        /* cannot happen: libopus writes at most frame_size */
    if (got > 0) {
        (*env)->SetShortArrayRegion(env, out, 0, got, pcm);
        if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); return OPUS_BAD_ARG; }
    }
    return got;
}

/* 1 if the first `length` bytes of `data` carry a redundant copy of the previous frame, else 0 (also for bad args). */
JNIEXPORT jint JNICALL NAME(hasRedundancy)(JNIEnv *env, jclass cls, jbyteArray data, jint length)
{
    (void)cls;
    unsigned char packet[MAX_PACKET_BYTES];
    if (data == NULL || length <= 0 || length > MAX_PACKET_BYTES || length > (*env)->GetArrayLength(env, data)) return 0;
    (*env)->GetByteArrayRegion(env, data, 0, length, (jbyte *)packet);
    if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); return 0; }
    return opus_packet_has_lbrr(packet, length) > 0;
}

JNIEXPORT void JNICALL NAME(decoderClose)(JNIEnv *env, jclass cls, jlong handle)
{
    (void)env; (void)cls;
    if (handle) opus_decoder_destroy((OpusDecoder *)(intptr_t)handle);
}

/* application: 0 = voice (OPUS_APPLICATION_VOIP), 1 = low delay. Constant bitrate, mono. */
JNIEXPORT jlong JNICALL NAME(encoderOpen)(JNIEnv *env, jclass cls, jint rate, jint bitrate, jint application)
{
    (void)env; (void)cls;
    int error = 0;
    OpusEncoder *encoder = opus_encoder_create(rate, 1, application == 1 ? OPUS_APPLICATION_RESTRICTED_LOWDELAY : OPUS_APPLICATION_VOIP, &error);
    if (error != OPUS_OK) return 0;
    if (opus_encoder_ctl(encoder, OPUS_SET_BITRATE(bitrate)) != OPUS_OK) {
        opus_encoder_destroy(encoder);
        return 0;
    }
    opus_encoder_ctl(encoder, OPUS_SET_VBR(0));
    opus_encoder_ctl(encoder, OPUS_SET_COMPLEXITY(5));
    return (jlong)(intptr_t)encoder;
}

/* Encodes the first `samples` samples of `pcm` (one Opus frame) into the start of `out`. Returns bytes written, or a
   negative Opus error. Reads nothing past `samples`, writes nothing past the bytes it returns. */
JNIEXPORT jint JNICALL NAME(encode)(JNIEnv *env, jclass cls, jlong handle, jshortArray pcm, jint samples, jbyteArray out)
{
    (void)cls;
    jshort in[MAX_FRAME_SAMPLES];
    unsigned char packet[MAX_PACKET_BYTES];
    if (handle == 0) return OPUS_INVALID_STATE;
    if (pcm == NULL || out == NULL) return OPUS_BAD_ARG;
    if (samples <= 0 || samples > MAX_FRAME_SAMPLES || samples > (*env)->GetArrayLength(env, pcm)) return OPUS_BAD_ARG;
    jint capacity = (*env)->GetArrayLength(env, out);
    if (capacity <= 0) return OPUS_BUFFER_TOO_SMALL;
    if (capacity > MAX_PACKET_BYTES) capacity = MAX_PACKET_BYTES;
    (*env)->GetShortArrayRegion(env, pcm, 0, samples, in);
    if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); return OPUS_BAD_ARG; }
    int got = opus_encode((OpusEncoder *)(intptr_t)handle, in, samples, packet, capacity);
    if (got > capacity) return OPUS_INTERNAL_ERROR;       /* cannot happen: libopus writes at most max_data_bytes */
    if (got > 0) {
        (*env)->SetByteArrayRegion(env, out, 0, got, (const jbyte *)packet);
        if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); return OPUS_BAD_ARG; }
    }
    return got;
}

JNIEXPORT void JNICALL NAME(encoderClose)(JNIEnv *env, jclass cls, jlong handle)
{
    (void)env; (void)cls;
    if (handle) opus_encoder_destroy((OpusEncoder *)(intptr_t)handle);
}
