package dev.overtooth.sdk;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import dev.overtooth.core.OvertoothError;

/** Told when the state of a microphone, its source, or the reason behind them changes. */
public interface MicListener {
    /**
     * Called on every change, in order, on the thread or executor given to {@code addListener}.
     *
     * @param state  the new state
     * @param source where the sound comes from; meaningful when the state is {@link MicState#ACTIVE}
     * @param reason why the earbud is not in use, when it is not: with ACTIVE and {@link MicSource#PHONE} the reason
     *               for the fallback, with FAILED the reason for the failure, with RECONNECTING what was lost.
     *               Null when the earbud is in use or nothing went wrong.
     */
    void onMicState(@NonNull MicState state, @NonNull MicSource source, @Nullable OvertoothError reason);
}
