/*
 * A thin doorway from the Java app to AAudio, Android's low-delay audio output.
 *
 * Why: the Java AudioTrack path left about 36 ms between "written" and "out of the speaker" however small the
 * buffer was made. AAudio can use a memory-mapped path to the audio hardware where that is a few milliseconds.
 * Whether a phone has that path is the phone maker's choice; this code works either way and reports the burst size
 * so the result can be read.
 */
#include <aaudio/AAudio.h>
#include <jni.h>
#include <stdint.h>
#include <time.h>

#define NAME(f) Java_dev_overtooth_otdhost_Native_##f

JNIEXPORT jlong JNICALL NAME(open)(JNIEnv *env, jclass cls, jint device, jint rate, jint bufferFrames, jint usage)
{
    (void)env; (void)cls;
    AAudioStreamBuilder *builder;
    if (AAudio_createStreamBuilder(&builder) != AAUDIO_OK) return 0;
    AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
    AAudioStreamBuilder_setSampleRate(builder, rate);
    AAudioStreamBuilder_setChannelCount(builder, 1);
    AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_I16);
    AAudioStreamBuilder_setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setUsage(builder, usage);
    if (device > 0) AAudioStreamBuilder_setDeviceId(builder, device);
    AAudioStream *stream = NULL;
    aaudio_result_t result = AAudioStreamBuilder_openStream(builder, &stream);
    AAudioStreamBuilder_delete(builder);
    if (result != AAUDIO_OK || stream == NULL) return 0;
    int32_t burst = AAudioStream_getFramesPerBurst(stream);
    AAudioStream_setBufferSizeInFrames(stream, bufferFrames > burst * 2 ? bufferFrames : burst * 2);
    if (AAudioStream_requestStart(stream) != AAUDIO_OK) {
        AAudioStream_close(stream);
        return 0;
    }
    return (jlong)(intptr_t)stream;
}

/* Never waits: returns how many samples were taken (0 if the buffer is full), or a negative error. */
JNIEXPORT jint JNICALL NAME(write)(JNIEnv *env, jclass cls, jlong handle, jshortArray data, jint count)
{
    (void)cls;
    jshort *samples = (*env)->GetShortArrayElements(env, data, NULL);
    jint taken = AAudioStream_write((AAudioStream *)(intptr_t)handle, samples, count, 0);
    (*env)->ReleaseShortArrayElements(env, data, samples, JNI_ABORT);
    return taken;
}

/* out[0] = a frame position, out[1] = the monotonic time (ns) that frame reached the output. Returns 1 if valid. */
JNIEXPORT jint JNICALL NAME(timestamp)(JNIEnv *env, jclass cls, jlong handle, jlongArray out)
{
    (void)cls;
    int64_t position = 0, nanos = 0;
    if (AAudioStream_getTimestamp((AAudioStream *)(intptr_t)handle, CLOCK_MONOTONIC, &position, &nanos) != AAUDIO_OK) return 0;
    jlong values[2] = {position, nanos};
    (*env)->SetLongArrayRegion(env, out, 0, 2, values);
    return 1;
}

JNIEXPORT jlong JNICALL NAME(framesRead)(JNIEnv *env, jclass cls, jlong handle)
{
    (void)env; (void)cls;
    return AAudioStream_getFramesRead((AAudioStream *)(intptr_t)handle);
}

/* what = 0 burst size, 1 buffer size, 2 buffer capacity, 3 underrun count, 4 sample rate, 5 device id */
JNIEXPORT jint JNICALL NAME(info)(JNIEnv *env, jclass cls, jlong handle, jint what)
{
    (void)env; (void)cls;
    AAudioStream *stream = (AAudioStream *)(intptr_t)handle;
    switch (what) {
    case 0: return AAudioStream_getFramesPerBurst(stream);
    case 1: return AAudioStream_getBufferSizeInFrames(stream);
    case 2: return AAudioStream_getBufferCapacityInFrames(stream);
    case 3: return AAudioStream_getXRunCount(stream);
    case 4: return AAudioStream_getSampleRate(stream);
    default: return AAudioStream_getDeviceId(stream);
    }
}

JNIEXPORT void JNICALL NAME(close)(JNIEnv *env, jclass cls, jlong handle)
{
    (void)env; (void)cls;
    AAudioStream *stream = (AAudioStream *)(intptr_t)handle;
    AAudioStream_requestStop(stream);
    AAudioStream_close(stream);
}

/*
 * Opus decoding inside the app (libopus, linked statically).
 *
 * The platform decoder used before could only decode frames that were there. libopus can also invent a plausible
 * continuation when a frame is missing (packet loss concealment, PLC) and can rebuild a lost frame from the redundant
 * copy that the next packet carries, if the sender turned that on (forward error correction, FEC).
 */
#include <opus.h>

JNIEXPORT jlong JNICALL NAME(decoderOpen)(JNIEnv *env, jclass cls, jint rate)
{
    (void)env; (void)cls;
    int error = 0;
    OpusDecoder *decoder = opus_decoder_create(rate, 1, &error);
    return error == OPUS_OK ? (jlong)(intptr_t)decoder : 0;
}

/*
 * mode 0: decode this frame. mode 1: no frame, conceal (data ignored). mode 2: rebuild the PREVIOUS frame from the
 * redundancy inside this one. Returns samples written, or a negative Opus error.
 */
JNIEXPORT jint JNICALL NAME(decode)(JNIEnv *env, jclass cls, jlong handle, jbyteArray data, jint length,
                                    jshortArray out, jint samples, jint mode)
{
    (void)cls;
    jshort *pcm = (*env)->GetShortArrayElements(env, out, NULL);
    jbyte *bytes = (mode == 1 || data == NULL) ? NULL : (*env)->GetByteArrayElements(env, data, NULL);
    int got = opus_decode((OpusDecoder *)(intptr_t)handle, (const unsigned char *)bytes, bytes ? length : 0,
                          pcm, samples, mode == 2);
    if (bytes) (*env)->ReleaseByteArrayElements(env, data, bytes, JNI_ABORT);
    (*env)->ReleaseShortArrayElements(env, out, pcm, 0);
    return got;
}

/* 1 if this packet carries a redundant copy of the frame before it. */
JNIEXPORT jint JNICALL NAME(hasFec)(JNIEnv *env, jclass cls, jbyteArray data, jint length)
{
    (void)cls;
    jbyte *bytes = (*env)->GetByteArrayElements(env, data, NULL);
    int has = opus_packet_has_lbrr((const unsigned char *)bytes, length);
    (*env)->ReleaseByteArrayElements(env, data, bytes, JNI_ABORT);
    return has > 0;
}

JNIEXPORT void JNICALL NAME(decoderClose)(JNIEnv *env, jclass cls, jlong handle)
{
    (void)env; (void)cls;
    opus_decoder_destroy((OpusDecoder *)(intptr_t)handle);
}
