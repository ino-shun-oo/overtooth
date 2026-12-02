package dev.overtooth.sdk.internal;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.ParcelUuid;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;

import dev.overtooth.core.OtdPacket;
import dev.overtooth.core.OvertoothError;
import dev.overtooth.core.OvertoothException;
import dev.overtooth.core.Transport;

/** Opens the Overtooth Duplex RFCOMM channel of a paired device, and says why when it cannot. */
public final class RfcommConnector implements Transport.Connector {
    public static final UUID SERVICE = UUID.fromString(OtdPacket.SERVICE_UUID);

    private final Context context;
    private final String address;
    private volatile BluetoothSocket connecting;
    private long refreshedAtMs;

    public RfcommConnector(Context context, String address) {
        this.context = context.getApplicationContext();
        this.address = address;
    }

    /** True if the app may talk to paired Bluetooth devices. */
    public static boolean permitted(Context context) {
        String permission = Build.VERSION.SDK_INT >= 31 ? Manifest.permission.BLUETOOTH_CONNECT : Manifest.permission.BLUETOOTH;
        return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    public static BluetoothAdapter adapter(Context context) {
        BluetoothManager manager = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
        return manager == null ? null : manager.getAdapter();
    }

    /** What the phone remembers about the services of a device: true, false, or null if it remembers nothing. */
    @SuppressLint("MissingPermission")
    public static Boolean listsService(BluetoothDevice device) {
        ParcelUuid[] uuids = device.getUuids();
        if (uuids == null || uuids.length == 0) return null;
        for (ParcelUuid u : uuids) if (SERVICE.equals(u.getUuid())) return Boolean.TRUE;
        return Boolean.FALSE;
    }

    @Override
    @SuppressLint("MissingPermission")
    public Transport connect() throws IOException, OvertoothException {
        if (!permitted(context)) {
            throw new OvertoothException(OvertoothError.PERMISSION_MISSING, "Bluetooth permission has not been granted");
        }
        BluetoothAdapter adapter = adapter(context);
        if (adapter == null || !adapter.isEnabled()) {
            throw new OvertoothException(OvertoothError.BLUETOOTH_UNAVAILABLE, "Bluetooth is off or absent");
        }
        final BluetoothDevice device;
        try {
            device = adapter.getRemoteDevice(address);
        } catch (IllegalArgumentException e) {
            throw new OvertoothException(OvertoothError.DEVICE_NOT_PAIRED, "not a Bluetooth address");
        }
        if (device.getBondState() != BluetoothDevice.BOND_BONDED) {
            throw new OvertoothException(OvertoothError.DEVICE_NOT_PAIRED, "the device is not paired with this phone");
        }
        // What the phone remembers of the services can be out of date, so the channel is tried in any case; the memory
        // is only used afterwards, to tell "an ordinary headset" from "an Overtooth earbud that is not answering".
        final BluetoothSocket socket = device.createRfcommSocketToServiceRecord(SERVICE);
        connecting = socket;
        try {
            socket.connect();
        } catch (IOException e) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // closing
            }
            if (Boolean.FALSE.equals(listsService(device))) {
                // The list may be old (services are remembered from pairing time). Ask the device once, treat this
                // attempt as an ordinary failure, and only believe "not there" if the fresh list says so too.
                long now = android.os.SystemClock.elapsedRealtime();
                if (refreshedAtMs == 0) {
                    refreshedAtMs = now;
                    device.fetchUuidsWithSdp();
                } else if (now - refreshedAtMs > 3_000) {
                    throw new OvertoothException(OvertoothError.SERVICE_NOT_FOUND, "the device does not offer the Overtooth Duplex service", e);
                }
            }
            throw e;
        } catch (SecurityException e) {
            throw new OvertoothException(OvertoothError.PERMISSION_MISSING, String.valueOf(e.getMessage()), e);
        } finally {
            connecting = null;
        }
        final InputStream in = socket.getInputStream();
        final OutputStream out = socket.getOutputStream();
        return new Transport() {
            @Override
            public InputStream input() {
                return in;
            }

            @Override
            public OutputStream output() {
                return out;
            }

            @Override
            public void close() throws IOException {
                socket.close();
            }
        };
    }

    @Override
    public boolean peerReachable() {
        return AudioLinks.get(context).isConnected(address);
    }

    @Override
    public void cancel() {
        BluetoothSocket socket = connecting;
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // giving up
            }
        }
    }
}
