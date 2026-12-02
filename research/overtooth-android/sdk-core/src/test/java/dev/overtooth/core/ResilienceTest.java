package dev.overtooth.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;

/**
 * What goes wrong in practice, and what is left behind afterwards: links that flap, hang or talk nonsense; stopping at
 * awkward moments; many sessions in a row. Every test ends by checking that no SDK thread, decoder or transport
 * outlives the session. Simulation: an in-memory link and a stand-in earbud.
 */
public class ResilienceTest {

    /** Counts what was opened and what was closed. */
    static final class Ledger implements Transport.Connector, FrameDecoder.Factory {
        final DuplexSessionTest.Earbuds earbuds;
        final AtomicInteger transportsOpened = new AtomicInteger(), transportsClosed = new AtomicInteger();
        final List<TestSupport.FakeDecoder> decoders = new ArrayList<>();
        volatile CountDownLatch hang;                         // connect() waits on this when set
        final AtomicInteger cancels = new AtomicInteger();
        volatile Thread hanging;
        volatile boolean reachable;

        @Override
        public boolean peerReachable() {
            return reachable;
        }

        Ledger(DuplexSessionTest.Earbuds earbuds) {
            this.earbuds = earbuds;
        }

        @Override
        public Transport connect() throws IOException, OvertoothException {
            CountDownLatch gate = hang;
            if (gate != null) {
                hanging = Thread.currentThread();
                try {
                    if (!gate.await(30, TimeUnit.SECONDS)) throw new IOException("timed out");
                } catch (InterruptedException e) {
                    throw new IOException("cancelled");
                }
                throw new IOException("cancelled");
            }
            final Transport inner = earbuds.connect();
            transportsOpened.incrementAndGet();
            return new Transport() {
                private boolean closed;

                @Override
                public java.io.InputStream input() throws IOException {
                    return inner.input();
                }

                @Override
                public java.io.OutputStream output() throws IOException {
                    return inner.output();
                }

                @Override
                public synchronized void close() throws IOException {
                    if (!closed) transportsClosed.incrementAndGet();
                    closed = true;
                    inner.close();
                }
            };
        }

        @Override
        public void cancel() {
            cancels.incrementAndGet();
            CountDownLatch gate = hang;
            if (gate != null) gate.countDown();
        }

        @Override
        public synchronized FrameDecoder open(CodecConfig config, int outputRate) {
            TestSupport.FakeDecoder d = new TestSupport.FakeDecoder();
            decoders.add(d);
            return d;
        }

        synchronized int decodersOpen() {
            int open = 0;
            for (TestSupport.FakeDecoder d : decoders) if (d.closed.get() == 0) open++;
            return open;
        }

        synchronized int decodersClosedTwice() {
            int twice = 0;
            for (TestSupport.FakeDecoder d : decoders) if (d.closed.get() > 1) twice++;
            return twice;
        }
    }

    /** Live threads the SDK started (they are all named overtooth-…). Waits a moment for stragglers to end. */
    static int sdkThreads() throws InterruptedException {
        int count = 0;
        for (int attempt = 0; attempt < 40; attempt++) {
            count = 0;
            for (Thread t : Thread.getAllStackTraces().keySet()) {
                if (t.isAlive() && t.getName().startsWith("overtooth-")) count++;
            }
            if (count == 0) return 0;
            Thread.sleep(50);
        }
        return count;
    }

    static DuplexSession session(Ledger ledger, DuplexSession.Options options, DuplexSessionTest.Recorder rec) {
        DuplexSession s = new DuplexSession(ledger, ledger, options, Clock.SYSTEM);
        s.addListener(rec);
        s.addSink(rec);
        return s;
    }

    static void assertNothingLeft(Ledger ledger) throws InterruptedException {
        assertEquals("SDK threads still alive", 0, sdkThreads());
        assertEquals("decoders left open", 0, ledger.decodersOpen());
        assertEquals("decoders closed twice", 0, ledger.decodersClosedTwice());
        assertEquals("transports opened and closed", ledger.transportsOpened.get(), ledger.transportsClosed.get());
    }

