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
        private MicFrame.Source lastAudio;

        @Override
        public synchronized void onState(MicController.State state, MicFrame.Source source, OvertoothError error) {
            log.add(state + "/" + source + (error == null ? "" : "/" + error));
            notifyAll();
        }

        @Override
        public void onPcm(short[] pcm, int count, MicFrame frame) {
            (frame.source == MicFrame.Source.EARBUD ? earbudSamples : phoneSamples).addAndGet(count);
            synchronized (this) {                             // the order of sound and state, in one log
                if (frame.source != lastAudio) {
                    lastAudio = frame.source;
                    log.add("AUDIO/" + frame.source);
                }
            }
        }

        synchronized int indexOf(String entry, int from) {
            for (int i = Math.max(0, from); i < log.size(); i++) if (log.get(i).equals(entry)) return i;
            return -1;
        }

        synchronized int lastIndexOf(String entry) {
            return log.lastIndexOf(entry);
        }

        synchronized List<String> copy() {
            return new ArrayList<>(log);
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
    static class FakePhoneMic implements MicController.FallbackSource {
        final AtomicInteger starts = new AtomicInteger(), stops = new AtomicInteger();
        volatile OvertoothException refuse;
        private volatile Thread thread;

        @Override
        public void start(PcmSink sink) throws OvertoothException {
            if (refuse != null) throw refuse;
            starts.incrementAndGet();
            MicFrame first = new MicFrame();                  // as the contract says: the first block before returning
            first.source = MicFrame.Source.PHONE;
            first.sampleRate = 16000;
            sink.onPcm(new short[160], 160, first);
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

    /** The platform's recorder fails after it started (2026-12-02): the app must hear FAILED, not a silent ACTIVE. */
    @Test
    public void aFallbackThatStopsDeliveringIsReportedAsFailed() throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        earbuds.refuse = new OvertoothException(OvertoothError.SERVICE_NOT_FOUND, "no Overtooth service");
        final java.util.concurrent.atomic.AtomicReference<Runnable> fail = new java.util.concurrent.atomic.AtomicReference<>();
        FakePhoneMic phone = new FakePhoneMic() {
            @Override
            public void start(PcmSink sink, Runnable failed) throws OvertoothException {
                fail.set(failed);
                start(sink);
            }
        };
        Events events = new Events();
        MicController.Options o = new MicController.Options();
        o.retryUnsupportedMs = 0;
        MicController c = controller(earbuds, phone, o, events);
        c.start();
        assertTrue(events.await("ACTIVE/PHONE/SERVICE_NOT_FOUND", 2000));
        fail.get().run();                                            // the recorder breaks down
        assertTrue(events.await("FAILED/PHONE/FALLBACK_FAILED", 2000));
        assertEquals("the broken source was released", 1, phone.stops.get());
        fail.get().run();                                            // a second report changes nothing
        c.stop();
        fail.get().run();                                            // nor one after stop (no exception either)
        assertEquals(1, phone.stops.get());
        assertEquals(MicController.State.FAILED, c.state());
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

    /**
     * QA-002: sound from a source reaches the app before ACTIVE for that source, for the earbud and for the phone, and
     * only one source delivers at a time: after the earbud takes over again, no phone sound follows.
     */
    @Test
    public void soundComesBeforeActiveAndOneSourceAtATime() throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        FakePhoneMic phone = new FakePhoneMic();
        Events events = new Events();
        MicController.Options o = new MicController.Options();
        o.retryEarbudMs = 300;
        MicController c = controller(earbuds, phone, o, events);
        c.start();
        assertTrue(events.await("ACTIVE/EARBUD", 3000));
        int audioE = events.indexOf("AUDIO/EARBUD", 0), activeE = events.indexOf("ACTIVE/EARBUD", 0);
        assertTrue("earbud sound before ACTIVE/EARBUD: " + events.copy(), audioE >= 0 && audioE < activeE);

        earbuds.failNext = 1000;                              // lost: the phone microphone takes over
        earbuds.last().link.cut();
        assertTrue(events.await("ACTIVE/PHONE/LINK_LOST", 4000));
        int activeP = events.indexOf("ACTIVE/PHONE/LINK_LOST", 0), audioP = events.indexOf("AUDIO/PHONE", activeE);
        assertTrue("phone sound before ACTIVE/PHONE: " + events.copy(), audioP >= 0 && audioP < activeP);

        earbuds.failNext = 0;                                 // back: the earbud takes over again
        long deadline = System.currentTimeMillis() + 5000;
        int activeE2 = -1;
        while (activeE2 < 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
            activeE2 = events.indexOf("ACTIVE/EARBUD", activeP);
        }
        assertTrue("the earbud returned: " + events.copy(), activeE2 > 0);
        int audioE2 = events.indexOf("AUDIO/EARBUD", activeP);
        assertTrue("earbud sound before the second ACTIVE/EARBUD: " + events.copy(), audioE2 >= 0 && audioE2 < activeE2);
        Thread.sleep(300);
        assertTrue("no phone sound after the earbud took over: " + events.copy(), events.lastIndexOf("AUDIO/PHONE") < audioE2);
        c.stop();
        assertEquals(phone.starts.get(), phone.stops.get());
    }

    /**
     * ACTIVE + EARBUD must wait until every sink has had the earbud's first block, however slow a sink is. Before 0.4.4
     * the report was posted to the worker before the blocks were handed out, so a slow sink (or a loaded machine, as on
     * CI) let ACTIVE through first. Deterministic: the first sink sleeps on its first block.
     */
    @Test
    public void earbudActiveWaitsForASlowSink() throws Exception {
        for (MicFrame.Source first : new MicFrame.Source[]{MicFrame.Source.EARBUD, MicFrame.Source.PHONE}) {
            DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
            if (first == MicFrame.Source.PHONE) earbuds.refuse = new OvertoothException(OvertoothError.SERVICE_NOT_FOUND, "no service");
            FakePhoneMic phone = new FakePhoneMic();
            Events events = new Events();
            MicController c = new MicController(
                    () -> new DuplexSession(earbuds, (config, rate) -> new TestSupport.FakeDecoder(), DuplexSessionTest.quick(), Clock.SYSTEM),
                    phone, new MicController.Options());
            c.addListener(events);
            java.util.concurrent.atomic.AtomicBoolean slept = new java.util.concurrent.atomic.AtomicBoolean();
            c.addSink((pcm, count, frame) -> {                  // an app's slow sink, ahead of the recorder
                if (slept.compareAndSet(false, true)) {
                    try {
                        Thread.sleep(150);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            });
            c.addSink(events);
            try {
                c.start();
                String active = first == MicFrame.Source.EARBUD ? "ACTIVE/EARBUD" : "ACTIVE/PHONE/SERVICE_NOT_FOUND";
                assertTrue(first + ": " + events.copy(), events.await(active, 6000));
                int a = events.indexOf("AUDIO/" + first, 0), st = events.indexOf(active, 0);
                assertTrue(first + ": sound before " + active + ": " + events.copy(), a >= 0 && a < st);
            } finally {
                c.stop();
            }
        }
    }

    /**
     * The link drops while the earbud's first block is still being handed out (a sink stuck for 900 ms): the hand-over is stale and
     * must neither stop the bridge's phone microphone nor report ACTIVE + EARBUD. With the bridge off the app must end
     * up hearing RECONNECTING, with the bridge on ACTIVE + PHONE.
     */
    @Test
    public void aDropDuringTheFirstEarbudBlockIsNotReportedAsActive() throws Exception {
        for (boolean bridgeOn : new boolean[]{false, true}) {
            DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
            FakePhoneMic phone = new FakePhoneMic();
            Events events = new Events();
            MicController.Options o = new MicController.Options();
            o.retryEarbudMs = 60_000;
            o.bridgeWhileReconnecting = bridgeOn;
            MicController c = new MicController(
                    () -> new DuplexSession(earbuds, (config, rate) -> new TestSupport.FakeDecoder(), DuplexSessionTest.quick(), Clock.SYSTEM),
                    phone, o);
            c.addListener(events);
            java.util.concurrent.atomic.AtomicBoolean cut = new java.util.concurrent.atomic.AtomicBoolean();
            c.addSink((pcm, count, frame) -> {
                if (frame.source == MicFrame.Source.EARBUD && cut.compareAndSet(false, true)) {
                    earbuds.failNext = 1000;                  // the link goes and stays away
                    earbuds.last().link.cut();
                    // an app's sink that blocks for longer than the session waits for its audio thread (500 ms) and
                    // ignores interrupts: the session reports RECONNECTING while this block is still being delivered
                    long end = System.nanoTime() + 900_000_000L;
                    while (System.nanoTime() < end) Thread.onSpinWait();
                }
            });
            c.addSink(events);
            try {
                c.start();
                String expected = bridgeOn ? "ACTIVE/PHONE/LINK_LOST" : "RECONNECTING/EARBUD/LINK_LOST";
                assertTrue("bridge " + bridgeOn + ": " + events.copy(), events.await(expected, 4000));
                Thread.sleep(1200);                           // the stale hand-over, if any, has run by now
                List<String> log = events.copy();
                String lastState = null;
                for (String e : log) if (!e.startsWith("AUDIO/")) lastState = e;
                assertEquals("bridge " + bridgeOn + ": " + log, expected, lastState);
                assertEquals("bridge " + bridgeOn + ": no ACTIVE/EARBUD without earbud sound: " + log, -1, events.indexOf("ACTIVE/EARBUD", 0));
                if (bridgeOn) assertEquals("the bridge's phone microphone was not stopped: " + log, 0, phone.stops.get());
            } finally {
                c.stop();
            }
        }
    }

    /**
     * One source at a time, also for a block already on its way: a phone block that has passed the "phone is
     * delivering" check must reach every sink before the earbud's first block, never after it. Before 0.4.5 two
     * threads could be inside the fan-out at once, so a slow sink let a phone block arrive after the earbud's first
     * one (seen as a 1-in-3 flake of fallsBackWhenTheLinkIsLostAndReturnsWhenTheEarbudDoes).
     */
    @Test
    public void aPhoneBlockOnItsWayNeverArrivesAfterTheEarbudsFirst() throws Exception {
        for (int round = 0; round < 5; round++) {
            DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
            earbuds.refuse = new OvertoothException(OvertoothError.SERVICE_NOT_FOUND, "not yet");
            FakePhoneMic phone = new FakePhoneMic();
            Events events = new Events();
            MicController.Options o = new MicController.Options();
            o.retryUnsupportedMs = 300;
            MicController c = new MicController(
                    () -> new DuplexSession(earbuds, (config, rate) -> new TestSupport.FakeDecoder(), DuplexSessionTest.quick(), Clock.SYSTEM),
                    phone, o);
            c.addListener(events);
            c.addSink((pcm, count, frame) -> {                  // a slow sink: phone blocks spend 8 ms here
                if (frame.source == MicFrame.Source.PHONE) {
                    try {
                        Thread.sleep(8);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            });
            c.addSink(events);
            try {
                c.start();
                assertTrue(events.copy().toString(), events.await("ACTIVE/PHONE/SERVICE_NOT_FOUND", 3000));
                earbuds.refuse = null;                        // the earbud appears; the retry finds it
                assertTrue(events.copy().toString(), events.await("ACTIVE/EARBUD", 4000));
                Thread.sleep(200);
                List<String> log = events.copy();
                int firstEarbud = log.indexOf("AUDIO/EARBUD");
                assertTrue("round " + round + ": no phone sound after the earbud's first block: " + log,
                        firstEarbud >= 0 && log.lastIndexOf("AUDIO/PHONE") < firstEarbud);
            } finally {
                c.stop();
            }
        }
    }

    /**
     * QA-006: the bridge is running, the earbud comes back for a moment (its first block takes over the fan-out while
     * a stuck sink holds it), and the link drops again before ACTIVE + EARBUD. The phone microphone, still running,
     * must be heard again: before 0.4.6 the fan-out was left with no source and dropped every phone block.
     */
    @Test
    public void thePhoneIsHeardAgainWhenTheEarbudDropsDuringItsHandOver() throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        FakePhoneMic phone = new FakePhoneMic();
        Events events = new Events();
        MicController.Options o = new MicController.Options();
        o.bridgeWhileReconnecting = true;
        o.retryEarbudMs = 60_000;
        MicController c = new MicController(
                () -> new DuplexSession(earbuds, (config, rate) -> new TestSupport.FakeDecoder(), DuplexSessionTest.quick(), Clock.SYSTEM),
                phone, o);
        c.addListener(events);
        java.util.concurrent.atomic.AtomicBoolean armed = new java.util.concurrent.atomic.AtomicBoolean();
        c.addSink((pcm, count, frame) -> {
            if (frame.source == MicFrame.Source.EARBUD && armed.compareAndSet(true, false)) {
                earbuds.failNext = 1000;                      // the second drop: the earbud stays away
                earbuds.last().link.cut();
                long end = System.nanoTime() + 900_000_000L;  // stuck, ignoring interrupts
                while (System.nanoTime() < end) Thread.onSpinWait();
            }
        });
        c.addSink(events);
        try {
            c.start();
            assertTrue(events.copy().toString(), events.await("ACTIVE/EARBUD", 3000));
            earbuds.failNext = 2;                             // the first drop: back after two failed attempts
            earbuds.last().link.cut();
            assertTrue(events.copy().toString(), events.await("ACTIVE/PHONE/LINK_LOST", 3000));
            armed.set(true);                                  // the earbud's first block after coming back is held
            long deadline = System.currentTimeMillis() + 6000;
            while (armed.get() && System.currentTimeMillis() < deadline) Thread.sleep(20);
            assertTrue("the earbud came back for a moment: " + events.copy(), !armed.get());
            Thread.sleep(1500);                               // the stuck sink has returned, the session is reconnecting
            long phoneBefore = events.phoneSamples.get();
            Thread.sleep(500);
            assertTrue("the phone microphone is heard again: " + events.copy() + " phone samples " + phoneBefore + " -> " + events.phoneSamples.get(),
                    events.phoneSamples.get() > phoneBefore + 3000);
            assertEquals("no stop of the bridge's phone microphone", 0, phone.stops.get());
            assertEquals(-1, events.indexOf("ACTIVE/EARBUD", events.indexOf("ACTIVE/PHONE/LINK_LOST", 0)));
        } finally {
            c.stop();
        }
    }

    /** The same order with the CPU busy: busy threads compete with the audio and the controller (QA-002 saw it under load). */
    @Test
    public void soundComesBeforeActiveUnderLoad() throws Exception {
        java.util.concurrent.atomic.AtomicBoolean busy = new java.util.concurrent.atomic.AtomicBoolean(true);
        List<Thread> burners = new ArrayList<>();
        for (int i = 0; i < Runtime.getRuntime().availableProcessors() * 2; i++) {
            Thread t = new Thread(() -> {
                long x = 0;
                while (busy.get()) x += System.nanoTime() % 7;
                if (x == 42) System.out.print("");
            });
            t.setDaemon(true);
            t.start();
            burners.add(t);
        }
        try {
            for (int round = 0; round < 20; round++) {
                DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
                if (round % 2 == 0) earbuds.refuse = new OvertoothException(OvertoothError.SERVICE_NOT_FOUND, "no service");
                FakePhoneMic phone = new FakePhoneMic();
                Events events = new Events();
                MicController c = controller(earbuds, phone, new MicController.Options(), events);
                try {
                    c.start();
                    String active = round % 2 == 0 ? "ACTIVE/PHONE/SERVICE_NOT_FOUND" : "ACTIVE/EARBUD";
                    String audio = round % 2 == 0 ? "AUDIO/PHONE" : "AUDIO/EARBUD";
                    assertTrue("round " + round, events.await(active, 6000));
                    int a = events.indexOf(audio, 0), s = events.indexOf(active, 0);
                    assertTrue("round " + round + ": sound before " + active + ": " + events.copy(), a >= 0 && a < s);
                } finally {
                    c.stop();                                 // a failed round must not leave threads for the next tests
                }
            }
        } finally {
            busy.set(false);
            for (Thread t : burners) t.join(1000);
        }
    }

    /** Time from losing the link to the first phone-microphone sound, ms, with and without the bridge. */
    private static long silentGapMs(boolean bridge) throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        FakePhoneMic phone = new FakePhoneMic();
        Events events = new Events();
        MicController.Options o = new MicController.Options();
        o.retryEarbudMs = 300;
        o.bridgeWhileReconnecting = bridge;
        MicController c = controller(earbuds, phone, o, events);
        c.start();
        assertTrue(events.await("ACTIVE/EARBUD", 3000));
        earbuds.failNext = 1000;
        long cut = System.nanoTime();
        earbuds.last().link.cut();
        long deadline = System.currentTimeMillis() + 6000;
        while (events.phoneSamples.get() == 0 && System.currentTimeMillis() < deadline) Thread.sleep(2);
        long gap = (System.nanoTime() - cut) / 1_000_000;
        c.stop();
        assertEquals("phone microphone released", phone.starts.get(), phone.stops.get());
        return gap;
    }

    /**
     * With the bridge the phone microphone covers the reconnection at once; without it the app waits for the
     * reconnection to give up (reconnectTimeoutMs). Simulated link, test timings (reconnection limit 1.2 s).
     */
    @Test
    public void theBridgeCoversTheReconnectionAndHandsBackToTheEarbud() throws Exception {
        long without = silentGapMs(false), with = silentGapMs(true);
        assertTrue("without the bridge the gap lasts the reconnection: " + without + " ms", without >= 1000);
        assertTrue("with the bridge the phone microphone follows at once: " + with + " ms", with < 300);

        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        FakePhoneMic phone = new FakePhoneMic();
        Events events = new Events();
        MicController.Options o = new MicController.Options();
        o.retryEarbudMs = 300;
        o.bridgeWhileReconnecting = true;
        MicController c = controller(earbuds, phone, o, events);
        c.start();
        assertTrue(events.await("ACTIVE/EARBUD", 3000));
        earbuds.failNext = 3;                                 // a short outage: the reconnection succeeds
        earbuds.last().link.cut();
        assertTrue("bridged at once", events.await("ACTIVE/PHONE/LINK_LOST", 1000));
        long deadline = System.currentTimeMillis() + 5000;
        while (phone.stops.get() == 0 && System.currentTimeMillis() < deadline) Thread.sleep(20);
        assertEquals("the phone microphone is released when the earbud streams again", 1, phone.stops.get());
        Thread.sleep(300);
        assertEquals("ACTIVE/EARBUD", events.last());
        assertFalse("RECONNECTING is not reported while bridged", events.log.contains("RECONNECTING/EARBUD/LINK_LOST"));
        c.stop();
        assertEquals(phone.starts.get(), phone.stops.get());
    }

    /**
     * The fallback is slow to start (the platform refuses, or the first sound is late: up to about 3.5 s). A stop()
     * meanwhile must not wait for it, and must end in STOPPED, not FAILED (2026-12-03).
     */
    @Test
    public void stopDuringASlowFallbackStartIsPromptAndClean() throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        earbuds.refuse = new OvertoothException(OvertoothError.SERVICE_NOT_FOUND, "no Overtooth service");
        final java.util.concurrent.CountDownLatch starting = new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        FakePhoneMic phone = new FakePhoneMic() {
            @Override
            public void start(PcmSink sink) throws OvertoothException {
                starting.countDown();
                long end = System.currentTimeMillis() + 5000;           // a platform that keeps refusing
                while (!cancelled.get() && System.currentTimeMillis() < end) {
                    try {
                        Thread.sleep(10);
                    } catch (InterruptedException e) {
                        break;
                    }
                }
                if (cancelled.get()) throw new OvertoothException(OvertoothError.FALLBACK_FAILED, "stopped while opening");
                super.start(sink);
            }

            @Override
            public void cancel() {
                cancelled.set(true);
            }
        };
        Events events = new Events();
        MicController c = controller(earbuds, phone, new MicController.Options(), events);
        c.start();
        assertTrue("the fallback is starting", starting.await(3, java.util.concurrent.TimeUnit.SECONDS));
        long t0 = System.nanoTime();
        c.stop();
        long tookMs = (System.nanoTime() - t0) / 1_000_000;
        assertTrue("stop() did not wait for the slow start: " + tookMs + " ms", tookMs < 500);
        assertEquals(MicController.State.STOPPED, c.state());
        assertFalse("a stop is not reported as a failure: " + events.log, events.log.stream().anyMatch(e -> e.startsWith("FAILED")));
        assertEquals("nothing was started that is not stopped", phone.starts.get(), phone.stops.get());
    }

    /** No fallback possible: the bridge stays out of the way and the app hears RECONNECTING as before. */
    @Test
    public void aBridgeThatCannotStartLeavesReconnectingAsBefore() throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        FakePhoneMic phone = new FakePhoneMic();
        Events events = new Events();
        MicController.Options o = new MicController.Options();
        o.bridgeWhileReconnecting = true;
        MicController c = controller(earbuds, phone, o, events);
        c.start();
        assertTrue(events.await("ACTIVE/EARBUD", 3000));
        phone.refuse = new OvertoothException(OvertoothError.PERMISSION_MISSING, "no RECORD_AUDIO");
        earbuds.failNext = 3;
        earbuds.last().link.cut();
        assertTrue(events.await("RECONNECTING/EARBUD/LINK_LOST", 2000));
        assertTrue(events.await("ACTIVE/EARBUD", 4000));
        c.stop();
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
        assertEquals(events.copy().toString(), "ACTIVE/EARBUD", events.last());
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
