package dev.overtooth.core;

import static org.junit.Assert.assertTrue;

import java.util.Random;

import org.junit.Test;

/**
 * One hour of microphone audio through the playout engine, in virtual time (a few seconds of real time): does the
 * engine keep its memory flat and its cost per frame small over a long run? The link is made up but unkind: jitter,
 * the earbud's clock 150 ppm slow (as measured with the Raspberry Pi prototype), 0.5 % of packets lost, and a 150 ms
 * stall every 90 s. Simulation; the cost is measured on the build machine's JVM, not on a phone.
 */
public class SoakTest {

    @Test
    public void oneHourKeepsMemoryFlatAndCostSmall() {
        final int frameMs = 10;
        final int framesPerSegment = 10 * 60 * 1000 / frameMs;          // ten minutes
        final int segments = 6;                                         // one hour
        PlayoutEngine.Settings settings = new PlayoutEngine.Settings();
        settings.frameMs = frameMs;
        PlayoutEngine engine = new PlayoutEngine(settings, null);
        Random rng = new Random(11);
        byte[] payload = new byte[30];
        long[] heapAfter = new long[segments];
        long workNs = 0, slots = 0;
        int q = 0;
        double pendingArrival = Double.NaN;
        int pendingSeq = -1;
        boolean started = false;
        for (int seg = 0; seg < segments; seg++) {
            int end = q + framesPerSegment;
            while (q < end || !Double.isNaN(pendingArrival)) {
                if (Double.isNaN(pendingArrival) && q < end) {
                    double capture = q * frameMs * (1 + 150e-6);             // the earbud's clock runs slow
                    double arrival = capture + frameMs + 4 + rng.nextDouble() * 12;
                    double sinceStall = capture % 90_000;
                    if (sinceStall < 150) arrival = capture - sinceStall + 150 + frameMs + 4 + (q % 15) * 0.2;   // held, then a burst
                    boolean lost = rng.nextDouble() < 0.005;
                    pendingSeq = q++;
                    pendingArrival = lost ? Double.NaN : arrival;
                    if (lost) continue;
                }
                long arrivalNs = (long) (pendingArrival * 1e6);
                if (!started) {
                    long t0 = System.nanoTime();
                    engine.offer(pendingSeq & 0xFFFF, payload, arrivalNs);
                    workNs += System.nanoTime() - t0;
                    started = true;
                    pendingArrival = Double.NaN;
                    continue;
                }
                // play every slot that falls due before this packet arrives, then hand the packet over
                while (engine.dueNs() <= arrivalNs) {
                    long t0 = System.nanoTime();
                    engine.next(engine.dueNs());
                    workNs += System.nanoTime() - t0;
                    slots++;
                }
                long t0 = System.nanoTime();
                engine.offer(pendingSeq & 0xFFFF, payload, arrivalNs);
                workNs += System.nanoTime() - t0;
                pendingArrival = Double.NaN;
            }
            heapAfter[seg] = usedHeapAfterGc();
        }
        PlayoutStats s = engine.stats();
        double usPerSlot = workNs / 1e3 / Math.max(1, slots);
        long growth = heapAfter[segments - 1] - heapAfter[1];
        String report = String.format(java.util.Locale.ROOT,
                "slots %d (%.1f min), %.2f us per slot, heap after 10 min %d kB, after 60 min %d kB, growth %d kB, "
                        + "original %d concealed %d silent %d inserted %d dropped %d, hold %.1f ms, speed %.0f ppm",
                slots, slots * frameMs / 60000.0, usPerSlot, heapAfter[1] / 1024, heapAfter[segments - 1] / 1024, growth / 1024,
                s.original, s.concealed, s.silence, s.inserted, s.dropped, s.holdMs, s.speedPpm);
        System.out.println("SoakTest: " + report);
        assertTrue("an hour of slots was played: " + report, slots > 0.99 * segments * framesPerSegment);
        assertTrue("memory does not grow over the hour: " + report, growth < 2 * 1024 * 1024);
        assertTrue("cost per slot is far below the 10 ms frame: " + report, usPerSlot < 200);
        assertTrue("the clock difference is followed: " + report, Math.abs(s.speedPpm + 150) < 100);
    }

    private static long usedHeapAfterGc() {
        Runtime rt = Runtime.getRuntime();
        for (int i = 0; i < 3; i++) {
            System.gc();
            try {
                Thread.sleep(30);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return rt.totalMemory() - rt.freeMemory();
    }
}
