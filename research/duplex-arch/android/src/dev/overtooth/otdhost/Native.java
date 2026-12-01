package dev.overtooth.otdhost;

/** The AAudio output in jni/otdaudio.c. Present only in builds that include the native library. */
final class Native {
    static final boolean AVAILABLE;

    static {
        boolean ok;
        try {
            System.loadLibrary("otdaudio");
            ok = true;
        } catch (Throwable missing) {
            ok = false;
        }
        AVAILABLE = ok;
    }

    static native long open(int device, int rate, int bufferFrames, int usage);

    static native int write(long handle, short[] data, int count);

    static native int timestamp(long handle, long[] out);

    static native long framesRead(long handle);

    static native int info(long handle, int what);

    static native void close(long handle);

    static native long decoderOpen(int rate);

    static native int decode(long decoder, byte[] data, int length, short[] out, int samples, int mode);

    static native int hasFec(byte[] data, int length);

    static native void decoderClose(long decoder);

    private Native() {
    }
}
