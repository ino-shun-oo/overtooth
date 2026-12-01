package dev.overtooth.sdk;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import dev.overtooth.core.OvertoothError;
import dev.overtooth.sdk.internal.NativeOpus;
import dev.overtooth.sdk.internal.RfcommConnector;

/**
 * Entry point of Overtooth Built-in: an app's own microphone path to an Overtooth earbud that leaves the music alone.
 *
 * <p>With an ordinary Bluetooth headset, using its microphone means the hands-free link, and the hands-free link
 * replaces stereo music with call-quality mono for as long as the microphone is on. An Overtooth earbud sends its
 * microphone as data next to the music stream instead. That only works in an app that asks for it: this SDK is how
 * an app asks.
 *
 * <pre>{@code
 * Overtooth overtooth = Overtooth.get(context);
 * if (!overtooth.hasPermissions()) { requestPermissions(overtooth.requiredPermissions(), 1); return; }
 * OvertoothDevice device = overtooth.activeDevice();          // the headset the music is playing on, or null
 * OvertoothMic mic = overtooth.openMicrophone(device, new MicOptions());
 * mic.addListener(overtooth.mainExecutor(), (state, source, reason) -> { ... });   // ACTIVE + EARBUD, or ACTIVE + PHONE (fallback)
 * mic.addAudioListener((pcm, count, info) -> encoder.feed(pcm, count));              // 16 kHz mono, on an audio thread
 * mic.start();
 * ...
 * mic.stop();
 * }</pre>
 *
 * <p>Music playback needs nothing from this SDK: play it as media (USAGE_MEDIA) as any app does, and play the far
 * end of a call as media too, so both stay on the stereo link.
 */
public final class Overtooth {
    /** Version of this SDK, as in the Maven coordinate {@code dev.overtooth:overtooth-sdk:VERSION}. */
    public static final String VERSION = BuildConfig.SDK_VERSION;
    /** Version of the Overtooth Duplex protocol this SDK speaks (the {@code v} of HELLO). */
    public static final int PROTOCOL_VERSION = dev.overtooth.core.OtdPacket.VERSION;

    private static volatile Overtooth instance;
    private final Context context;
    private volatile BluetoothProfile a2dp;
    private boolean proxyRequested;

    private Overtooth(Context context) {
        this.context = context.getApplicationContext();
    }

    /** The SDK for this app. Holds only the application context; cheap to call. */
    public static Overtooth get(Context context) {
        Overtooth o = instance;
        if (o == null) {
            synchronized (Overtooth.class) {
                o = instance;
                if (o == null) instance = o = new Overtooth(context);
            }
        }
        return o;
    }

