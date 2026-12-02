package dev.overtooth.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Range checks that NaN, infinities and overflowing values must not pass (QA-003, QA-004 and the same kind). */
public class SettingsValidationTest {

    @Test
    public void defaultsPass() {
        new PlayoutEngine.Settings().validate();
        new DuplexSession.Options().validate();
    }

    @Test
    public void nanAndInfinityAreRefusedForEveryPlayoutNumber() {
        String[] fields = {"initialHoldMs", "percentile", "safetyMs", "capMs", "concealLimitMs", "windowMs"};
        double[] bad = {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY};
        for (String f : fields) {
            for (double v : bad) {
                PlayoutEngine.Settings s = new PlayoutEngine.Settings();
                set(s, f, v);
                IllegalArgumentException e = assertThrows(f + "=" + v, IllegalArgumentException.class, s::validate);
                assertTrue(e.getMessage(), e.getMessage().startsWith(f));
            }
        }
    }

    @Test
    public void theEngineRefusesANanHoldInsteadOfStoppingItsClock() {
        PlayoutEngine.Settings s = new PlayoutEngine.Settings();
        s.capMs = Double.NaN;                                // QA-003: the playout clock stood still
        assertThrows(IllegalArgumentException.class, () -> new PlayoutEngine(s, null));
        PlayoutEngine.Settings p = new PlayoutEngine.Settings();
        p.percentile = Double.NaN;                           // QA-003: 44 % of the slots concealed
        assertThrows(IllegalArgumentException.class, () -> new PlayoutEngine(p, null));
    }

    @Test
    public void sessionTimesCannotOverflowNanoseconds() {
        DuplexSession.Options o = new DuplexSession.Options();
        o.connectTimeoutMs = Long.MAX_VALUE;
        assertThrows(IllegalArgumentException.class, o::validate);
        DuplexSession.Options n = new DuplexSession.Options();
        n.silenceTimeoutMs = -1;
        assertThrows(IllegalArgumentException.class, n::validate);
        DuplexSession.Options r = new DuplexSession.Options();
        r.outputRate = 44100;
        assertThrows(IllegalArgumentException.class, r::validate);
        DuplexSession.Options p = new DuplexSession.Options();
        p.playout.capMs = Double.NaN;
        assertThrows(IllegalArgumentException.class, p::validate);
    }

    @Test
    public void streamReadChecksItsArgumentsEvenWhenEmpty() throws InterruptedException {
        PcmStream s = new PcmStream(1600);
        assertThrows(NullPointerException.class, () -> s.read(null, 0, 10, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> s.read(new short[10], -1, 5, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> s.read(new short[10], 0, -1, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> s.read(new short[10], 6, 5, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> s.read(new short[10], Integer.MAX_VALUE, 2, 0));
        assertEquals(0, s.read(new short[10], 0, 0, 1000));  // nothing asked: no wait
        assertEquals(0, s.read(new short[10], 0, 10, -5));   // negative wait: at once
    }

    @Test
    public void aHugeTimeoutWaitsInsteadOfOverflowing() throws Exception {
        PcmStream s = new PcmStream(1600);
        int[] got = {-2};
        Thread reader = new Thread(() -> {
            try {
                got[0] = s.read(new short[160], 0, 160, Long.MAX_VALUE);
            } catch (InterruptedException ignored) {
                // not expected
            }
        });
        reader.start();
        Thread.sleep(200);
        assertTrue("before 0.4.3 the deadline overflowed and read returned 0 at once", reader.isAlive());
        MicFrame frame = new MicFrame();
        frame.sampleRate = 16000;
        s.onPcm(new short[160], 160, frame);
        reader.join(2000);
        assertEquals(160, got[0]);
    }

    private static void set(PlayoutEngine.Settings s, String field, double v) {
        try {
            PlayoutEngine.Settings.class.getField(field).setDouble(s, v);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
