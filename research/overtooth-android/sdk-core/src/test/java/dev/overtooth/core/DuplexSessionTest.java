package dev.overtooth.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.Test;

/**
 * The session against an earbud stand-in over an in-memory link, in real time (each test takes a second or two).
 * Covers negotiation, PCM delivery, shutdown, reconnection and every way of failing. Simulation: no radio.
 */
public class DuplexSessionTest {

    /** Records what the session reports. */
    static final class Recorder implements DuplexSession.Listener, PcmSink {
        final List<DuplexSession.State> states = new ArrayList<>();
        final List<OvertoothError> errors = new ArrayList<>();
        final AtomicLong samples = new AtomicLong();
        final AtomicInteger blocks = new AtomicInteger(), original = new AtomicInteger(), aged = new AtomicInteger();
        volatile double lastAge = Double.NaN;
        volatile int lastRate, minBlock = Integer.MAX_VALUE, maxBlock;
        volatile short lastValue;

        @Override
        public synchronized void onState(DuplexSession.State state, OvertoothError error, String detail) {
            states.add(state);
            if (error != null) errors.add(error);
            notifyAll();
        }

        @Override
        public void onPcm(short[] pcm, int count, MicFrame frame) {
            samples.addAndGet(count);
            blocks.incrementAndGet();
            if (frame.kind == PlayoutEngine.Kind.ORIGINAL) original.incrementAndGet();
            if (!Double.isNaN(frame.ageMs)) {
                aged.incrementAndGet();
                lastAge = frame.ageMs;
            }
            lastRate = frame.sampleRate;
            minBlock = Math.min(minBlock, count);
            maxBlock = Math.max(maxBlock, count);
            lastValue = pcm[count - 1];
        }

        synchronized boolean await(DuplexSession.State wanted, long millis) throws InterruptedException {
            long end = System.currentTimeMillis() + millis;
            while (!states.contains(wanted)) {
                long left = end - System.currentTimeMillis();
                if (left <= 0) return false;
                wait(left);
            }
            return true;
        }

        synchronized int count(DuplexSession.State state) {
            int n = 0;
            for (DuplexSession.State s : states) if (s == state) n++;
            return n;
        }

        synchronized boolean awaitCount(DuplexSession.State wanted, int times, long millis) throws InterruptedException {
            long end = System.currentTimeMillis() + millis;
            while (count(wanted) < times) {
                long left = end - System.currentTimeMillis();
                if (left <= 0) return false;
                wait(left);
            }
            return true;
        }
    }

    /** Hands out links; each connect() gets a fresh link with a fresh earbud. */
    static final class Earbuds implements Transport.Connector {
        final List<TestSupport.FakeEarbud> made = new ArrayList<>();
        final List<Map<String, Object>> offer;
        volatile OvertoothException refuse;
        volatile int failNext;
        volatile int version = OtdPacket.VERSION;
        volatile boolean answerHello = true;
        final AtomicInteger attempts = new AtomicInteger();

        Earbuds(List<Map<String, Object>> offer) {
            this.offer = offer;
        }

        @Override
        public Transport connect() throws IOException, OvertoothException {
            attempts.incrementAndGet();
            if (refuse != null) throw refuse;
            if (failNext > 0) {
                failNext--;
                throw new IOException("out of range");
            }
            TestSupport.Link link = new TestSupport.Link();
            TestSupport.FakeEarbud earbud = new TestSupport.FakeEarbud(link, offer);
            earbud.version = version;
            earbud.answerHello = answerHello;
            synchronized (made) {
                made.add(earbud);
            }
            earbud.start();
            return link.hostSide();
        }

        TestSupport.FakeEarbud last() {
            synchronized (made) {
                return made.get(made.size() - 1);
            }
        }
    }

    static DuplexSession.Options quick() {
        DuplexSession.Options o = new DuplexSession.Options();
        o.firstBackoffMs = 50;
        o.maxBackoffMs = 100;
        o.pingIntervalMs = 200;
        o.helloTimeoutMs = 400;
        o.silenceTimeoutMs = 400;
        o.connectTimeoutMs = 900;
        o.reconnectTimeoutMs = 1200;
        return o;
    }

    static DuplexSession session(Earbuds earbuds, DuplexSession.Options options, Recorder recorder) {
        DuplexSession s = new DuplexSession(earbuds, (config, rate) -> new TestSupport.FakeDecoder(), options, Clock.SYSTEM);
        s.addListener(recorder);
        s.addSink(recorder);
        return s;
    }

