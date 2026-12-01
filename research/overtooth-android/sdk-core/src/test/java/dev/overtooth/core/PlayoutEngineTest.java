package dev.overtooth.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.Test;

/**
 * The playout rule in virtual time. Two kinds of test: properties that must hold on any link, and agreement with
 * the reference rule (otd_playout.py) on recorded synthetic traces. Everything here is simulation.
 */
public class PlayoutEngineTest {

    /** What a run produced. Delay = when a slot was played minus when its frame was captured (no codec, no device). */
    static final class Run {
        PlayoutStats stats;
        double[] delaysMs;
        double firstThirdMs, lastThirdMs, maxHoldMs;
        List<PlayoutEngine.Kind> kinds = new ArrayList<>();

        double percentile(double p) {
            double[] sorted = delaysMs.clone();
            Arrays.sort(sorted);
            return sorted[Math.min(sorted.length - 1, (int) (sorted.length * p))];
        }

        long wholeFrameEdits() {
            return stats.inserted + stats.dropped;
        }
    }

    /**
     * Plays a trace. arrivalsMs[q] is when packet q reaches the host (NaN: never); frame q was captured at
     * q * frameMs / (1 + ppm * 1e-6).
     */
    static Run run(double[] arrivalsMs, int frameMs, double ppm, PlayoutEngine.Settings settings, PlayoutEngine.RedundancyProbe probe, boolean fecPackets) {
        settings.frameMs = frameMs;
        PlayoutEngine engine = new PlayoutEngine(settings, probe);
        Integer[] order = new Integer[arrivalsMs.length];
        int n = 0;
        for (int q = 0; q < arrivalsMs.length; q++) if (!Double.isNaN(arrivalsMs[q])) order[n++] = q;
        final Integer[] present = Arrays.copyOf(order, n);
        Arrays.sort(present, (a, b) -> Double.compare(arrivalsMs[a], arrivalsMs[b]));
        double end = arrivalsMs[present[present.length - 1]];
        int next = 0;
        engine.offer(present[0] & 0xFFFF, packet(present[0], fecPackets), (long) (arrivalsMs[present[0]] * 1e6));
        next = 1;
        List<Double> delays = new ArrayList<>();
        Run out = new Run();
        while (engine.dueNs() / 1e6 < end) {
            long due = engine.dueNs();
            while (next < present.length && arrivalsMs[present[next]] * 1e6 <= due) {
                int q = present[next++];
                engine.offer(q & 0xFFFF, packet(q, fecPackets), (long) (arrivalsMs[q] * 1e6));
            }
            PlayoutEngine.Slot slot = engine.next(due);
            double captured = slot.sequence * frameMs / (1 + ppm * 1e-6);
            delays.add(due / 1e6 - captured);
            out.kinds.add(slot.kind);
            double hold = engine.stats().holdMs;
            if (!Double.isNaN(hold)) out.maxHoldMs = Math.max(out.maxHoldMs, hold);
        }
        out.stats = engine.stats();
        out.delaysMs = new double[delays.size()];
        for (int i = 0; i < out.delaysMs.length; i++) out.delaysMs[i] = delays.get(i);
        int third = out.delaysMs.length / 3;
        out.firstThirdMs = median(Arrays.copyOfRange(out.delaysMs, 0, third));
        out.lastThirdMs = median(Arrays.copyOfRange(out.delaysMs, 2 * third, out.delaysMs.length));
        return out;
    }

    static byte[] packet(int q, boolean fec) {
        return new byte[]{(byte) (q & 0x7F), (byte) (fec ? 'F' : 0)};
    }

    static double median(double[] values) {
        double[] sorted = values.clone();
        Arrays.sort(sorted);
        return sorted[sorted.length / 2];
    }

    /** A link like the measured one: most packets quick, some a few tens of ms late, order kept. */
    static double[] link(int frames, int frameMs, double ppm, long seed, double lossShare) {
        Random rng = new Random(seed);
        double[] arrivals = new double[frames];
        double last = 0;
        for (int q = 0; q < frames; q++) {
            double sent = q * frameMs / (1 + ppm * 1e-6) + 5;
            double extra = Math.max(0, rng.nextGaussian() * 6) + (rng.nextDouble() < 0.08 ? 15 + rng.nextDouble() * 15 : 0);
            last = Math.max(last, sent + extra);
            arrivals[q] = rng.nextDouble() < lossShare ? Double.NaN : last;
        }
        return arrivals;
    }

