# Benchmarks

Measured numbers with their conditions. Each row is from the linked record. Unless a row says otherwise, it is one run, on one phone, and is not a guarantee for other setups. The measured intervals differ between rows, so compare rows only when the "Measures" column matches.

## Microphone latency

| Setup | Measures | Result | Record |
| --- | --- | --- | --- |
| PC earbud role → measurement app, 10 ms, music paused, new engine (2 runs × 60 s) | Earbud sample time to phone speaker output, estimated | Median 86.7–87.5 ms, P95 90.5–92.1 ms | [Phase 4](../research/duplex-arch/results/2026-11-30-phase4.md) |
| Same, 5 ms low-delay, 3 min | Same | Median 77.0 ms, P95 104.5 ms, P99 106.7 ms; one 255 ms stall | [Phase 4](../research/duplex-arch/results/2026-11-30-phase4.md) |
| Same, 10 ms, 3 min | Same | Median 88.6 ms, P95 92.0 ms, P99 93.2 ms | [Phase 4](../research/duplex-arch/results/2026-11-30-phase4.md) |
| PC earbud role → measurement app, AAC music, 30 min, old engine | Same | Median 95.9 ms, P95 105.1 ms | [Phase 3](../research/duplex-arch/results/2026-11-30-phase3.md) |
| Raspberry Pi C270 → measurement app, mic only, 30 s | Capture time to phone output, estimated | Median 77.5 ms, P95 88.7 ms | [Pi Phase 4](../research/earbud-audio/linux/PHASE4.md) |
| PC earbud role → Showcase (SDK), AAC music | Earbud capture to delivery in the app (no output device) | Median 61 ms, P95 62 ms | [Phase 7](../research/duplex-arch/results/2026-12-01-phase7.md) |
| Raspberry Pi → Showcase (SDK), SBC music | Same | 35–46 ms | [Phase 7](../research/duplex-arch/results/2026-12-01-phase7.md) |

No acoustic end-to-end measurement has been made yet. The fixed verdict protocol (10-minute runs and a one-hour run with music) is written but has not been run.

## Delivery

| Setup | Result | Record |
| --- | --- | --- |
| PC earbud role, AAC music, 10 ms, 30 min | 179,980 frames, 0 sequence gaps, 0 disconnects; 152 playout slots filled by concealment or silence | [Phase 3](../research/duplex-arch/results/2026-11-30-phase3.md) |
| Raspberry Pi, SBC music, 10 ms, 60 s | 5,705 frames, 0 sequence gaps, 0 reordering | [Pi Phase 4](../research/earbud-audio/linux/PHASE4.md) |
| Raspberry Pi via Showcase to a PC over Wi-Fi, 34 s call | 1,700 packets each way, 0 gaps | [Phase 7](../research/duplex-arch/results/2026-12-01-phase7.md) |

## Phone CPU

| Engine | App CPU time per elapsed time (one core = 100 %) | Record |
| --- | --- | --- |
| MediaCodec decoder (old) | 41.6–42.1 % | [Phase 4](../research/duplex-arch/results/2026-11-30-phase4.md) |
| libopus with the new playout rules | 8.7–9.6 % | [Phase 4](../research/duplex-arch/results/2026-11-30-phase4.md) |

Decoder and playout control changed together, so the share of each is unknown. Whole-device power has not been measured.

## Fallback

| Event | Time | Record |
| --- | --- | --- |
| Earbud role stops → SDK on the phone microphone | 13 s | [Phase 7](../research/duplex-arch/results/2026-12-01-phase7.md) |
| Earbud role returns → SDK back on the earbud | 19 s | [Phase 7](../research/duplex-arch/results/2026-12-01-phase7.md) |