    @Test
    public void negotiatesStreamsAndStops() throws Exception {
        Earbuds earbuds = new Earbuds(TestSupport.defaultOffer());
        Recorder rec = new Recorder();
        DuplexSession s = session(earbuds, quick(), rec);
        assertEquals(DuplexSession.State.IDLE, s.state());
        s.start();
        assertTrue("streaming", rec.await(DuplexSession.State.STREAMING, 3000));
        Thread.sleep(1500);
        LinkQuality q = s.quality();
        s.stop();
        s.join(2000);

        TestSupport.FakeEarbud earbud = earbuds.last();
        assertEquals("BALANCED picks 10 ms", 10, Json.intOf(earbud.started, "frame_ms", 0));
        assertFalse("START echoes the entry unchanged: no extra keys", earbud.started.containsKey("app"));
        assertEquals(4, earbud.started.size());
        assertTrue("PING was sent", earbud.saw(OtdPacket.PING));
        Thread.sleep(100);
        assertTrue("STOP was sent", earbud.saw(OtdPacket.STOP));
        assertEquals(DuplexSession.State.STOPPED, s.state());
        assertEquals(DuplexSession.State.STOPPED, rec.states.get(rec.states.size() - 1));
        assertTrue(rec.states.indexOf(DuplexSession.State.NEGOTIATING) < rec.states.indexOf(DuplexSession.State.STREAMING));
        assertTrue(rec.errors.isEmpty());

        // about 1.5 s of 16 kHz sound, in blocks of one frame give or take a sample
        assertTrue("samples " + rec.samples.get(), rec.samples.get() > 16000 && rec.samples.get() < 30000);
        assertTrue("block sizes " + rec.minBlock + ".." + rec.maxBlock, rec.minBlock >= 158 && rec.maxBlock <= 162);
        assertEquals(16000, rec.lastRate);
        assertTrue("mostly original: " + rec.original.get() + " of " + rec.blocks.get(), rec.original.get() > rec.blocks.get() * 0.9);
        assertTrue("decoded values arrive", rec.lastValue != 0);

        // quality: the stand-in's clock is this machine's, so the age is the hold plus the look-ahead, well under 150 ms
        assertEquals(DuplexSession.State.STREAMING, q.state);
        assertNotNull(q.codec);
        assertTrue("age " + q.micDelayMs, q.micDelayMs > 5 && q.micDelayMs < 150);
        assertTrue("round trip " + q.roundTripMs, q.roundTripMs >= 0 && q.roundTripMs < 100);
        assertTrue("bitrate " + q.bitrateKbps, q.bitrateKbps > 3 && q.bitrateKbps < 40);
        assertTrue(q.totals.original > 100);
        assertTrue("score " + q.score, q.score > 50);
        assertEquals(0, q.reconnects);
    }

    @Test
    public void preferenceChoosesTheConfiguration() throws Exception {
        for (Object[] c : new Object[][]{{CodecConfig.Preference.LOW_LATENCY, 5}, {CodecConfig.Preference.ROBUST, 20}}) {
            Earbuds earbuds = new Earbuds(TestSupport.defaultOffer());
            Recorder rec = new Recorder();
            DuplexSession.Options o = quick();
            o.preference = (CodecConfig.Preference) c[0];
            o.outputRate = 48000;
            DuplexSession s = session(earbuds, o, rec);
            s.start();
            assertTrue(rec.await(DuplexSession.State.STREAMING, 3000));
            Thread.sleep(400);
            s.stop();
            s.join(2000);
            int frameMs = (Integer) c[1];
            assertEquals(frameMs, Json.intOf(earbuds.last().started, "frame_ms", 0));
            assertEquals(48000, rec.lastRate);
            int perFrame = 48 * frameMs;
            assertTrue("blocks of one frame at 48 kHz: " + rec.minBlock + ".." + rec.maxBlock, rec.minBlock >= perFrame - 4 && rec.maxBlock <= perFrame + 4);
        }
    }

