package dev.overtooth.sdk;

import androidx.annotation.NonNull;

/** Receives microphone sound. Called on the audio thread of the SDK: return quickly, never block, never touch the UI. */
public interface MicAudioListener {
    /**
     * Called with each block of microphone sound, in order.
     *
     * @param pcm         samples, mono, 16 bit. Valid only during the call: copy what you keep.
     * @param sampleCount samples in this block. About one frame (5 to 20 ms), and it varies by a sample or two:
     *                    the SDK stretches each frame slightly to follow the clock of the earbud.
     * @param info        what the block is. Reused between calls.
     */
    void onMicAudio(@NonNull short[] pcm, int sampleCount, @NonNull MicAudioInfo info);
}
