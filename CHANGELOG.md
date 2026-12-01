# Changelog

## 2026-12-01 · Android speaker diagnostics

- Added a short speaker test through the host's 48 kHz mono media AudioTrack and measured the actual route, media volume and mute, write counts and playback head while the track is playing.
- The diagnostic APK was built locally and checked against the signing certificate of the prior local APK. The on-device test routed to the built-in speaker and the playback head consumed all 36,000 frames. The phone's media volume was zero. Audible playback after adjustment is pending.

## 2026-11-30 · Duplex host research

- **Implemented.** Archived the Android RFCOMM measurement app, the libopus player with adaptive queue and clock correction, the Windows host and TCP endpoint prototypes, and the draft-1 wire specification.
- **Verified on hardware.** The earlier Android app and a PC-based earbud peer ran AAC and the microphone transport concurrently. The newer player was measured over Bluetooth with music paused and recorded input. The longest run with that player was ten minutes.
- **Verified in software.** Preserved the TCP prototype results, software playout simulations, and synthetic concealment data. The common 10, 20 and 40 ms modes passed the independent host checks.
- **Known issues.** The PC-to-Android link had 80–255 ms stalls during some trials. The cause is unresolved. The newer player’s short 5 ms trials had lower median latency and more sensitivity to stalls. Desktop Bluetooth audio and live microphone integration remain unverified.
- **Data.** Preserved numerical aggregates for 15 Phase 4 phone trials, with capture filenames replaced by ordinal trial numbers. Synthetic and replay-simulation results keep their original labels.

[Phase 3 record](research/duplex-arch/results/2026-11-30-phase3.md) · [Phase 4 record](research/duplex-arch/results/2026-11-30-phase4.md) · [Aggregate data](research/duplex-arch/results/phase4-phone-runs.json) · [Handoff](HANDOFF.md)
