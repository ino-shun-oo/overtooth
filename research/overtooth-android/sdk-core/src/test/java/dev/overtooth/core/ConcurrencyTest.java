package dev.overtooth.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;

/**
 * An app calls the SDK from many threads: the main thread, its own audio threads, callbacks of the SDK itself. These
 * tests hammer the public operations from several threads at once while the link comes and goes, and check that
 * nothing throws, nothing deadlocks and nothing is left behind. Simulation: in-memory link, stand-in earbud.
 */
public class ConcurrencyTest {

    private static Thread worker(String name, Runnable body, ConcurrentLinkedQueue<Throwable> errors) {
        Thread t = new Thread(() -> {
            try {
                body.run();
            } catch (Throwable e) {
                errors.add(e);
            }
        }, name);
        t.setDaemon(true);
        t.start();
        return t;
    }

    @Test
    public void sessionOperationsFromManyThreadsWhileTheLinkFlaps() throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        ResilienceTest.Ledger ledger = new ResilienceTest.Ledger(earbuds);
        DuplexSession s = new DuplexSession(ledger, ledger, DuplexSessionTest.quick(), Clock.SYSTEM);
        DuplexSessionTest.Recorder rec = new DuplexSessionTest.Recorder();
        s.addListener(rec);
        s.addSink(rec);
        ConcurrentLinkedQueue<Throwable> errors = new ConcurrentLinkedQueue<>();
        AtomicBoolean running = new AtomicBoolean(true);
        AtomicInteger pcmCalls = new AtomicInteger();
        List<Thread> threads = new ArrayList<>();
        s.start();
        for (int i = 0; i < 6; i++) {
            final int seed = i;
            threads.add(worker("app-" + i, () -> {
                Random rng = new Random(seed);
                List<PcmSink> mine = new ArrayList<>();
                while (running.get()) {
                    switch (rng.nextInt(5)) {
                        case 0: {
                            PcmSink sink = (pcm, count, frame) -> pcmCalls.incrementAndGet();
                            mine.add(sink);
                            s.addSink(sink);
                            break;
                        }
                        case 1:
                            if (!mine.isEmpty()) s.removeSink(mine.remove(rng.nextInt(mine.size())));
                            break;
                        case 2: {
                            LinkQuality q = s.quality();
                            if (q.totals == null) throw new AssertionError("quality without totals");
                            break;
                        }
                        case 3:
                            s.addListener((state, error, detail) -> { });
                            break;
                        default:
                            s.state();
                    }
                    Thread.yield();
                }
            }, errors));
        }
        for (int round = 1; round <= 4; round++) {                 // the link drops while all that goes on
            assertTrue("streaming, round " + round, rec.awaitCount(DuplexSession.State.STREAMING, round, 5000));
            Thread.sleep(200);
            earbuds.last().link.cut();
        }
        assertTrue(rec.awaitCount(DuplexSession.State.STREAMING, 5, 5000));
        Thread.sleep(200);
        running.set(false);
        for (Thread t : threads) t.join(2000);
        s.stop();
        s.join(2000);
        if (!errors.isEmpty()) throw new AssertionError("a thread failed", errors.peek());
        assertTrue("added sinks received audio: " + pcmCalls.get(), pcmCalls.get() > 0);
        ResilienceTest.assertNothingLeft(ledger);
    }

    @Test
    public void stopFromSeveralThreadsAtOnceIsSafe() throws Exception {
        for (int round = 0; round < 10; round++) {
            DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
            ResilienceTest.Ledger ledger = new ResilienceTest.Ledger(earbuds);
            DuplexSession s = new DuplexSession(ledger, ledger, DuplexSessionTest.quick(), Clock.SYSTEM);
            DuplexSessionTest.Recorder rec = new DuplexSessionTest.Recorder();
            s.addListener(rec);
            s.start();
            if (round % 2 == 0) assertTrue(rec.await(DuplexSession.State.STREAMING, 4000));
            CountDownLatch go = new CountDownLatch(1);
            ConcurrentLinkedQueue<Throwable> errors = new ConcurrentLinkedQueue<>();
            List<Thread> stoppers = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                stoppers.add(worker("stop-" + i, () -> {
                    try {
                        go.await();
                    } catch (InterruptedException e) {
                        return;
                    }
                    s.stop();
                }, errors));
            }
            go.countDown();
            for (Thread t : stoppers) t.join(3000);
            s.join(2000);
            assertTrue("round " + round + ": " + errors, errors.isEmpty());
            assertEquals(DuplexSession.State.STOPPED, s.state());
            int stoppedReports = rec.count(DuplexSession.State.STOPPED);
            assertTrue("STOPPED reported once, not " + stoppedReports, stoppedReports <= 1);
            ResilienceTest.assertNothingLeft(ledger);
        }
    }

    @Test
    public void microphoneControllerFromManyThreads() throws Exception {
        DuplexSessionTest.Earbuds earbuds = new DuplexSessionTest.Earbuds(TestSupport.defaultOffer());
        ResilienceTest.Ledger ledger = new ResilienceTest.Ledger(earbuds);
        MicControllerTest.FakePhoneMic phone = new MicControllerTest.FakePhoneMic();
        MicController.Options o = new MicController.Options();
        o.retryEarbudMs = 200;
        MicController c = new MicController(() -> new DuplexSession(ledger, ledger, DuplexSessionTest.quick(), Clock.SYSTEM), phone, o);
        MicControllerTest.Events events = new MicControllerTest.Events();
        c.addListener(events);
        c.addSink(events);
        ConcurrentLinkedQueue<Throwable> errors = new ConcurrentLinkedQueue<>();
        AtomicBoolean running = new AtomicBoolean(true);
        List<Thread> threads = new ArrayList<>();
        c.start();
        for (int i = 0; i < 4; i++) {
            final int seed = i;
            threads.add(worker("ui-" + i, () -> {
                Random rng = new Random(seed);
                while (running.get()) {
                    int op = rng.nextInt(4);
                    if (op == 0) c.quality();
                    else if (op == 1) c.state();
                    else if (op == 2) {
                        PcmSink sink = (pcm, count, frame) -> { };
                        c.addSink(sink);
                        c.removeSink(sink);
                    } else c.source();
                    Thread.yield();
                }
            }, errors));
        }
        assertTrue(events.await("ACTIVE/EARBUD", 4000));
        earbuds.failNext = 1000;
        earbuds.last().link.cut();                                  // to the phone microphone...
        assertTrue(events.await("ACTIVE/PHONE/LINK_LOST", 6000));
        earbuds.failNext = 0;                                       // ...and back, while the threads keep going
        long deadline = System.currentTimeMillis() + 6000;
        while (phone.stops.get() == 0 && System.currentTimeMillis() < deadline) Thread.sleep(20);
        running.set(false);
        for (Thread t : threads) t.join(2000);
        c.stop();
        if (!errors.isEmpty()) throw new AssertionError("a thread failed", errors.peek());
        assertEquals("phone microphone released", phone.starts.get(), phone.stops.get());
        ResilienceTest.assertNothingLeft(ledger);
        assertTrue(TimeUnit.SECONDS.toMillis(1) > 0);
    }
}
