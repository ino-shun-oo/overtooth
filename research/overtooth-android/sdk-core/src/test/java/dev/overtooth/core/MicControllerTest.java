package dev.overtooth.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.Test;

/** Earbud first, fallback when it cannot be used, back to the earbud when it returns. Simulation: no radio, no microphone. */
public class MicControllerTest {

    static final class Events implements MicController.Listener, PcmSink {
        final List<String> log = new ArrayList<>();
        final AtomicLong earbudSamples = new AtomicLong(), phoneSamples = new AtomicLong();

        @Override
        public synchronized void onState(MicController.State state, MicFrame.Source source, OvertoothError error) {
            log.add(state + "/" + source + (error == null ? "" : "/" + error));
            notifyAll();
        }

        @Override
        public void onPcm(short[] pcm, int count, MicFrame frame) {
            (frame.source == MicFrame.Source.EARBUD ? earbudSamples : phoneSamples).addAndGet(count);
        }

        synchronized boolean await(String entry, long millis) throws InterruptedException {
            long end = System.currentTimeMillis() + millis;
            while (!log.contains(entry)) {
                long left = end - System.currentTimeMillis();
                if (left <= 0) return false;
                wait(left);
            }
            return true;
        }

        synchronized String last() {
            return log.get(log.size() - 1);
        }
    }

    /** A phone microphone stand-in: 160 samples every 10 ms from its own thread. */
    static final class FakePhoneMic implements MicController.FallbackSource {
        final AtomicInteger starts = new AtomicInteger(), stops = new AtomicInteger();
        volatile OvertoothException refuse;
        private volatile Thread thread;

        @Override
        public void start(PcmSink sink) throws OvertoothException {
            if (refuse != null) throw refuse;
            starts.incrementAndGet();
            thread = new Thread(() -> {
                MicFrame frame = new MicFrame();
                frame.source = MicFrame.Source.PHONE;
                frame.sampleRate = 16000;
                short[] pcm = new short[160];
                try {
                    while (!Thread.currentThread().isInterrupted()) {
                        sink.onPcm(pcm, 160, frame);
                        Thread.sleep(10);
                    }
                } catch (InterruptedException ignored) {
                    // stopped
                }
            }, "fake-phone-mic");
            thread.setDaemon(true);
            thread.start();
        }

        @Override
        public void stop() {
            stops.incrementAndGet();
            Thread t = thread;
            if (t != null) t.interrupt();
        }

        @Override
        public MicFrame.Source kind() {
            return MicFrame.Source.PHONE;
        }
    }

    static MicController controller(DuplexSessionTest.Earbuds earbuds, FakePhoneMic phone, MicController.Options options, Events events) {
        MicController c = new MicController(
                () -> new DuplexSession(earbuds, (config, rate) -> new TestSupport.FakeDecoder(), DuplexSessionTest.quick(), Clock.SYSTEM),
                phone, options);
        c.addListener(events);
        c.addSink(events);
        return c;
    }

