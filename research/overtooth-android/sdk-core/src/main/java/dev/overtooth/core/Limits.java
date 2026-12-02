package dev.overtooth.core;

/**
 * Range checks for settings that NaN must not slip through. A check written {@code x < min || x > max} lets NaN pass,
 * because every comparison with NaN is false (QA-003); these are written the other way round.
 */
public final class Limits {
    /** Longest time any timeout or retry setting may take: one hour. Larger values would overflow nanosecond arithmetic. */
    public static final long MAX_TIME_MS = 3_600_000L;

    private Limits() {
    }

    /**
     * @throws IllegalArgumentException if {@code value} is NaN, infinite or outside {@code min..max}
     */
    public static void range(String name, double value, double min, double max) {
        if (!(value >= min && value <= max)) {
            throw new IllegalArgumentException(name + " must be " + fmt(min) + " to " + fmt(max) + ", not " + value);
        }
    }

    /**
     * @throws IllegalArgumentException if {@code value} is outside {@code min..max}
     */
    public static void range(String name, long value, long min, long max) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(name + " must be " + min + " to " + max + ", not " + value);
        }
    }

    private static String fmt(double d) {
        return d == Math.rint(d) ? Long.toString((long) d) : Double.toString(d);
    }
}
