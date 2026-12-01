package dev.overtooth.sdk;

/** Delay against steadiness. The earbud decides what it offers; the SDK picks the closest match. */
public enum LatencyMode {
    /** 10 ms frames. The measured default; every Overtooth earbud offers it. */
    BALANCED,
    /** 5 ms low-delay frames where offered: about 10 ms quicker, more sensitive to a busy link. */
    LOW_LATENCY,
    /** 20 ms frames: fewest packets, for a crowded radio. About 10 ms slower. */
    ROBUST
}
