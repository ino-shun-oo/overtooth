# Overtooth Duplex host

The host receives mono Opus over Bluetooth Classic RFCOMM while the downlink uses A2DP. This snapshot records the Android measurement app and desktop prototypes as of 30 November 2026.

| Component | Evidence |
| --- | --- |
| Android app and native Opus playback | Real Bluetooth measurements against a PC peer. The Phase 4 runs used recorded input with music paused. |
| Host protocol and PC-based peer | Radio and software interoperability checks cover the required 10, 20 and 40 ms modes, with the embedded implementation relayed through the PC for the hardware trial. |
| Desktop client and TCP endpoint | Verified over TCP. Desktop Bluetooth playback remains unverified. |
| Playout and concealment evaluation | Simulated or synthetic results for drift, buffering and dropped frames. |

Source tools use local installations of Bumble, PyAV, NumPy, Android SDK/NDK, and Opus as applicable. The Android build helper expects a Windows development setup with local SDK tools and a locally built arm64 Opus archive. The hardware automation helpers use a local ADB path. Packaged dependencies and signing keys are kept outside Git.

### Android speaker diagnostics

The diagnostic build adds a **Test Android speaker** button. It sends a short test tone through the same 48 kHz mono media AudioTrack used by the default host player. The test reports the device type Android actually routed to, the preferred device request, media volume and mute, accepted frames, the playback head and write errors. The button works independently of a Bluetooth microphone test.

The diagnostic build is labeled **OTD Host Diagnostics** and reports version `0.1.1-playout-diag`. To start the speaker test directly, run `adb shell am start -S -W -n dev.overtooth.otdhost/.Main --ez speaker_test true`. The app prints a `speaker test:` line when the probe finishes.

For RFCOMM playback, the same output data appears in the run JSON under `player[].audio_output` and in the app's **audio output** line. The older `output_route` field continues to describe the device preference. Route types are numeric and the new output data omits product names and Bluetooth addresses. [Android AudioRouting](https://developer.android.com/reference/android/media/AudioRouting)

### Results and trial data

- Earlier PC-peer experiments and Phase 3 measurements cover A2DP reception, RFCOMM audio, and the Android rig. [PC peer record](results/2026-11-30-pc-as-earbud.md) · [Phase 3](results/2026-11-30-phase3.md)
- Phase 4 distinguishes new physical-radio measurements from TCP, offline and simulated results. [Phase 4](results/2026-11-30-phase4.md) · [15 radio trial aggregates](results/phase4-phone-runs.json)
- The simulation data cover two frame sizes, a one-hour playout model, and an offline packet-loss concealment evaluation. [10 ms](results/sim-matrix-10ms.json) · [20 ms](results/sim-matrix-20ms.json) · [Playout](results/sim-playout-1h.json) · [Concealment](results/plc-eval-synthetic.json)

[Wire specification](PROTOCOL.md) · [Handoff](../../HANDOFF.md)
