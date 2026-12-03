package dev.overtooth.sdk.check;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

import dev.overtooth.core.Json;
import dev.overtooth.core.OtdPacket;
import dev.overtooth.core.OvertoothException;
import dev.overtooth.core.Transport;
import dev.overtooth.sdk.OpusCodec;

/**
 * An earbud inside the test process, for the emulator's "earbud" suite: speaks the OTD protocol over an in-memory link
 * and sends real Opus frames (a 440 Hz tone, 16 kHz, 10 ms, 24 kbit/s) in real time. No radio, no device. The connector
 * makes a fresh link for every connection attempt and can refuse a number of attempts ({@link #failNext}); {@link #cut()}
 * ends the current link as a lost radio link would.
 */
final class FakeEarbud implements Transport.Connector {
    final AtomicInteger failNext = new AtomicInteger();
    final AtomicInteger connections = new AtomicInteger();
    private volatile Link current;

    @Override
    public Transport connect() throws IOException, OvertoothException {
        if (failNext.get() > 0) {
            failNext.decrementAndGet();
            throw new IOException("the fake earbud is away");
        }
        Link link = new Link();
        current = link;
        connections.incrementAndGet();
        Thread t = new Thread(() -> serve(link), "fake-earbud");
        t.setDaemon(true);
        t.start();
        return link.hostSide();
    }

    /** Ends the current link (both directions), as when the radio link is lost. */
    void cut() {
        Link l = current;
        if (l != null) l.cut();
    }

    private static List<Map<String, Object>> offer() {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("codec", "opus");
        c.put("rate", 16000);
        c.put("frame_ms", 10);
        c.put("bitrate", 24000);
        List<Map<String, Object>> offer = new ArrayList<>();
        offer.add(c);
        return offer;
    }

    private static void serve(Link link) {
        final boolean[] streaming = {false};
        final long[] startNs = {0};
        try {
            while (true) {
                OtdPacket p = OtdPacket.read(link.toEarbud.in);
                if (p.type == OtdPacket.HELLO) {
                    Map<String, Object> hello = new LinkedHashMap<>();
                    hello.put("v", OtdPacket.VERSION);
                    hello.put("codecs", offer());
                    link.send(OtdPacket.control(OtdPacket.HELLO, hello));
                } else if (p.type == OtdPacket.START) {
                    final int frameMs = Json.intOf(p.json(), "frame_ms", 10);
                    streaming[0] = true;
                    startNs[0] = System.nanoTime();
                    Thread mic = new Thread(() -> {
                        int samples = 16 * frameMs;
                        short[] pcm = new short[samples];
                        long phase = 0;
                        try (OpusCodec.Encoder enc = new OpusCodec.Encoder(16000, 24000, false)) {
                            int seq = 0;
                            long due = startNs[0];
                            while (streaming[0] && !link.closed()) {
                                for (int i = 0; i < samples; i++, phase++) {
                                    pcm[i] = (short) (3000 * Math.sin(2 * Math.PI * 440 * phase / 16000.0));
                                }
                                byte[] payload = enc.encode(pcm, samples);
                                due += frameMs * 1_000_000L;
                                long wait = due - System.nanoTime();
                                if (wait > 0) Thread.sleep(wait / 1_000_000L, (int) (wait % 1_000_000L));
                                link.send(new OtdPacket(OtdPacket.AUDIO, seq == 0 ? OtdPacket.FLAG_RESET : 0, seq, (long) seq * samples, payload));
                                seq++;
                            }
                        } catch (InterruptedException | RuntimeException ended) {
                            // the link or the test ended
                        }
                    }, "fake-earbud-mic");
                    mic.setDaemon(true);
                    mic.start();
                } else if (p.type == OtdPacket.PING) {
                    Map<String, Object> pong = new LinkedHashMap<>();
                    pong.put("id", p.json().get("id"));
                    pong.put("pos", streaming[0] ? (System.nanoTime() - startNs[0]) / 1e9 * 16000 : null);
                    link.send(OtdPacket.control(OtdPacket.PONG, pong));
                } else if (p.type == OtdPacket.STOP) {
                    streaming[0] = false;
                }
            }
        } catch (IOException ended) {
            streaming[0] = false;
        }
    }

    /** One direction of an in-memory link. */
    static final class Pipe {
        private static final byte[] END = new byte[0];
        private final LinkedBlockingQueue<byte[]> queue = new LinkedBlockingQueue<>();
        private volatile boolean closed;
        private byte[] current = END;
        private int at;

        final InputStream in = new InputStream() {
            @Override
            public int read() throws IOException {
                byte[] one = new byte[1];
                return read(one, 0, 1) < 0 ? -1 : one[0] & 0xFF;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                while (at >= current.length) {
                    if (closed && queue.isEmpty()) return -1;
                    try {
                        byte[] next = queue.take();
                        if (next == END) {
                            queue.add(END);
                            return -1;
                        }
                        current = next;
                        at = 0;
                    } catch (InterruptedException e) {
                        throw new IOException("interrupted");
                    }
                }
                int n = Math.min(len, current.length - at);
                System.arraycopy(current, at, b, off, n);
                at += n;
                return n;
            }
        };

        final OutputStream out = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                write(new byte[]{(byte) b}, 0, 1);
            }

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                if (closed) throw new IOException("closed");
                byte[] copy = new byte[len];
                System.arraycopy(b, off, copy, 0, len);
                queue.add(copy);
            }
        };

        void close() {
            closed = true;
            queue.add(END);
        }
    }

    static final class Link {
        final Pipe toEarbud = new Pipe(), toHost = new Pipe();

        synchronized void send(OtdPacket p) {
            try {
                toHost.out.write(p.frame());
            } catch (IOException ignored) {
                // the link is gone
            }
        }

        boolean closed() {
            return toHost.closed;
        }

        Transport hostSide() {
            return new Transport() {
                @Override
                public InputStream input() {
                    return toHost.in;
                }

                @Override
                public OutputStream output() {
                    return toEarbud.out;
                }

                @Override
                public void close() {
                    cut();
                }
            };
        }

        void cut() {
            toEarbud.close();
            toHost.close();
        }
    }
}
