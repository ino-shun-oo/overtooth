/*
 * Native part of the Overtooth Built-in SDK: Opus through libopus (linked statically).
 *
 * The decoder is what the microphone path needs: besides decoding it conceals a missing frame and can rebuild a frame
 * from the redundant copy in the next packet. The encoder is offered for apps that send their own voice somewhere
 * (the Showcase app's call uses it); the SDK's microphone path does not use it.
 */
#include <jni.h>
#include <stdint.h>
#include <opus.h>

#define NAME(f) Java_dev_overtooth_sdk_internal_NativeOpus_##f

JNIEXPORT jlong JNICALL NAME(decoderOpen)(JNIEnv *env, jclass cls, jint rate)
{
    (void)env; (void)cls;
    int error = 0;
    OpusDecoder *decoder = opus_decoder_create(rate, 1, &error);
    return error == OPUS_OK ? (jlong)(intptr_t)decoder : 0;
}

/* mode 0: decode. mode 1: no packet, conceal. mode 2: rebuild the previous frame from this packet's redundancy. */
JNIEXPORT jint JNICALL NAME(decode)(JNIEnv *env, jclass cls, jlong handle, jbyteArray data, jint length,
                                    jshortArray out, jint samples, jint mode)
{
    (void)cls;
    if (handle == 0) return OPUS_INVALID_STATE;
    jshort *pcm = (*env)->GetShortArrayElements(env, out, NULL);
    if (pcm == NULL) return OPUS_ALLOC_FAIL;
    jbyte *bytes = (mode == 1 || data == NULL) ? NULL : (*env)->GetByteArrayElements(env, data, NULL);
    int got = opus_decode((OpusDecoder *)(intptr_t)handle, (const unsigned char *)bytes, bytes ? length : 0,
                          pcm, samples, mode == 2);
    if (bytes) (*env)->ReleaseByteArrayElements(env, data, bytes, JNI_ABORT);
    (*env)->ReleaseShortArrayElements(env, out, pcm, 0);
    return got;
}

JNIEXPORT jint JNICALL NAME(hasRedundancy)(JNIEnv *env, jclass cls, jbyteArray data, jint length)
{
    (void)cls;
    jbyte *bytes = (*env)->GetByteArrayElements(env, data, NULL);
    if (bytes == NULL) return 0;
    int has = opus_packet_has_lbrr((const unsigned char *)bytes, length);
    (*env)->ReleaseByteArrayElements(env, data, bytes, JNI_ABORT);
    return has > 0;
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
    opus_encoder_ctl(encoder, OPUS_SET_BITRATE(bitrate));
    opus_encoder_ctl(encoder, OPUS_SET_VBR(0));
    opus_encoder_ctl(encoder, OPUS_SET_COMPLEXITY(5));
    return (jlong)(intptr_t)encoder;
}

/* Encodes `samples` samples (one Opus frame) into `out`. Returns bytes written, or a negative Opus error. */
JNIEXPORT jint JNICALL NAME(encode)(JNIEnv *env, jclass cls, jlong handle, jshortArray pcm, jint samples, jbyteArray out)
{
    (void)cls;
    if (handle == 0) return OPUS_INVALID_STATE;
    jshort *in = (*env)->GetShortArrayElements(env, pcm, NULL);
    jbyte *bytes = (*env)->GetByteArrayElements(env, out, NULL);
    if (in == NULL || bytes == NULL) return OPUS_ALLOC_FAIL;
    int got = opus_encode((OpusEncoder *)(intptr_t)handle, in, samples, (unsigned char *)bytes, (*env)->GetArrayLength(env, out));
    (*env)->ReleaseShortArrayElements(env, pcm, in, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, out, bytes, 0);
    return got;
}

JNIEXPORT void JNICALL NAME(encoderClose)(JNIEnv *env, jclass cls, jlong handle)
{
    (void)env; (void)cls;
    if (handle) opus_encoder_destroy((OpusEncoder *)(intptr_t)handle);
}