    @Test
    public void perfectLinkPlaysEveryFrameOnce() {
        double[] arrivals = new double[6000];
        for (int q = 0; q < arrivals.length; q++) arrivals[q] = q * 10 + 5;
        Run r = run(arrivals, 10, 0, new PlayoutEngine.Settings(), null, false);
        assertEquals(0, r.stats.concealed + r.stats.silence + r.stats.inserted + r.stats.recovered);
        assertTrue("original " + r.stats.original, r.stats.original >= 5990);
        // nothing to cover: the hold settles on the safety margin, a few ms
        assertTrue("delay after settling " + r.lastThirdMs, r.lastThirdMs < 15);
    }

    @Test
    public void clockDifferenceDoesNotAccumulate() {
        for (double ppm : new double[]{-300, -100, 30, 100, 300}) {
            Run r = run(link(60000, 10, ppm, 7, 0), 10, ppm, new PlayoutEngine.Settings(), null, false);   // 10 minutes
            assertTrue(ppm + " ppm: delay moved from " + r.firstThirdMs + " to " + r.lastThirdMs, Math.abs(r.lastThirdMs - r.firstThirdMs) < 5);
            assertTrue(ppm + " ppm: whole-frame edits " + r.wholeFrameEdits(), r.wholeFrameEdits() <= 6);
            assertEquals(ppm + " ppm: silence", 0, r.stats.silence);
            // the speed correction ends near the clock difference (the sender is fast by ppm, so we play fast by ppm)
            assertTrue(ppm + " ppm: correction " + r.stats.speedPpm, Math.abs(r.stats.speedPpm - ppm) < 900);
        }
    }

    @Test
    public void withoutClockFollowingWholeFramesDoTheWork() {
        PlayoutEngine.Settings whole = new PlayoutEngine.Settings();
        whole.followClock = false;
        Run frames = run(link(60000, 10, 300, 7, 0), 10, 300, whole, null, false);
        Run follow = run(link(60000, 10, 300, 7, 0), 10, 300, new PlayoutEngine.Settings(), null, false);
        assertTrue("frames-only edits " + frames.wholeFrameEdits() + " vs following " + follow.wholeFrameEdits(),
                frames.wholeFrameEdits() > 3 * Math.max(1, follow.wholeFrameEdits()));
        assertTrue(Math.abs(frames.lastThirdMs - frames.firstThirdMs) < 12);   // still bounded, just coarser
    }

    @Test
    public void holdCoversTheRequestedShareOfPackets() {
        Run r = run(link(60000, 10, 30, 11, 0), 10, 30, new PlayoutEngine.Settings(), null, false);
        double concealedShare = (double) (r.stats.concealed + r.stats.inserted) / r.stats.slots();
        assertTrue("concealed share " + concealedShare, concealedShare < 0.02);     // aiming at 1 %
        assertTrue("concealed share " + concealedShare, concealedShare > 0.0005);   // and not paying delay for nothing
        assertEquals(r.stats.lateArrivals, r.stats.concealed);                      // every late packet is one concealed slot
    }

    @Test
    public void aLongStallIsCappedNotFollowed() {
        double[] arrivals = link(30000, 10, 30, 3, 0);
        for (int k = 0; k < 30; k++) arrivals[15000 + k] = Math.max(arrivals[15000 + k], 15000 * 10 + 5 + 300);   // 300 ms stall
        for (int q = 15001; q < arrivals.length; q++) arrivals[q] = Math.max(arrivals[q], arrivals[q - 1]);
        PlayoutEngine.Settings s = new PlayoutEngine.Settings();
        Run r = run(arrivals, 10, 30, s, null, false);
        assertTrue("hold never exceeds cap + margin: " + r.maxHoldMs, r.maxHoldMs <= s.capMs + s.safetyMs + 10 + 1);
        assertTrue("the stall is concealed, then silent", r.stats.silence > 0);
        assertTrue("delay stays bounded: max " + r.percentile(1.0), r.percentile(1.0) < 5 + s.capMs + s.safetyMs + 40);
        assertTrue("a run longer than 60 ms was recorded", r.stats.concealmentRuns[4] >= 1);
        // and it comes back: the last third is like the first
        assertTrue(Math.abs(r.lastThirdMs - r.firstThirdMs) < 8);
    }

    @Test
    public void lostPacketsAreConcealedAndRedundancyIsUsedWhenItIsThere() {
        double[] arrivals = new double[20000];
        Random rng = new Random(5);
        for (int q = 0; q < arrivals.length; q++) arrivals[q] = rng.nextDouble() < 0.03 && q > 200 ? Double.NaN : q * 10 + 5;
        Run plain = run(arrivals, 10, 0, new PlayoutEngine.Settings(), null, false);
        assertEquals(0, plain.stats.recovered);
        assertTrue(plain.stats.concealed > 400);
        assertEquals(0, plain.stats.silence);

        // with redundancy, a copy is only there if the next packet has arrived by the slot's turn: hold one frame more
        PlayoutEngine.Settings held = new PlayoutEngine.Settings();
        held.safetyMs = 13;
        Run fec = run(arrivals, 10, 0, held, p -> p[1] == 'F', true);
        assertTrue("recovered " + fec.stats.recovered + " concealed " + fec.stats.concealed, fec.stats.recovered > 5 * Math.max(1, fec.stats.concealed));
    }

