# Changelog

## 2026-12-01 · P4.2 stereo investigation

- P4.2 passed. The Pi played Android music over SBC after the A2DP route fix. The operator heard the channel-isolated WAV from the corresponding wired speakers. The cause of the earlier result with a left-only video remains open.
- Added a channel-isolated WAV generator and a diagnostic for SBC mode, FL/FR links, overlapping sink inputs and PCM tone separation. The Pi’s Headphones monitor preserved isolation over a verified 17.96-second capture. The upstream tap returned zero samples. Updated the diagnostic to use each node’s native rate and show failed tap links.
- P4.3 passed. The operator heard live C270 microphone audio from the Android speaker. The host received 2,453 consecutive 10 ms Opus frames in one RFCOMM session.
- P4.4 passed. Concurrent SBC stereo playback and the live C270 uplink worked with the same Android phone. The host received 5,705 consecutive Opus frames in the audio quality run. In the HCI-monitored run, the operator confirmed stereo playback through the end of the trial, the host received 1,375 consecutive frames, and SCO/eSCO-related counters were zero. The uplink began late in that run.

[Measurement record](research/earbud-audio/linux/PHASE4.md) · [Stereo test procedure](research/earbud-audio/linux/README.md)

## 2026-11-30 · Embedded and Raspberry Pi research

- **Implemented.** Added the portable audio and Duplex core, LyraT firmware, and Raspberry Pi 4 Linux backend. The Pi backend includes an A2DP Sink, separate ALSA microphone capture, Opus encoding, and authenticated RFCOMM.
- **Implemented.** Added private PipeWire inspection, user-local service logs, and a redacted BlueZ, PipeWire and ALSA diagnostic. The routing correction requests an explicit A2DP source node and detects replacement nodes after reconnect.
- **Verified on hardware.** P4.1 completed the native Pi build. An initial P4.2 Android-to-Pi listening trial produced music. A later trial stayed silent with the media service waiting for a route.
- **Verified on Windows or in simulation.** The 15 Linux-backend Python tests passed. Independent host and virtual Bluetooth checks covered 10, 20 and 40 ms Opus and SBC/AAC-LC. Phase 3 preserves synthetic stress counts and ESP32 firmware size data.
- **Open.** The Pi has yet to run the pre-fix diagnostic or receive the routing correction. Playback recovery, left/right separation, real-microphone uplink, physical duplex and latency are pending. P4.3 and later phases are on hold.

[Embedded results](research/earbud-audio/RESULTS.md) · [Phase 3 data](research/earbud-audio/duplex/PHASE3.md) · [Phase 4 data and observations](research/earbud-audio/linux/PHASE4.md) · [Handoff](HANDOFF.md)
