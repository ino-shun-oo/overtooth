# Changelog

All notable changes, newest first. Each entry separates what was implemented from what was verified, and where. Earlier entries were written on the research branches and are kept as they were, with links adjusted.

## 2026-12-01 · Consolidated main

- **Repository.** `main` now carries all research tracks in one tree: the A2DP/eSCO study, the host research (`research/duplex-arch`), the embedded and Raspberry Pi work (`research/earbud-audio`) and the Android SDK and Showcase (`research/overtooth-android`). The research branches remain.
- **Documentation.** New English and Japanese README, a maintained `docs/` set (getting started, architecture, protocol, SDK, Showcase, Raspberry Pi, benchmarks, compatibility, known issues, troubleshooting, research logs, releases), and a root handoff index. Brand assets in `docs/assets/brand`.
- **Project management.** Issue forms for bugs, features, experiments and device reports; updated pull request template, contributing guide, roadmap and release policy.
- **CI.** Checks now also run the Pi backend unit tests, the host self-tests, the embedded C checks, the SDK core tests on the JVM and a documentation link check. Hardware tests stay out of CI.
- **Privacy audit.** `scripts/check_public_tree.py` covers the Android and Kotlin file types and accepts binary files only when listed in `scripts/reviewed_binaries.txt`.

## 2026-12-01 · Host, SDK and Showcase

- **Implemented.** Overtooth Built-in SDK 0.2.0 for Android (session, playout engine, fallback to the phone microphone, public API check, Maven-layout distribution), the `sample-minimal` app and the Showcase reference app.
- **Verified on hardware.** On one Android 16 phone, the Showcase connected through the SDK to the PC earbud role and to the Raspberry Pi 4 (SBC). Music and the earbud microphone ran together, fallback took 13 s and return 19 s, and Wi-Fi calls to a PC had no packet gaps. Single runs; stereo confirmed by ear. Fixes found on the device: a hanging connect is cancelled at the deadline, every attempt gets at least 6 s, music pauses when the headset goes away.
- **Verified on emulator.** Layout in both themes and languages, large text, small screens, the release build, and calls with a PC peer under loss, jitter and outages.
- **Verified in software.** 62 JVM tests (SDK core 49 after the Phase 7 fix, Showcase 13; Phase 6 recorded 61); stall census and replay of earlier arrival traces.
- **Not run.** The fixed verdict measurements (AAC/SBC 10-minute runs and one hour) are prepared but not run.

[Phase 5](research/duplex-arch/results/2026-12-01-phase5.md) · [Phase 6](research/duplex-arch/results/2026-12-01-phase6.md) · [Phase 7](research/duplex-arch/results/2026-12-01-phase7.md) · [SDK changelog](research/overtooth-android/CHANGELOG.md)

## 2026-12-01 · P4.2 stereo investigation · embedded branch

- P4.2 passed. The Pi played Android music over SBC after the A2DP route fix. The operator heard the channel-isolated WAV from the corresponding wired speakers. The cause of the earlier result with a left-only video remains open.
- Added a channel-isolated WAV generator and a diagnostic for SBC mode, FL/FR links, overlapping sink inputs and PCM tone separation. The Pi’s Headphones monitor preserved isolation over a verified 17.96-second capture. The upstream tap returned zero samples. Updated the diagnostic to use each node’s native rate and show failed tap links.
- P4.3 passed. The operator heard live C270 microphone audio from the Android speaker. The host received 2,453 consecutive 10 ms Opus frames in one RFCOMM session.
- P4.4 passed. Concurrent SBC stereo playback and the live C270 uplink worked with the same Android phone. The host received 5,705 consecutive Opus frames in the audio quality run. In the HCI-monitored run, the operator confirmed stereo playback through the end of the trial, the host received 1,375 consecutive frames, and SCO/eSCO-related counters were zero. The uplink began late in that run.

[Measurement record](research/earbud-audio/linux/PHASE4.md) · [Stereo test procedure](research/earbud-audio/linux/README.md)

## 2026-11-30 · Embedded and Raspberry Pi research · embedded branch

- **Implemented.** Added the portable audio and Duplex core, LyraT firmware, and Raspberry Pi 4 Linux backend. The Pi backend includes an A2DP Sink, separate ALSA microphone capture, Opus encoding, and authenticated RFCOMM.
- **Implemented.** Added private PipeWire inspection, user-local service logs, and a redacted BlueZ, PipeWire and ALSA diagnostic. The routing correction requests an explicit A2DP source node and detects replacement nodes after reconnect.
- **Verified on hardware.** P4.1 completed the native Pi build. An initial P4.2 Android-to-Pi listening trial produced music. A later trial stayed silent with the media service waiting for a route.
- **Verified on Windows or in simulation.** The 15 Linux-backend Python tests passed. Independent host and virtual Bluetooth checks covered 10, 20 and 40 ms Opus and SBC/AAC-LC. Phase 3 preserves synthetic stress counts and ESP32 firmware size data.
- **Open.** The Pi has yet to run the pre-fix diagnostic or receive the routing correction. Playback recovery, left/right separation, real-microphone uplink, physical duplex and latency are pending. P4.3 and later phases are on hold.

[Embedded results](research/earbud-audio/RESULTS.md) · [Phase 3 data](research/earbud-audio/duplex/PHASE3.md) · [Phase 4 data and observations](research/earbud-audio/linux/PHASE4.md) · [Handoff](docs/handoff/embedded-2026-12-01.md)

## 2026-12-01 · Android speaker diagnostics · host branch

- Added a short speaker test through the host's 48 kHz mono media AudioTrack and measured the actual route, media volume and mute, write counts and playback head while the track is playing.
- The diagnostic APK was built locally and checked against the signing certificate of the prior local APK. The on-device test routed to the built-in speaker and the playback head consumed all 36,000 frames. The phone's media volume was zero. Audible playback after adjustment is pending.

## 2026-11-30 · Duplex host research · host branch

- **Implemented.** Archived the Android RFCOMM measurement app, the libopus player with adaptive queue and clock correction, the Windows host and TCP endpoint prototypes, and the draft-1 wire specification.
- **Verified on hardware.** The earlier Android app and a PC-based earbud peer ran AAC and the microphone transport concurrently. The newer player was measured over Bluetooth with music paused and recorded input. The longest run with that player was ten minutes.
- **Verified in software.** Preserved the TCP prototype results, software playout simulations, and synthetic concealment data. The common 10, 20 and 40 ms modes passed the independent host checks.
- **Known issues.** The PC-to-Android link had 80–255 ms stalls during some trials. The cause is unresolved. The newer player’s short 5 ms trials had lower median latency and more sensitivity to stalls. Desktop Bluetooth audio and live microphone integration remain unverified.
- **Data.** Preserved numerical aggregates for 15 Phase 4 phone trials, with capture filenames replaced by ordinal trial numbers. Synthetic and replay-simulation results keep their original labels.

[Phase 3 record](research/duplex-arch/results/2026-11-30-phase3.md) · [Phase 4 record](research/duplex-arch/results/2026-11-30-phase4.md) · [Aggregate data](research/duplex-arch/results/phase4-phone-runs.json) · [Handoff](docs/handoff/host-diagnostics-2026-12-01.md)