    @Test
    public void sequenceNumbersWrapWithoutAGlitch() {
        double[] arrivals = new double[140000];                                 // past 65536 twice
        for (int q = 0; q < arrivals.length; q++) arrivals[q] = q * 5 + 5;
        Run r = run(arrivals, 5, 0, new PlayoutEngine.Settings(), null, false);
        assertEquals(0, r.stats.concealed + r.stats.silence + r.stats.inserted);
        assertEquals(0, r.stats.lateArrivals);
        assertTrue(r.stats.original > 139900);
    }

    @Test
    public void fiveMillisecondFramesUseTheSameTimeScale() {
        Run five = run(link(120000, 5, 30, 21, 0), 5, 30, new PlayoutEngine.Settings(), null, false);    // 10 minutes
        Run ten = run(link(60000, 10, 30, 21, 0), 10, 30, new PlayoutEngine.Settings(), null, false);
        // edits per minute comparable: a 5 ms stream must not be twice as nervous
        assertTrue("5 ms edits " + five.wholeFrameEdits() + ", 10 ms edits " + ten.wholeFrameEdits(), five.wholeFrameEdits() <= 2 * ten.wholeFrameEdits() + 6);
        assertEquals(0, five.stats.silence);
        assertTrue(Math.abs(five.lastThirdMs - five.firstThirdMs) < 5);
    }

    @Test
    public void everySlotIsCountedExactlyOnce() {
        Run r = run(link(20000, 10, 100, 13, 0.01), 10, 100, new PlayoutEngine.Settings(), null, false);
        assertEquals(r.kinds.size(), r.stats.slots());
        long original = r.kinds.stream().filter(k -> k == PlayoutEngine.Kind.ORIGINAL).count();
        assertEquals(original, r.stats.original);
        long runs = 0;
        for (long c : r.stats.concealmentRuns) runs += c;
        assertTrue(runs > 0 && runs <= r.stats.concealed + r.stats.silence);
        assertEquals(1.0, (double) r.stats.original / r.stats.slots() + r.stats.notOriginalShare(), 1e-9);
    }

    /** The Java engine against the Python reference rule on the same traces (fixtures from tools/make_fixtures.py). */
    @Test
    @SuppressWarnings("unchecked")
    public void agreesWithTheReferenceRule() throws IOException {
        Map<String, Object> doc = Json.object(TestSupport.resource("playout_reference.json"));
        for (Object o : (List<Object>) doc.get("scenarios")) {
            Map<String, Object> sc = (Map<String, Object>) o;
            String name = (String) sc.get("name");
            List<Object> list = (List<Object>) sc.get("arrivals_ms");
            double[] arrivals = new double[list.size()];
            for (int i = 0; i < arrivals.length; i++) arrivals[i] = ((Number) list.get(i)).doubleValue();
            int frameMs = Json.intOf(sc, "frame_ms", 10);
            double ppm = ((Number) sc.get("ppm")).doubleValue();
            Run r = run(arrivals, frameMs, ppm, new PlayoutEngine.Settings(), null, false);
            Map<String, Object> ref = (Map<String, Object>) sc.get("reference");
            double p50 = ((Number) ref.get("delay_p50")).doubleValue(), p99 = ((Number) ref.get("delay_p99")).doubleValue();
            // The two differ in when the first control step runs (the engine waits 1.5 s), so agreement is close, not exact.
            assertEquals(name + " median delay", p50, r.percentile(0.5), 4.0);
            assertEquals(name + " p99 delay", p99, r.percentile(0.99), 12.0);
            long refEdits = Json.intOf(ref, "inserted", 0) + Json.intOf(ref, "dropped", 0);
            assertTrue(name + " whole-frame edits " + r.wholeFrameEdits() + " vs reference " + refEdits, Math.abs(r.wholeFrameEdits() - refEdits) <= 6);
            long refNot = Json.intOf(ref, "plc", 0) + Json.intOf(ref, "silence", 0);
            long not = r.stats.concealed + r.stats.silence;
            assertTrue(name + " concealed+silent " + not + " vs reference " + refNot, Math.abs(not - refNot) <= Math.max(25, refNot / 2));
        }
    }
}
