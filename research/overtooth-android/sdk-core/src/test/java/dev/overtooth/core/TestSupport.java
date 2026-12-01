package dev.overtooth.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

/** Stand-ins used by the tests: an in-memory link, a decoder that needs no codec, and an earbud that speaks the protocol. */
final class TestSupport {
    private TestSupport() {
    }

    static String resource(String name) throws IOException {
        try (InputStream in = TestSupport.class.getResourceAsStream("/" + name)) {
            if (in == null) throw new IOException("missing test resource " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    static byte[] hex(String text) {
        byte[] out = new byte[text.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(text.substring(2 * i, 2 * i + 2), 16);
        return out;
    }

    static String hex(byte[] data) {
        StringBuilder out = new StringBuilder();
        for (byte b : data) out.append(String.format("%02x", b));
        return out.toString();
    }

    /** One direction of an in-memory byte stream. Closing it ends the reader. */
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
                            queue.add(END);                  // stay ended for later reads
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

    /** A link with two ends. */
    static final class Link {
        final Pipe toEarbud = new Pipe(), toHost = new Pipe();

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

    /** "Decodes" a frame into a constant: the first payload byte times 100. Concealment gives -1, recovery 7. */
    static final class FakeDecoder implements FrameDecoder {
        final AtomicInteger closed = new AtomicInteger();

        @Override
        public int decode(byte[] packet, short[] out, int frameSamples, Mode mode) {
            short value = mode == Mode.CONCEAL ? -1 : mode == Mode.RECOVER ? 7 : (short) ((packet[0] & 0xFF) * 100);
            for (int i = 0; i < frameSamples; i++) out[i] = value;
            return frameSamples;
        }

        @Override
        public boolean hasRedundancy(byte[] packet) {
            return packet.length > 1 && packet[1] == 'F';
        }

        @Override
        public void close() {
            closed.incrementAndGet();
        }
    }

    static List<Map<String, Object>> defaultOffer() {
        List<Map<String, Object>> offer = new ArrayList<>();
        offer.add(config(20, 24000, null, 0));
        offer.add(config(10, 24000, null, 0));
        offer.add(config(40, 24000, null, 0));
        offer.add(config(10, 32000, null, 1));
        offer.add(config(10, 24000, "lowdelay", 0));
        offer.add(config(5, 32000, "lowdelay", 0));
        return offer;
    }

    static Map<String, Object> config(int frameMs, int bitrate, String app, int fec) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("codec", "opus");
        c.put("rate", 16000);
        c.put("frame_ms", frameMs);
        c.put("bitrate", bitrate);
        if (fec != 0) c.put("fec", fec);
        if (app != null) c.put("app", app);
        return c;
    }

    /**
     * An earbud for tests: answers HELLO, and after START sends one frame per frame period in real time, answers
     * PING, stops on STOP. Runs on its own thread until the link closes.
     */
    static final class FakeEarbud implements Runnable {
        final Link link;
        final List<Map<String, Object>> offer;
        final List<Integer> received = new ArrayList<>();        // packet types seen, in order
        volatile Map<String, Object> started;
        volatile int version = OtdPacket.VERSION;
        volatile boolean answerHello = true;
        volatile int sent;
        private volatile boolean streaming;
        private long startNs;

        FakeEarbud(Link link, List<Map<String, Object>> offer) {
            this.link = link;
            this.offer = offer;
        }

        Thread start() {
            Thread t = new Thread(this, "fake-earbud");
            t.setDaemon(true);
            t.start();
            return t;
        }

        private synchronized void send(OtdPacket p) {
            try {
                link.toHost.out.write(p.frame());
            } catch (IOException ignored) {
                streaming = false;
            }
        }

        @Override
        public void run() {
            try {
                while (true) {
                    OtdPacket p = OtdPacket.read(link.toEarbud.in);
                    synchronized (received) {
                        received.add(p.type);
                    }
                    if (p.type == OtdPacket.HELLO && answerHello) {
                        Map<String, Object> hello = new LinkedHashMap<>();
                        hello.put("v", version);
                        hello.put("codecs", offer);
                        send(OtdPacket.control(OtdPacket.HELLO, hello));
                    } else if (p.type == OtdPacket.START) {
                        started = p.json();
                        final int frameMs = Json.intOf(started, "frame_ms", 10);
                        streaming = true;
                        startNs = System.nanoTime();
                        Thread mic = new Thread(() -> {
                            int seq = 0;
                            long due = startNs;
                            while (streaming) {
                                due += frameMs * 1_000_000L;
                                long wait = due - System.nanoTime();
                                try {
                                    if (wait > 0) Thread.sleep(wait / 1_000_000L, (int) (wait % 1_000_000L));
                                } catch (InterruptedException e) {
                                    return;
                                }
                                long ts = (long) seq * 16 * frameMs;
                                send(new OtdPacket(OtdPacket.AUDIO, seq == 0 ? OtdPacket.FLAG_RESET : 0, seq, ts, new byte[]{(byte) (seq % 100 + 1), 0, 0}));
                                seq++;
                                sent = seq;
                            }
                        }, "fake-earbud-mic");
                        mic.setDaemon(true);
                        mic.start();
                    } else if (p.type == OtdPacket.PING) {
                        Map<String, Object> pong = new LinkedHashMap<>();
                        pong.put("id", p.json().get("id"));
                        pong.put("pos", streaming ? (System.nanoTime() - startNs) / 1e9 * 16000 : null);
                        send(OtdPacket.control(OtdPacket.PONG, pong));
                    } else if (p.type == OtdPacket.STOP) {
                        streaming = false;
                    }
                }
            } catch (IOException ended) {
                streaming = false;
            }
        }

        boolean saw(int type) {
            synchronized (received) {
                return received.contains(type);
            }
        }
    }
}
