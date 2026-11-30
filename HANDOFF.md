# Overtooth Duplex host handoff

Updated 30 November 2026. Work branch `research/duplex-host`.

1. Saved the Android and desktop host implementations, wire specification, and existing results from the host research workspace.
2. The host can receive and decode Opus, and the Android measurement app can record timing and correct playback for clock drift. The required 10, 20 and 40 ms host modes have interoperability evidence.
3. The Phase 4 real-radio measurements used a PC-based peer with music paused. Pi playback recovery, Pi microphone capture, concurrent music using the new player, and desktop Bluetooth output remain unverified.
4. The next integration session begins with **P4.2 pre-fix diagnostics on the Raspberry Pi** in the embedded worktree. Keep P4.3 and later trials on hold.

## Evidence and scope

- **Hardware, Phase 3.** The PC-based peer received AAC while the older Android app received the microphone transport. The longer run reported 179,980 received frames, zero sequence gaps, and zero disconnects. The PC relayed generated or recorded audio.
- **Hardware, Phase 4.** The newer Android player was measured over Bluetooth against the PC peer with music paused. Short 10 ms runs reported medians around 87–89 ms. Short 5 ms low-delay runs reported medians around 75–77 ms for the cited tuning. Those measurements apply to this PC-to-phone setup. The maximum recorded trial length for the updated player was ten minutes.
- **Software.** The Windows host performed a TCP trial. The simulation and PLC evaluations provide separate evidence for buffering and concealment under injected conditions.

The 15 Phase 4 trial summaries include codec configuration, frame counts, delay percentiles, buffer metrics and CPU figures. The trial filenames were replaced by ordinal numbers. [Phase 3 results](research/duplex-arch/results/2026-11-30-phase3.md) · [Phase 4 results](research/duplex-arch/results/2026-11-30-phase4.md) · [Aggregates](research/duplex-arch/results/phase4-phone-runs.json)

## Known issues and pending checks

- The cause of 80–255 ms stalls observed on the PC-to-phone route is unresolved. The minimum output queue and adaptive hold cap reduce specific failure modes. Their effect on listening quality is still unverified.
- Long-duration dropouts, current-player AAC/SBC music concurrency, desktop Bluetooth output and physical Pi duplex are open. The current Pi state is a route wait after an earlier audible trial, with diagnostics and fix application pending.
- The Android host offers measurement setup and a source build. APKs, signing material, platform tools, Opus libraries, raw audio and device captures are stored outside this source snapshot.

For the Pi procedure, use `HANDOFF.md` on the `research/earbud-audio` branch. The host working directory and its local operating notes are retained in the original research workspace. [Host protocol](research/duplex-arch/PROTOCOL.md) · [Change history](CHANGELOG.md)
