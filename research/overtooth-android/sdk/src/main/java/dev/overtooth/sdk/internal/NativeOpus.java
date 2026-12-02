package dev.overtooth.sdk.internal;

/** libopus through JNI (see src/main/cpp/overtooth_jni.c). Not part of the public API. */
public final class NativeOpus {
    /** False if the native library is missing for this device's processor (shipped: arm64-v8a, armeabi-v7a, x86_64). */
    public static final boolean AVAILABLE;

    static {
        boolean ok;
        try {
            System.loadLibrary("overtooth");
            ok = true;
        } catch (UnsatisfiedLinkError e) {
            ok = false;
        }
        AVAILABLE = ok;
    }

    private NativeOpus() {
    }

    public static native long decoderOpen(int rate);

    public static native int decode(long handle, byte[] data, int length, short[] out, int samples, int mode);

    public static native int hasRedundancy(byte[] data, int length);

    public static native void decoderClose(long handle);

    public static native long encoderOpen(int rate, int bitrate, int application);

    public static native int encode(long handle, short[] pcm, int samples, byte[] out);

    public static native void encoderClose(long handle);
}
