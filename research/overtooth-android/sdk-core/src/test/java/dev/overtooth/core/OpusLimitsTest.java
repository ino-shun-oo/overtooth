package dev.overtooth.core;

import static org.junit.Assert.assertThrows;

import org.junit.Test;

/** The argument checks in front of the native codec (QA-001). Run on the JVM: no native code involved. */
public class OpusLimitsTest {

    @Test
    public void theTwoCasesQaReportedAreRefused() {
        // decode(<20 ms packet>, new short[160], 320): 320 samples into a 160-sample array
        assertThrows(IllegalArgumentException.class, () -> OpusLimits.checkDecode(16000, new byte[30], new short[160], 320));
        // encode(new short[80], 160): 160 samples read from an 80-sample array
        assertThrows(IllegalArgumentException.class, () -> OpusLimits.checkEncode(16000, new short[80], 160));
    }

    @Test
    public void nullArraysThrowInJava() {
        assertThrows(NullPointerException.class, () -> OpusLimits.checkDecode(16000, null, null, 160));
        assertThrows(NullPointerException.class, () -> OpusLimits.checkEncode(16000, null, 160));
    }

    @Test
    public void legalCallsPass() {
        for (int rate : new int[]{8000, 12000, 16000, 24000, 48000}) {
            OpusLimits.checkRate(rate);
            int quarter = rate / 400;
            for (int k : new int[]{1, 2, 4, 8, 16, 24}) OpusLimits.checkEncode(rate, new short[k * quarter], k * quarter);
            for (int k = 1; k <= 48; k++) OpusLimits.checkDecode(rate, new byte[100], new short[k * quarter], k * quarter);
            OpusLimits.checkDecode(rate, null, new short[4 * quarter], 4 * quarter);        // concealment
            OpusLimits.checkDecode(rate, new byte[30], new short[10_000], 4 * quarter);    // a larger array is fine
        }
        OpusLimits.checkBitrate(500);
        OpusLimits.checkBitrate(512_000);
        OpusLimits.checkDecode(16000, new byte[OpusLimits.MAX_PACKET_BYTES], new short[320], 320);
    }

    @Test
    public void outOfRangeAndOverflowingValuesAreRefused() {
        int[] bad = {0, -1, -160, Integer.MIN_VALUE, Integer.MAX_VALUE, 161, 1919, 5761, 1 << 20};
        for (int samples : bad) {
            assertThrows("encode " + samples, IllegalArgumentException.class, () -> OpusLimits.checkEncode(16000, new short[2000], samples));
            assertThrows("decode " + samples, IllegalArgumentException.class, () -> OpusLimits.checkDecode(16000, null, new short[6000], samples));
        }
        assertThrows(IllegalArgumentException.class, () -> OpusLimits.checkEncode(16000, new short[3000], 1920 + 40)); // not a frame
        assertThrows(IllegalArgumentException.class, () -> OpusLimits.checkEncode(16000, new short[3000], 1920 * 2));  // 120 ms: decode only
        assertThrows(IllegalArgumentException.class, () -> OpusLimits.checkDecode(16000, new byte[OpusLimits.MAX_PACKET_BYTES + 1], new short[320], 320));
        for (int rate : new int[]{0, -16000, 44100, 96000, Integer.MAX_VALUE}) {
            assertThrows("rate " + rate, IllegalArgumentException.class, () -> OpusLimits.checkRate(rate));
        }
        for (int bitrate : new int[]{0, 499, 512_001, -1, Integer.MAX_VALUE}) {
            assertThrows("bitrate " + bitrate, IllegalArgumentException.class, () -> OpusLimits.checkBitrate(bitrate));
        }
    }
}
