package dev.overtooth.core;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * One Overtooth Duplex packet, as in PROTOCOL.md (draft 1): an 8-byte little-endian header and a payload.
 * On RFCOMM each packet is preceded by a 2-byte little-endian length ({@link #frame()}, {@link #read(InputStream)}).
 */
public final class OtdPacket {
    public static final int HELLO = 0x01, START = 0x02, STOP = 0x03, PING = 0x04, PONG = 0x05, AUDIO = 0x10;
    public static final int FLAG_RESET = 0x01;
    public static final int HEADER_BYTES = 8;
    public static final int VERSION = 0;
    /** SDP service class UUID of the Overtooth Duplex RFCOMM service. */
    public static final String SERVICE_UUID = "0f7e0001-4f54-4455-504c-455800000000";
    /** Largest packet this implementation accepts. Audio frames are far smaller; this bounds a corrupted length. */
    public static final int MAX_PACKET_BYTES = 4096;

    public final int type, flags, sequence;
    public final long timestamp;
    public final byte[] payload;

    public OtdPacket(int type, int flags, int sequence, long timestamp, byte[] payload) {
        this.type = type & 0xFF;
        this.flags = flags & 0xFF;
        this.sequence = sequence & 0xFFFF;
        this.timestamp = timestamp & 0xFFFFFFFFL;
        this.payload = payload == null ? new byte[0] : payload;
    }

    /** A control packet whose payload is a JSON object. */
    public static OtdPacket control(int type, Map<String, Object> fields) {
        return new OtdPacket(type, 0, 0, 0, Json.write(fields).getBytes(StandardCharsets.UTF_8));
    }

    /** A control packet with no payload (STOP). */
    public static OtdPacket control(int type) {
        return new OtdPacket(type, 0, 0, 0, null);
    }

    /** Header and payload, without the RFCOMM length prefix. */
    public byte[] toBytes() {
        byte[] out = new byte[HEADER_BYTES + payload.length];
        out[0] = (byte) type;
        out[1] = (byte) flags;
        out[2] = (byte) sequence;
        out[3] = (byte) (sequence >> 8);
        out[4] = (byte) timestamp;
        out[5] = (byte) (timestamp >> 8);
        out[6] = (byte) (timestamp >> 16);
        out[7] = (byte) (timestamp >> 24);
        System.arraycopy(payload, 0, out, HEADER_BYTES, payload.length);
        return out;
    }

    /** The packet as it goes onto RFCOMM: 2-byte length, then header and payload. */
    public byte[] frame() {
        byte[] body = toBytes();
        byte[] out = new byte[body.length + 2];
        out[0] = (byte) body.length;
        out[1] = (byte) (body.length >> 8);
        System.arraycopy(body, 0, out, 2, body.length);
        return out;
    }

    /** Parses header and payload (no length prefix). */
    public static OtdPacket fromBytes(byte[] data, int offset, int length) {
        if (length < HEADER_BYTES) throw new IllegalArgumentException("short OTD packet: " + length + " bytes");
        int type = data[offset] & 0xFF, flags = data[offset + 1] & 0xFF;
        int sequence = (data[offset + 2] & 0xFF) | (data[offset + 3] & 0xFF) << 8;
        long timestamp = (data[offset + 4] & 0xFFL) | (data[offset + 5] & 0xFFL) << 8
                | (data[offset + 6] & 0xFFL) << 16 | (data[offset + 7] & 0xFFL) << 24;
        byte[] payload = new byte[length - HEADER_BYTES];
        System.arraycopy(data, offset + HEADER_BYTES, payload, 0, payload.length);
        return new OtdPacket(type, flags, sequence, timestamp, payload);
    }

    /**
     * Reads one length-prefixed packet from a byte stream, waiting as long as the stream does.
     *
     * @throws EOFException if the stream ends
     * @throws IOException  if the length is impossible (the stream is not Overtooth Duplex, or is out of step)
     */
    public static OtdPacket read(InputStream in) throws IOException {
        int low = in.read(), high = in.read();
        if ((low | high) < 0) throw new EOFException("stream closed");
        int length = low | high << 8;
        if (length < HEADER_BYTES || length > MAX_PACKET_BYTES) throw new IOException("impossible OTD packet length " + length);
        byte[] body = new byte[length];
        int got = 0;
        while (got < length) {
            int n = in.read(body, got, length - got);
            if (n < 0) throw new EOFException("stream closed inside a packet");
            got += n;
        }
        return fromBytes(body, 0, length);
    }

    /** The payload as a JSON object (control packets). An empty payload is an empty object. */
    public Map<String, Object> json() {
        return Json.object(new String(payload, StandardCharsets.UTF_8));
    }

    /**
     * Turns a stream of bytes that arrives in arbitrary pieces into packets. For transports that deliver chunks
     * instead of offering a blocking stream.
     */
    public static final class Framer {
        private final ByteArrayOutputStream pending = new ByteArrayOutputStream();

        /** Adds received bytes and returns the next complete packet, or null if more bytes are needed. Call again with length 0 to drain. */
        public OtdPacket push(byte[] data, int offset, int length) throws IOException {
            pending.write(data, offset, length);
            byte[] all = pending.toByteArray();
            if (all.length < 2) return null;
            int size = (all[0] & 0xFF) | (all[1] & 0xFF) << 8;
            if (size < HEADER_BYTES || size > MAX_PACKET_BYTES) throw new IOException("impossible OTD packet length " + size);
            if (all.length < 2 + size) return null;
            pending.reset();
            pending.write(all, 2 + size, all.length - 2 - size);
            return fromBytes(all, 2, size);
        }
    }
}