    @Test
    public void reconnectsWhenTheLinkDrops() throws Exception {
        Earbuds earbuds = new Earbuds(TestSupport.defaultOffer());
        Recorder rec = new Recorder();
        DuplexSession s = session(earbuds, quick(), rec);
        s.start();
        assertTrue(rec.await(DuplexSession.State.STREAMING, 3000));
        Thread.sleep(300);
        long before = rec.samples.get();
        earbuds.failNext = 2;                                 // two failed attempts, then it is back
        earbuds.last().link.cut();
        assertTrue("reported the loss", rec.await(DuplexSession.State.RECONNECTING, 2000));
        assertTrue("streaming again", rec.awaitCount(DuplexSession.State.STREAMING, 2, 4000));
        Thread.sleep(400);
        assertTrue("sound after the reconnection", rec.samples.get() > before + 3000);
        assertEquals(1, s.quality().reconnects);
        assertTrue(rec.errors.contains(OvertoothError.LINK_LOST));
        assertEquals(2, earbuds.made.size());
        s.stop();
        s.join(2000);
        assertEquals(DuplexSession.State.STOPPED, s.state());
    }

    @Test
    public void aLinkThatGoesQuietIsTreatedAsLost() throws Exception {
        Earbuds earbuds = new Earbuds(TestSupport.defaultOffer());
        Recorder rec = new Recorder();
        DuplexSession s = session(earbuds, quick(), rec);
        s.start();
        assertTrue(rec.await(DuplexSession.State.STREAMING, 3000));
        // the earbud stops sending without closing anything (it left radio range): STOP silences the stand-in
        earbuds.last().link.toEarbud.out.write(OtdPacket.control(OtdPacket.STOP).frame());
        earbuds.answerHello = true;
        assertTrue("noticed within the silence timeout", rec.await(DuplexSession.State.RECONNECTING, 2500));
        assertTrue(rec.awaitCount(DuplexSession.State.STREAMING, 2, 4000));
        s.stop();
        s.join(2000);
    }

    @Test
    public void givesUpWhenTheLinkDoesNotComeBack() throws Exception {
        Earbuds earbuds = new Earbuds(TestSupport.defaultOffer());
        Recorder rec = new Recorder();
        DuplexSession s = session(earbuds, quick(), rec);
        s.start();
        assertTrue(rec.await(DuplexSession.State.STREAMING, 3000));
        earbuds.failNext = 1000;
        earbuds.last().link.cut();
        assertTrue("failed", rec.await(DuplexSession.State.FAILED, 4000));
        assertEquals(OvertoothError.LINK_LOST, rec.errors.get(rec.errors.size() - 1));
        assertEquals(DuplexSession.State.FAILED, s.state());
        assertTrue("several attempts were made: " + earbuds.attempts.get(), earbuds.attempts.get() >= 4);
        s.stop();                                             // harmless after a failure
        assertEquals(DuplexSession.State.FAILED, s.state());
    }

    @Test
    public void withoutAutoReconnectALostLinkIsFinal() throws Exception {
        Earbuds earbuds = new Earbuds(TestSupport.defaultOffer());
        Recorder rec = new Recorder();
        DuplexSession.Options o = quick();
        o.autoReconnect = false;
        DuplexSession s = session(earbuds, o, rec);
        s.start();
        assertTrue(rec.await(DuplexSession.State.STREAMING, 3000));
        earbuds.last().link.cut();
        assertTrue(rec.await(DuplexSession.State.FAILED, 2000));
        assertEquals(OvertoothError.LINK_LOST, rec.errors.get(rec.errors.size() - 1));
        assertEquals(1, earbuds.made.size());
    }

    @Test
    public void anOrdinaryHeadsetFailsAtOnceWithServiceNotFound() throws Exception {
        Earbuds earbuds = new Earbuds(TestSupport.defaultOffer());
        earbuds.refuse = new OvertoothException(OvertoothError.SERVICE_NOT_FOUND, "no Overtooth service");
        Recorder rec = new Recorder();
        DuplexSession s = session(earbuds, quick(), rec);
        s.start();
        assertTrue(rec.await(DuplexSession.State.FAILED, 1000));
        assertEquals(OvertoothError.SERVICE_NOT_FOUND, rec.errors.get(0));
        assertEquals("no retries for a headset that will never answer", 1, earbuds.attempts.get());
    }