    /**
     * Runtime permissions the app must hold before {@link #devices()} or {@link #openMicrophone}: BLUETOOTH_CONNECT on
     * Android 12 and later, plus RECORD_AUDIO (for the phone-microphone fallback). Request them from an Activity.
     */
    public String[] requiredPermissions() {
        List<String> list = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) list.add(Manifest.permission.BLUETOOTH_CONNECT);
        list.add(Manifest.permission.RECORD_AUDIO);
        return list.toArray(new String[0]);
    }

    /** True if every permission in {@link #requiredPermissions()} is granted. */
    public boolean hasPermissions() {
        for (String p : requiredPermissions()) {
            if (context.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        }
        return true;
    }

    /** True if only the Bluetooth permission is held (enough for the earbud; the fallback will not work). */
    public boolean hasBluetoothPermission() {
        return RfcommConnector.permitted(context);
    }

    /**
     * Why the SDK cannot work at the moment, or null if it can: Bluetooth off, permission missing, or this phone's
     * processor not supported (the native decoder ships for arm64).
     */
    public OvertoothError unavailableReason() {
        if (!NativeOpus.AVAILABLE) return OvertoothError.DECODER_FAILED;
        if (!RfcommConnector.permitted(context)) return OvertoothError.PERMISSION_MISSING;
        BluetoothAdapter adapter = RfcommConnector.adapter(context);
        if (adapter == null || !adapter.isEnabled()) return OvertoothError.BLUETOOTH_UNAVAILABLE;
        return null;
    }

    /**
     * Paired Bluetooth audio devices: the one music is playing on first, then devices that list the Overtooth service,
     * then the rest by name. Empty if Bluetooth is off or the permission is missing (see {@link #unavailableReason()}).
     * Pairing itself is done in the phone's Bluetooth settings; the SDK never pairs.
     */
    @SuppressLint("MissingPermission")
    public List<OvertoothDevice> devices() {
        List<OvertoothDevice> out = new ArrayList<>();
        if (!RfcommConnector.permitted(context)) return out;
        BluetoothAdapter adapter = RfcommConnector.adapter(context);
        if (adapter == null || !adapter.isEnabled()) return out;
        Set<BluetoothDevice> bonded;
        try {
            bonded = adapter.getBondedDevices();
        } catch (SecurityException e) {
            return out;
        }
        java.util.Set<String> connected = audioConnectedAddresses();
        for (BluetoothDevice d : bonded) {
            Boolean listed = RfcommConnector.listsService(d);
            BluetoothClass type = d.getBluetoothClass();
            boolean audio = type == null || type.getMajorDeviceClass() == BluetoothClass.Device.Major.AUDIO_VIDEO
                    || type.hasService(BluetoothClass.Service.AUDIO) || type.hasService(BluetoothClass.Service.RENDER);
            if (!audio && !Boolean.TRUE.equals(listed)) continue;
            String name = null;
            if (Build.VERSION.SDK_INT >= 30) name = d.getAlias();
            if (name == null) name = d.getName();
            OvertoothDevice.Support support = listed == null ? OvertoothDevice.Support.UNKNOWN
                    : listed ? OvertoothDevice.Support.LISTED : OvertoothDevice.Support.NOT_LISTED;
            out.add(new OvertoothDevice(name, d.getAddress(), support, connected.contains(d.getAddress().toUpperCase(java.util.Locale.ROOT))));
        }
        Collections.sort(out, (a, b) -> {
            if (a.audioConnected != b.audioConnected) return a.audioConnected ? -1 : 1;
            if (a.support != b.support) return a.support.compareTo(b.support);
            return a.name.compareToIgnoreCase(b.name);
        });
        return out;
    }

    /**
     * The paired device connected as this phone's Bluetooth audio output, or null if there is none. If several are
     * connected, the first of {@link #devices()}.
     */
    public OvertoothDevice activeDevice() {
        for (OvertoothDevice d : devices()) if (d.audioConnected) return d;
        return null;
    }

    /**
     * Addresses (upper case) of the devices connected for audio. The A2DP profile is asked; it answers a moment
     * after the first call, so the very first list may show none. Until it answers, the audio system's own list of
     * outputs is used, which on some Android versions does not reveal addresses.
     */
    @SuppressLint("MissingPermission")
    private java.util.Set<String> audioConnectedAddresses() {
        java.util.Set<String> out = new java.util.HashSet<>();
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
                for (BluetoothDevice d : proxy.getConnectedDevices()) out.add(d.getAddress().toUpperCase(java.util.Locale.ROOT));
                return out;
            } catch (RuntimeException ignored) {
                // fall through to the audio system
            }
        }
        AudioManager manager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (manager == null || Build.VERSION.SDK_INT < 28) return out;
        for (AudioDeviceInfo d : manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) {
                String address = d.getAddress();
                if (address != null && !address.isEmpty()) out.add(address.toUpperCase(java.util.Locale.ROOT));
            }
        }
        return out;
    }

    /** True if sound from this phone is going to a headset (Bluetooth, wired or USB) and not to its own speaker. */
    public boolean headsetOutputPresent() {
        AudioManager manager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (manager == null) return false;
        for (AudioDeviceInfo d : manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            int t = d.getType();
            if (t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == AudioDeviceInfo.TYPE_WIRED_HEADSET || t == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                    || t == AudioDeviceInfo.TYPE_USB_HEADSET || t == AudioDeviceInfo.TYPE_HEARING_AID
                    || (Build.VERSION.SDK_INT >= 31 && t == AudioDeviceInfo.TYPE_BLE_HEADSET)) return true;
        }
        return false;
    }

    /**
     * Prepares a microphone on the given device. Nothing is connected until {@link OvertoothMic#start()}.
     *
     * @param device  a device from {@link #devices()}, or null to use the phone microphone straight away
     *                (useful when no headset is connected: the app keeps one code path)
     * @param options behaviour; null for the defaults
     * @throws IllegalArgumentException if an option is out of range (the message names it)
     */
    public OvertoothMic openMicrophone(OvertoothDevice device, MicOptions options) {
        return new OvertoothMic(context, device, options == null ? new MicOptions() : options);
    }

    /**
     * An executor that runs on the main thread, for {@link OvertoothMic#addListener(java.util.concurrent.Executor, MicListener)}.
     * The same as {@code Context.getMainExecutor()}, which only exists from Android 9; this works from Android 8.
     */
    public java.util.concurrent.Executor mainExecutor() {
        return mainExecutor;
    }

    private final java.util.concurrent.Executor mainExecutor = new java.util.concurrent.Executor() {
        private final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());

        @Override
        public void execute(Runnable command) {
            handler.post(command);
        }
    };

    /** Same as {@code openMicrophone(device, null)}: the defaults. */
    public OvertoothMic openMicrophone(OvertoothDevice device) {
        return new OvertoothMic(context, device, new MicOptions());
    }
}