    @Test
    public void aLinkThatKeepsDroppingIsReopenedEveryTime() throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        Ledger ledger = new Ledger(earbuds);
        DuplexSessionTest.Recorder rec = new DuplexSessionTest.Recorder();
        DuplexSession s = session(ledger, DuplexSessionTest.quick(), rec);
        s.start();
        for (int round = 1; round <= 8; round++) {
            assertTrue("streaming, round " + round, rec.awaitCount(DuplexSession.State.STREAMING, round, 4000));
            Thread.sleep(150);
            earbuds.last().link.cut();
        }
        assertTrue(rec.awaitCount(DuplexSession.State.STREAMING, 9, 4000));
        assertEquals(8, s.quality().reconnects);
        assertFalse(rec.states.contains(DuplexSession.State.FAILED));
        s.stop();
        s.join(2000);
        assertEquals(9, ledger.transportsOpened.get());
        assertNothingLeft(ledger);
    }

    @Test
    public void nonsenseOnTheLinkIsTreatedAsALostLink() throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        Ledger ledger = new Ledger(earbuds);
        DuplexSessionTest.Recorder rec = new DuplexSessionTest.Recorder();
        DuplexSession s = session(ledger, DuplexSessionTest.quick(), rec);
        s.start();
        assertTrue(rec.await(DuplexSession.State.STREAMING, 3000));
        // bytes that are not an Overtooth packet: an impossible length
        earbuds.last().link.toHost.out.write(new byte[]{(byte) 0xFF, (byte) 0xFF, 1, 2, 3, 4});
        assertTrue("noticed", rec.await(DuplexSession.State.RECONNECTING, 2000));
        assertTrue("recovered on a fresh link", rec.awaitCount(DuplexSession.State.STREAMING, 2, 4000));
        s.stop();
        s.join(2000);
        assertNothingLeft(ledger);
    }

    @Test
    public void aTruncatedPacketFollowedByTheEndOfTheLinkDoesNotHang() throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        Ledger ledger = new Ledger(earbuds);
        DuplexSessionTest.Recorder rec = new DuplexSessionTest.Recorder();
        DuplexSession s = session(ledger, DuplexSessionTest.quick(), rec);
        s.start();
        assertTrue(rec.await(DuplexSession.State.STREAMING, 3000));
        TestSupport.Link link = earbuds.last().link;
        link.toHost.out.write(new byte[]{40, 0, 0x10, 0, 5});   // announces 40 bytes, delivers 3
        link.cut();
        assertTrue(rec.await(DuplexSession.State.RECONNECTING, 2000));
        assertTrue(rec.awaitCount(DuplexSession.State.STREAMING, 2, 4000));
        s.stop();
        s.join(2000);
        assertNothingLeft(ledger);
    }

    @Test
    public void stopReturnsPromptlyWhileAConnectionAttemptHangs() throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        Ledger ledger = new Ledger(earbuds);
        ledger.hang = new CountDownLatch(1);                   // like a Bluetooth connect() waiting for a page timeout
        DuplexSessionTest.Recorder rec = new DuplexSessionTest.Recorder();
        DuplexSession s = session(ledger, DuplexSessionTest.quick(), rec);
        s.start();
        Thread.sleep(200);
        long began = System.nanoTime();
        s.stop();
        s.join(2000);
        long tookMs = (System.nanoTime() - began) / 1_000_000L;
        assertTrue("stop took " + tookMs + " ms", tookMs < 1000);
        assertTrue("the connector was told to give up", ledger.cancels.get() >= 1);
        assertEquals(DuplexSession.State.STOPPED, s.state());
        assertFalse(rec.states.contains(DuplexSession.State.FAILED));
        assertNothingLeft(ledger);
    }

    /** Measured on a phone: a connect to an absent device blocked 20 s, so the 8 s timeout fired at about 30 s. */
    @Test
    public void aConnectionAttemptThatHangsIsCancelledAtTheTimeout() throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        Ledger ledger = new Ledger(earbuds);
        ledger.hang = new CountDownLatch(1);                   // never released except by cancel()
        DuplexSessionTest.Recorder rec = new DuplexSessionTest.Recorder();
        DuplexSession.Options o = DuplexSessionTest.quick();
        o.connectTimeoutMs = 700;
        o.minAttemptMs = 1_500;                               // every attempt still gets this minimum
        DuplexSession s = session(ledger, o, rec);
        long began = System.nanoTime();
        s.start();
        assertTrue("failed", rec.await(DuplexSession.State.FAILED, 6000));
        long tookMs = (System.nanoTime() - began) / 1_000_000L;
        assertTrue("gave up after " + tookMs + " ms", tookMs >= 1_400 && tookMs < 1_500 + 800);
        assertTrue(ledger.cancels.get() >= 1);
        assertEquals(OvertoothError.CONNECT_FAILED, rec.errors.get(rec.errors.size() - 1));
        s.join(2000);
        assertNothingLeft(ledger);
    }

    /** Seen with the Raspberry Pi: the device is present (audio link up) and holds the connect until a person approves it. */
    @Test
    public void aPresentDeviceIsGivenTimeToApproveTheConnection() throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        Ledger ledger = new Ledger(earbuds);
        ledger.hang = new CountDownLatch(1);
        ledger.reachable = true;
        DuplexSessionTest.Recorder rec = new DuplexSessionTest.Recorder();
        DuplexSession.Options o = DuplexSessionTest.quick();
        o.connectTimeoutMs = 700;
        o.minAttemptMs = 700;
        o.approvalTimeoutMs = 2_500;
        DuplexSession s = session(ledger, o, rec);
        long began = System.nanoTime();
        s.start();
        Thread.sleep(1_500);
        assertEquals("still waiting past the normal timeout", 0, ledger.cancels.get());
        assertTrue(rec.await(DuplexSession.State.FAILED, 6000));
        long tookMs = (System.nanoTime() - began) / 1_000_000L;
        assertTrue("gave up after " + tookMs + " ms", tookMs >= 2_400 && tookMs < 2_500 + 900);
        s.join(2000);
        assertNothingLeft(ledger);
    }

    /** The approval arrives while the session waits: it streams. */
    @Test
    public void anApprovalThatArrivesLateStillConnects() throws Exception {
        final DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        final java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        Transport.Connector slow = new Transport.Connector() {
            @Override
            public Transport connect() throws IOException, OvertoothException {
                try {
                    Thread.sleep(1_800);                          // a person typing "yes" on the device
                } catch (InterruptedException e) {
                    throw new IOException("interrupted");
                }
                if (cancelled.get()) throw new IOException("cancelled");
                return earbuds.connect();
            }

            @Override
            public boolean peerReachable() {
                return true;
            }

            @Override
            public void cancel() {
                cancelled.set(true);
            }
        };
        DuplexSessionTest.Recorder rec = new DuplexSessionTest.Recorder();
        DuplexSession.Options o = DuplexSessionTest.quick();
        o.connectTimeoutMs = 700;
        o.minAttemptMs = 700;
        o.approvalTimeoutMs = 5_000;
        DuplexSession s = new DuplexSession(slow, (config, rate) -> new TestSupport.FakeDecoder(), o, Clock.SYSTEM);
        s.addListener(rec);
        s.addSink(rec);
        s.start();
        assertTrue(rec.await(DuplexSession.State.STREAMING, 6000));
        assertTrue(!cancelled.get());
        s.stop();
        s.join(2000);
    }

    @Test
    public void stopWhileWaitingForHelloClosesTheLink() throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        earbuds.answerHello = false;
        Ledger ledger = new Ledger(earbuds);
        DuplexSessionTest.Recorder rec = new DuplexSessionTest.Recorder();
        DuplexSession.Options o = DuplexSessionTest.quick();
        o.helloTimeoutMs = 10_000;                            // so that only stop() can end the wait
        DuplexSession s = session(ledger, o, rec);
        s.start();
        assertTrue(rec.await(DuplexSession.State.NEGOTIATING, 2000));
        long began = System.nanoTime();
        s.stop();
        s.join(2000);
        assertTrue("stop took " + (System.nanoTime() - began) / 1_000_000L + " ms", System.nanoTime() - began < 1_000_000_000L);
        assertEquals(DuplexSession.State.STOPPED, s.state());
        assertNothingLeft(ledger);
    }

    @Test
    public void manySessionsInARowLeaveNothingBehind() throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        Ledger ledger = new Ledger(earbuds);
        assertEquals("clean start", 0, sdkThreads());
        Random rng = new Random(3);
        for (int i = 0; i < 25; i++) {
            DuplexSessionTest.Recorder rec = new DuplexSessionTest.Recorder();
            DuplexSession s = session(ledger, DuplexSessionTest.quick(), rec);
            s.start();
            // stop at a different moment each time: before the link, during negotiation, while streaming
            int mode = i % 3;
            if (mode == 1) rec.await(DuplexSession.State.NEGOTIATING, 2000);
            if (mode == 2) {
                assertTrue(rec.await(DuplexSession.State.STREAMING, 3000));
                Thread.sleep(20 + rng.nextInt(60));
            }
            s.stop();
            s.join(2000);
            assertEquals("round " + i, DuplexSession.State.STOPPED, s.state());
        }
        assertNothingLeft(ledger);
        assertTrue("sessions really ran: " + ledger.decoders.size(), ledger.decoders.size() >= 8);
    }

    @Test
    public void aFailedSessionAlsoReleasesEverything() throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        Ledger ledger = new Ledger(earbuds);
        DuplexSessionTest.Recorder rec = new DuplexSessionTest.Recorder();
        DuplexSession s = session(ledger, DuplexSessionTest.quick(), rec);
        s.start();
        assertTrue(rec.await(DuplexSession.State.STREAMING, 3000));
        earbuds.failNext = 1000;
        earbuds.last().link.cut();
        assertTrue(rec.await(DuplexSession.State.FAILED, 5000));
        s.join(2000);
        assertNothingLeft(ledger);                            // without anyone calling stop()
    }

    @Test
    public void theMicrophoneControllerReleasesBothSourcesOverManyCycles() throws Exception {
        final DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        final Ledger ledger = new Ledger(earbuds);
        MicControllerTest.FakePhoneMic phone = new MicControllerTest.FakePhoneMic();
        for (int i = 0; i < 12; i++) {
            boolean unsupported = i % 2 == 1;
            earbuds.refuse = unsupported ? new OvertoothException(OvertoothError.SERVICE_NOT_FOUND, "no service") : null;
            MicControllerTest.Events events = new MicControllerTest.Events();
            MicController.Options o = new MicController.Options();
            o.retryUnsupportedMs = 0;
            MicController c = new MicController(() -> new DuplexSession(ledger, ledger, DuplexSessionTest.quick(), Clock.SYSTEM), phone, o);
            c.addListener(events);
            c.addSink(events);
            c.start();
            assertTrue("round " + i, events.await(unsupported ? "ACTIVE/PHONE/SERVICE_NOT_FOUND" : "ACTIVE/EARBUD", 3000));
            Thread.sleep(60);
            c.stop();
            assertEquals(MicController.State.STOPPED, c.state());
        }
        assertEquals("phone microphone started and stopped", phone.starts.get(), phone.stops.get());
        assertEquals(6, phone.starts.get());
        assertNothingLeft(ledger);
    }

    @Test
    public void duplicatedAndReorderedPacketsDoNotDisturbPlayout() {
        // a link that delivers some packets twice and swaps neighbours (not RFCOMM, but a datagram transport could)
        PlayoutEngine.Settings settings = new PlayoutEngine.Settings();
        settings.frameMs = 10;
        PlayoutEngine engine = new PlayoutEngine(settings, null);
        Random rng = new Random(9);
        int frames = 6000;
        long now = 0;
        int q = 0;
        engine.offer(0, new byte[]{1}, 5_000_000L);
        q = 1;
        long played = 0;
        while (q < frames) {
            long due = engine.dueNs();
            while (q < frames && (q * 10L + 5) * 1_000_000L <= due) {
                long at = (q * 10L + 5) * 1_000_000L;
                if (rng.nextInt(10) == 0 && q + 1 < frames) {             // swap with the next one
                    engine.offer((q + 1) & 0xFFFF, new byte[]{1}, at);
                    engine.offer(q & 0xFFFF, new byte[]{1}, at + 1_000_000L);
                    q += 2;
                } else {
                    engine.offer(q & 0xFFFF, new byte[]{1}, at);
                    if (rng.nextInt(8) == 0) engine.offer(q & 0xFFFF, new byte[]{1}, at + 500_000L);   // again
                    q++;
                }
            }
            engine.next(due);
            played++;
            now = due;
        }
        PlayoutStats st = engine.stats();
        assertEquals(played, st.slots());
        assertEquals("no slot was silent", 0, st.silence);
        assertTrue("almost everything original: " + st.original + " of " + played, st.original > played * 0.99);
        assertTrue(now > 0);
    }

    @Test
    public void listenersThatThrowDoNotBreakTheSession() throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        Ledger ledger = new Ledger(earbuds);
        DuplexSessionTest.Recorder rec = new DuplexSessionTest.Recorder();
        DuplexSession s = new DuplexSession(ledger, ledger, DuplexSessionTest.quick(), Clock.SYSTEM);
        s.addListener((state, error, detail) -> {
            throw new IllegalStateException("app bug in a listener");
        });
        s.addListener(rec);
        s.addSink(rec);
        s.start();
        assertTrue(rec.await(DuplexSession.State.STREAMING, 3000));
        Thread.sleep(200);
        assertTrue(rec.samples.get() > 1000);
        s.stop();
        s.join(2000);
        assertNothingLeft(ledger);
    }
}
