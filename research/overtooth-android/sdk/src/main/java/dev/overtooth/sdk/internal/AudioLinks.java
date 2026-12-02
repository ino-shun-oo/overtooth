package dev.overtooth.sdk.internal;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Which paired devices have their audio link up, asked of the A2DP profile. One per process.
 *
 * <p>Used twice: to sort and label devices, and by the connector to tell "the earbud is here and slow to answer"
 * (its audio link is up, so a pending connect is most likely waiting for the earbud to approve it) from "the earbud
 * is not here" (no link at all, so a pending connect is waiting for a page that will not be answered).
 */
public final class AudioLinks {
    private static volatile AudioLinks instance;

    private final Context context;
    private volatile BluetoothProfile a2dp;
    private boolean proxyRequested;

    private AudioLinks(Context context) {
        this.context = context.getApplicationContext();
    }

    public static AudioLinks get(Context context) {
        AudioLinks a = instance;
        if (a == null) {
            synchronized (AudioLinks.class) {
                a = instance;
                if (a == null) instance = a = new AudioLinks(context);
            }
        }
        return a;
    }

    /**
     * Addresses (upper case) of the devices connected for audio. The A2DP profile answers a moment after the first
     * call, so the very first list may be empty; until then the audio system's list of outputs is used, which on some
     * Android versions does not reveal addresses.
     */
    @SuppressLint("MissingPermission")
    public Set<String> connected() {
        Set<String> out = new HashSet<>();
        BluetoothAdapter adapter = RfcommConnector.adapter(context);
        synchronized (this) {
            if (!proxyRequested && adapter != null) {
                proxyRequested = true;
                try {
                    adapter.getProfileProxy(context, new BluetoothProfile.ServiceListener() {
                        @Override
                        public void onServiceConnected(int profile, BluetoothProfile proxy) {
                            a2dp = proxy;
                        }

                        @Override
                        public void onServiceDisconnected(int profile) {
                            a2dp = null;
                        }
                    }, BluetoothProfile.A2DP);
                } catch (RuntimeException e) {
                    proxyRequested = false;
                }
            }
        }
        BluetoothProfile proxy = a2dp;
        if (proxy != null) {
            try {
                for (BluetoothDevice d : proxy.getConnectedDevices()) out.add(d.getAddress().toUpperCase(Locale.ROOT));
                return out;
            } catch (RuntimeException ignored) {
                // permission withdrawn, or the stack restarted: fall through to the audio system
            }
        }
        AudioManager manager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (manager == null || Build.VERSION.SDK_INT < 28) return out;
        for (AudioDeviceInfo d : manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) {
                String address = d.getAddress();
                if (address != null && !address.isEmpty()) out.add(address.toUpperCase(Locale.ROOT));
            }
        }
        return out;
    }

    public boolean isConnected(String address) {
        return address != null && connected().contains(address.toUpperCase(Locale.ROOT));
    }
}