    @Test
    public void usesTheEarbudWhenItAnswers() throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        FakePhoneMic phone = new FakePhoneMic();
        Events events = new Events();
        MicController c = controller(earbuds, phone, new MicController.Options(), events);
        assertEquals(MicController.State.IDLE, c.state());
        c.start();
        assertTrue(events.await("ACTIVE/EARBUD", 3000));
        Thread.sleep(500);
        assertTrue(events.earbudSamples.get() > 3000);
        assertEquals(0, events.phoneSamples.get());
        assertEquals(0, phone.starts.get());
        assertEquals(MicFrame.Source.EARBUD, c.source());
        assertNull(c.lastError());
        assertEquals(DuplexSession.State.STREAMING, c.quality().state);
        c.stop();
        assertEquals(MicController.State.STOPPED, c.state());
        assertEquals("STOPPED/EARBUD", events.last());
        assertEquals("CONNECTING/EARBUD", events.log.get(0));
    }

    @Test
    public void anOrdinaryHeadsetFallsBackToThePhoneMicrophoneAtOnce() throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        earbuds.refuse = new OvertoothException(OvertoothError.SERVICE_NOT_FOUND, "no Overtooth service");
        FakePhoneMic phone = new FakePhoneMic();
        Events events = new Events();
        MicController.Options o = new MicController.Options();
        o.retryEarbudMs = 100;
        o.retryUnsupportedMs = 0;
        MicController c = controller(earbuds, phone, o, events);
        c.start();
        assertTrue(events.await("ACTIVE/PHONE/SERVICE_NOT_FOUND", 2000));
        Thread.sleep(500);
        assertTrue(events.phoneSamples.get() > 3000);
        assertEquals("with the slow retry off, a headset without the service is not asked again", 1, earbuds.attempts.get());
        assertEquals(OvertoothError.SERVICE_NOT_FOUND, c.lastError());
        assertEquals(LinkQuality.Level.UNKNOWN, c.quality().level);
        c.stop();
        assertEquals(1, phone.stops.get());
    }

    @Test
    public void aDeviceThatLookedUnsupportedIsAskedAgainAndUsedWhenItAnswers() throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        earbuds.refuse = new OvertoothException(OvertoothError.SERVICE_NOT_FOUND, "stale service list");
        FakePhoneMic phone = new FakePhoneMic();
        Events events = new Events();
        MicController.Options o = new MicController.Options();
        o.retryUnsupportedMs = 200;
        MicController c = controller(earbuds, phone, o, events);
        c.start();
        assertTrue(events.await("ACTIVE/PHONE/SERVICE_NOT_FOUND", 2000));
        Thread.sleep(500);
        assertTrue("asked again: " + earbuds.attempts.get(), earbuds.attempts.get() >= 2);
        earbuds.refuse = null;                                // the phone now knows the service
        assertTrue(events.await("ACTIVE/EARBUD", 3000));
        assertEquals(1, phone.stops.get());
        c.stop();
    }

    @Test
    public void stopFromInsideAListenerDoesNotWaitForItself() throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        Events events = new Events();
        final MicController c = controller(earbuds, new FakePhoneMic(), new MicController.Options(), events);
        final long[] took = {-1};
        c.addListener((state, source, error) -> {
            if (state == MicController.State.ACTIVE && took[0] < 0) {
                long t = System.nanoTime();
                c.stop();
                took[0] = (System.nanoTime() - t) / 1_000_000L;
            }
        });
        c.start();
        assertTrue(events.await("STOPPED/EARBUD", 4000));
        assertTrue("stop took " + took[0] + " ms", took[0] >= 0 && took[0] < 1500);
        assertEquals(MicController.State.STOPPED, c.state());
    }

    @Test
    public void withoutFallbackItFails() throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        earbuds.refuse = new OvertoothException(OvertoothError.SERVICE_NOT_FOUND, "no Overtooth service");
        Events events = new Events();
        MicController.Options o = new MicController.Options();
        o.fallback = MicController.Fallback.NONE;
        MicController c = controller(earbuds, new FakePhoneMic(), o, events);
        c.start();
        assertTrue(events.await("FAILED/EARBUD/SERVICE_NOT_FOUND", 2000));
        assertEquals(MicController.State.FAILED, c.state());
        c.stop();
        assertEquals(MicController.State.FAILED, c.state());
    }

    @Test
    public void fallsBackWhenTheLinkIsLostAndReturnsWhenTheEarbudDoes() throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        FakePhoneMic phone = new FakePhoneMic();
        Events events = new Events();
        MicController.Options o = new MicController.Options();
        o.retryEarbudMs = 300;
        MicController c = controller(earbuds, phone, o, events);
        c.start();
        assertTrue(events.await("ACTIVE/EARBUD", 3000));
        earbuds.failNext = 1000;                              // out of range for a while
        earbuds.last().link.cut();
        assertTrue("told about the gap", events.await("RECONNECTING/EARBUD/LINK_LOST", 2000));
        assertTrue("phone microphone takes over", events.await("ACTIVE/PHONE/LINK_LOST", 4000));
        Thread.sleep(300);
        assertTrue(events.phoneSamples.get() > 1000);
        long earbudBefore = events.earbudSamples.get();
        earbuds.failNext = 0;                                 // back in range
        long deadline = System.currentTimeMillis() + 5000;
        while (phone.stops.get() == 0 && System.currentTimeMillis() < deadline) Thread.sleep(20);
        assertEquals("the phone microphone is released", 1, phone.stops.get());
        Thread.sleep(400);
        assertEquals("ACTIVE/EARBUD", events.last());
        assertTrue(events.earbudSamples.get() > earbudBefore + 2000);
        long phoneAfter = events.phoneSamples.get();
        Thread.sleep(200);
        assertEquals("no phone sound after the switch back", phoneAfter, events.phoneSamples.get());
        c.stop();
    }

    @Test
    public void failsWhenTheFallbackCannotStartEither() throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        earbuds.refuse = new OvertoothException(OvertoothError.SERVICE_NOT_FOUND, "no Overtooth service");
        FakePhoneMic phone = new FakePhoneMic();
        phone.refuse = new OvertoothException(OvertoothError.PERMISSION_MISSING, "RECORD_AUDIO not granted");
        Events events = new Events();
        MicController c = controller(earbuds, phone, new MicController.Options(), events);
        c.start();
        assertTrue(events.await("FAILED/PHONE/PERMISSION_MISSING", 2000));
        c.stop();
    }

    @Test
    public void stopBeforeStartAndTwice() {
        MicController c = controller(new DuplexSessionTest.Earbuds(TestSupport.defaultOffer()), new FakePhoneMic(), new MicController.Options(), new Events());
        c.stop();
        c.stop();
        assertEquals(MicController.State.STOPPED, c.state());
        try {
            c.start();
            org.junit.Assert.fail();
        } catch (IllegalStateException expected) {
            assertFalse(expected.getMessage().isEmpty());
        }
    }

    @Test
    public void pcmStreamDeliversInOrderAndDropsTheOldestWhenFull() throws Exception {
        PcmStream stream = new PcmStream(320);
        MicFrame frame = new MicFrame();
        frame.sampleRate = 16000;
        short[] block = new short[160];
        for (int b = 0; b < 3; b++) {                          // 480 samples into room for 320
            for (int i = 0; i < 160; i++) block[i] = (short) (b * 160 + i);
            stream.onPcm(block, 160, frame);
        }
        assertEquals(320, stream.available());
        assertEquals(160, stream.droppedSamples());
        short[] out = new short[500];
        int n = stream.read(out, 0, 500, 0);
        assertEquals(320, n);
        for (int i = 0; i < n; i++) assertEquals(160 + i, out[i]);
        assertEquals(0, stream.read(out, 0, 10, 20));         // nothing yet: times out
        assertEquals(16000, stream.sampleRate());

        Thread writer = new Thread(() -> {
            try {
                Thread.sleep(50);
            } catch (InterruptedException ignored) {
                return;
            }
            stream.onPcm(block, 100, frame);
        });
        writer.start();
        assertEquals(100, stream.read(out, 0, 500, 2000));    // a blocked read wakes up
        stream.close();
        assertEquals(-1, stream.read(out, 0, 10, 100));
    }
}