    @Test
    public void recoverableConnectErrorsAreRetriedUntilTheTimeout() throws Exception {
        Earbuds earbuds = new Earbuds(TestSupport.defaultOffer());
        earbuds.refuse = new OvertoothException(OvertoothError.BLUETOOTH_UNAVAILABLE, "Bluetooth is off");
        Recorder rec = new Recorder();
        DuplexSession s = session(earbuds, quick(), rec);
        s.start();
        Thread.sleep(300);
        assertEquals(DuplexSession.State.CONNECTING, s.state());
        earbuds.refuse = null;                                // the user switched Bluetooth on
        assertTrue(rec.await(DuplexSession.State.STREAMING, 3000));
        s.stop();
        s.join(2000);

        Earbuds never = new Earbuds(TestSupport.defaultOffer());
        never.failNext = 1000;
        Recorder rec2 = new Recorder();
        DuplexSession s2 = session(never, quick(), rec2);
        s2.start();
        assertTrue(rec2.await(DuplexSession.State.FAILED, 4000));
        assertEquals(OvertoothError.CONNECT_FAILED, rec2.errors.get(rec2.errors.size() - 1));
        assertFalse(rec2.states.contains(DuplexSession.State.STREAMING));
    }

    @Test
    public void protocolProblemsAreReportedByName() throws Exception {
        Earbuds wrongVersion = new Earbuds(TestSupport.defaultOffer());
        wrongVersion.version = 9;
        Recorder rec = new Recorder();
        DuplexSession s = session(wrongVersion, quick(), rec);
        s.start();
        assertTrue(rec.await(DuplexSession.State.FAILED, 2000));
        assertEquals(OvertoothError.PROTOCOL_ERROR, rec.errors.get(0));

        List<Map<String, Object>> strange = new ArrayList<>();
        Map<String, Object> other = TestSupport.config(10, 24000, null, 0);
        other.put("codec", "lc3");
        strange.add(other);
        strange.add(TestSupport.config(10, 32000, null, 1));  // FEC only: not chosen
        Recorder rec2 = new Recorder();
        DuplexSession s2 = session(new Earbuds(strange), quick(), rec2);
        s2.start();
        assertTrue(rec2.await(DuplexSession.State.FAILED, 2000));
        assertEquals(OvertoothError.NO_COMMON_CODEC, rec2.errors.get(0));

        Recorder rec3 = new Recorder();
        DuplexSession s3 = new DuplexSession(new Earbuds(TestSupport.defaultOffer()), (config, rate) -> null, quick(), Clock.SYSTEM);
        s3.addListener(rec3);
        s3.start();
        assertTrue(rec3.await(DuplexSession.State.FAILED, 2000));
        assertEquals(OvertoothError.DECODER_FAILED, rec3.errors.get(0));
    }

    @Test
    public void aDeviceThatNeverAnswersHelloTimesOut() throws Exception {
        Earbuds mute = new Earbuds(TestSupport.defaultOffer());
        mute.answerHello = false;
        Recorder rec = new Recorder();
        DuplexSession s = session(mute, quick(), rec);
        s.start();
        assertTrue(rec.await(DuplexSession.State.FAILED, 5000));
        assertEquals(OvertoothError.CONNECT_FAILED, rec.errors.get(rec.errors.size() - 1));
        assertTrue("it tried more than once: " + mute.attempts.get(), mute.attempts.get() >= 2);
    }

    @Test
    public void stopIsSafeAtAnyMoment() throws Exception {
        // before start
        DuplexSession idle = session(new Earbuds(TestSupport.defaultOffer()), quick(), new Recorder());
        idle.stop();
        assertEquals(DuplexSession.State.STOPPED, idle.state());
        try {
            idle.start();
            org.junit.Assert.fail("a stopped session is not restarted");
        } catch (IllegalStateException expected) {
            assertNotNull(expected);
        }
        // while connecting
        Earbuds slow = new Earbuds(TestSupport.defaultOffer());
        slow.failNext = 1000;
        Recorder rec = new Recorder();
        DuplexSession s = session(slow, quick(), rec);
        s.start();
        Thread.sleep(120);
        s.stop();
        s.stop();
        s.join(2000);
        assertEquals(DuplexSession.State.STOPPED, s.state());
        assertFalse(rec.states.contains(DuplexSession.State.FAILED));
        // a sink that throws does not stop the audio
        Earbuds earbuds = new Earbuds(TestSupport.defaultOffer());
        Recorder rec2 = new Recorder();
        DuplexSession s2 = session(earbuds, quick(), rec2);
        s2.addSink((pcm, count, frame) -> {
            throw new IllegalStateException("app bug");
        });
        s2.start();
        assertTrue(rec2.await(DuplexSession.State.STREAMING, 3000));
        Thread.sleep(300);
        assertTrue(rec2.samples.get() > 2000);
        s2.stop();
        s2.join(2000);
    }
}
