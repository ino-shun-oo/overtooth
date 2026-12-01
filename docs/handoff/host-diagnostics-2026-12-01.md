> Snapshot of `HANDOFF.md` from the `research/duplex-host` branch at the 1 December 2026 archive. Host diagnostics track. The diagnostic build of the measurement app it describes is on that branch; `main` carries the R&D version of the app. The current entry point is the root [HANDOFF.md](../../HANDOFF.md).

# Overtooth Duplex host handoff

Updated 1 December 2026. Work branch `research/duplex-host`.

1. Saved the Android and desktop host implementations, wire specification, and existing results from the host research workspace.
2. The host can receive and decode Opus, and the Android measurement app can record timing and correct playback for clock drift. The required 10, 20 and 40 ms host modes have interoperability evidence.
3. The earlier host-only real-radio measurements used a PC-based peer with music paused. Desktop Bluetooth output remains unverified.
4. Pi P4.2 and P4.3 passed. The owner heard the live C270 voice from the Android built-in speaker in the final P4.3 trial. In the 60-second P4.4 retest, the Android host received 5,705 consecutive 10 ms Opus frames in one RFCOMM session, with 58 PONGs. During uplink, the Pi's output capture measured separate left and right channels, and the owner confirmed the separation on the wired speakers. The owner also confirmed intelligible speech in the decoded uplink. The initial P4.4 trial observed zero synchronous connection events, Classic SCO commands or SCO data. HCI counts from the 60-second trial are pending.
5. P4.4 passed. In the separate 90-second HCI capture, the owner confirmed separate left and right speaker output through the end of the trial. The capture counted 6,119 ACL data events and zero synchronous connection events, Classic SCO commands or SCO data. The Android run logged an I/O error at 27.83 seconds and received its first audio 18.43 seconds later. The Pi logged one accepted session with 1,378 submitted frames and zero capture, encode or TX queue errors. The Android host received 1,375 consecutive frames. BlueZ reported `ENOTCONN` while handling disconnection near the failed first attempt and again near the trial end. The exact Android exception was unavailable and the cause of the first disconnect remains open.

The diagnostic APK is held in the local Phase 4 build directory. Use `overtooth-android-playout-diagnostics-v2.apk`. It is labeled **OTD Host Diagnostics**, reports version `0.1.1-playout-diag`, matches the original signer, and accepts the `speaker_test` intent flag for direct testing when the button is unavailable. The original host research files and APK remain available to the owner. [Speaker diagnostic procedure](../../research/duplex-arch/README.md#android-speaker-diagnostics)

## Evidence and scope

- **Hardware, Phase 3.** The PC-based peer received AAC while the older Android app received the microphone transport. The longer run reported 179,980 received frames, zero sequence gaps, and zero disconnects. The PC relayed generated or recorded audio.
- **Hardware, Phase 4.** The newer Android player was measured over Bluetooth against the PC peer with music paused. Short 10 ms runs reported medians around 87–89 ms. Short 5 ms low-delay runs reported medians around 75–77 ms for the cited tuning. Those measurements apply to this PC-to-phone setup. The maximum recorded trial length for the updated player was ten minutes.
- **Software.** The Windows host performed a TCP trial. The simulation and PLC evaluations provide separate evidence for buffering and concealment under injected conditions.

The 15 Phase 4 trial summaries include codec configuration, frame counts, delay percentiles, buffer metrics and CPU figures. The trial filenames were replaced by ordinal numbers. [Phase 3 results](../../research/duplex-arch/results/2026-11-30-phase3.md) · [Phase 4 results](../../research/duplex-arch/results/2026-11-30-phase4.md) · [Aggregates](../../research/duplex-arch/results/phase4-phone-runs.json)

## Known issues and pending checks

- The cause of 80–255 ms stalls observed on the PC-to-phone route is unresolved. The minimum output queue and adaptive hold cap reduce specific failure modes. Their effect on listening quality is still unverified.
- Long-duration dropouts, current-player AAC/SBC music concurrency, desktop Bluetooth output and physical Pi duplex are open. The current Pi state is a route wait after an earlier audible trial, with diagnostics and fix application pending.
- The Android host offers measurement setup and a source build. APKs, signing material, platform tools, Opus libraries, raw audio and device captures are stored outside this source snapshot.

For the Pi procedure, use `HANDOFF.md` on the `research/earbud-audio` branch. The host working directory and its local operating notes are retained in the original research workspace. [Host protocol](../../research/duplex-arch/PROTOCOL.md) · [Change history](../../CHANGELOG.md)
