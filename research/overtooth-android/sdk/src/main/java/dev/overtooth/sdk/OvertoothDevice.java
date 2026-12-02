package dev.overtooth.sdk;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** A paired Bluetooth audio device, as {@link Overtooth#devices()} lists it. Immutable. */
public final class OvertoothDevice {

    /** What the phone knows about the device's Overtooth support before connecting. */
    public enum Support {
        /** The phone remembers the Overtooth Duplex service in the device's service list. */
        LISTED,
        /** The phone remembers the device's services and Overtooth is not among them: an ordinary headset. */
        NOT_LISTED,
        /** The phone remembers nothing about the device's services. Connecting will tell. */
        UNKNOWN
    }

    /** Name shown in the phone's Bluetooth settings (the user's alias if there is one). Never null. */
    @NonNull
    public final String name;
    /** Bluetooth address. Treat it as personal data: do not log it or send it anywhere. */
    @NonNull
    public final String address;
    /** What the phone knows about the device's Overtooth support. Never null. */
    @NonNull
    public final Support support;
    /** True if this device is connected as an audio output of this phone (the stereo music link is up). */
    public final boolean audioConnected;

    /**
     * Describes a device. Apps get devices from {@link Overtooth#devices()}; this constructor is public for tests.
     *
     * @param name           the shown name; null or empty becomes "Bluetooth device"
     * @param address        the Bluetooth address (or any stable id in a test); identifies the device in equals
     * @param support        what is known about its Overtooth support
     * @param audioConnected whether it is connected as an audio output
     * @throws IllegalArgumentException if address or support is null
     */
    public OvertoothDevice(@Nullable String name, @NonNull String address, @NonNull Support support, boolean audioConnected) {
        if (address == null || support == null) throw new IllegalArgumentException("address and support must not be null");
        this.name = name == null || name.isEmpty() ? "Bluetooth device" : name;
        this.address = address;
        this.support = support;
        this.audioConnected = audioConnected;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof OvertoothDevice && ((OvertoothDevice) other).address.equals(address);
    }

    @Override
    public int hashCode() {
        return address.hashCode();
    }

    @Override
    public String toString() {
        return name + " (" + support + ")";                  // no address: this may end up in a log
    }
}
