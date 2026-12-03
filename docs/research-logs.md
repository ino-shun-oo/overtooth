# Research logs

The dated records are the primary evidence. They are kept as written, mostly in Japanese, including failed and interrupted runs. When a later record corrects an earlier one, the later record says so; the earlier text is not rewritten.

## Timeline

| Date | Track | Record | Summary |
| --- | --- | --- | --- |
| 2026-11-29 | A2DP and microphone | [Windows baseline](../research/a2dp-mic/results/2026-11-29-windows-baseline.md) | Opening the headset microphone made stereo tones sound mono to one listener |
| 2026-11-29 | A2DP and microphone | [WinUSB setup](../research/a2dp-mic/results/2026-11-29-stage0-winusb.md) | First direct-host attempt failed; how it was made to work |
| 2026-11-29 | A2DP and microphone | [Policy-free host](../research/a2dp-mic/results/2026-11-29-policy-free-host.md) | A2DP and eSCO together on a commercial earbud: data flowed, music was not heard while eSCO was open |
| 2026-11-29 | Host | [Duplex draft 0](../research/duplex-arch/results/2026-11-29-otd-draft0.md) | Protocol idea, simulations, airtime estimate, L2CAP echo on a real earbud |
| 2026-11-30 | Host | [PC as the earbud](../research/duplex-arch/results/2026-11-30-pc-as-earbud.md) | First Android ↔ PC runs with A2DP and RFCOMM together |
| 2026-11-30 | Host | [Phase 3](../research/duplex-arch/results/2026-11-30-phase3.md) | AAC, 30-minute run, adaptive buffer, interoperability with the C endpoint |
| 2026-11-30 | Host | [Phase 4](../research/duplex-arch/results/2026-11-30-phase4.md) | Clock-drift correction, concealment, new engine, 5 ms and 10 ms modes |
| 2026-11-30 | Embedded | [Overnight research](../research/earbud-audio/RESULTS.md) | Portable resampler, HAL, profiles, ESP32 emulator benchmarks |
| 2026-11-30 | Embedded | [Duplex Phase 3](../research/earbud-audio/duplex/PHASE3.md) | C endpoint, LyraT firmware build, virtual interoperability |
| 2026-11-30 → 12-01 | Raspberry Pi | [Phase 4](../research/earbud-audio/linux/PHASE4.md) | P4.1–P4.4 passed with SBC; AAC-LC on hold |
| 2026-12-01 | Host and SDK | [Phase 5](../research/duplex-arch/results/2026-12-01-phase5.md) | Built-in SDK, Showcase, verdict protocol, stall analysis |
| 2026-12-01 | Host and SDK | [Phase 6](../research/duplex-arch/results/2026-12-01-phase6.md) | SDK 0.2.0, Showcase v2, emulator call tests, device test plan |
| 2026-12-01 | Host and SDK | [Phase 7](../research/duplex-arch/results/2026-12-01-phase7.md) | SDK and Showcase on a real phone with the PC earbud role and the Pi |
| 2026-12-02 | Host and SDK | [Phase 8](../research/duplex-arch/results/2026-12-02-phase8.md) | SDK 0.3.0, Showcase status/help/TalkBack/tablet, stall attribution on real data, clock drift, Pi test plan |
| 2026-12-02 | Host and SDK | [Phase 9](../research/duplex-arch/results/2026-12-02-phase9.md) | SDK 0.3.1 release quality, stall census of 11-30, 5 vs 10 ms, drift and outage simulations, soak test, measurement reports |
| 2026-12-02 | Host and SDK | [Phase 10](../research/duplex-arch/results/2026-12-02-phase10.md) | Microphone start/stop misses: cause (ACTIVE before sound) and fix, SDK 0.3.2 |
| 2026-12-03 | Host and SDK | [Software day log](../research/duplex-arch/results/2026-12-03-software.md) | SDK 0.4.1–0.4.6 (codec bounds, ACTIVE order, option checks, microphone-switch fixes), silence-timeout comparison, speexdsp noise suppression and echo cancellation trial |

Raw logs, captures and recordings are not published. Aggregates that the records cite are in `research/duplex-arch/results/*.json`.

## Plans and notes

- A2DP and microphone: [README](../research/a2dp-mic/README.md), [experiments](../research/a2dp-mic/docs/experiments.md), [hypotheses](../research/a2dp-mic/docs/hypotheses.md), [observations](../research/a2dp-mic/docs/observations.md), [prior art](../research/a2dp-mic/docs/prior-art.md)
- Host: [README](../research/duplex-arch/README.md), [next steps](../research/duplex-arch/NEXT.md), [device test plan](../research/duplex-arch/DEVICE_TEST_PLAN.md), [firmware requirements](../research/duplex-arch/FIRMWARE_REQUIREMENTS.md), [existing apps](../research/duplex-arch/EXISTING_APPS.md)
- Embedded: [README](../research/earbud-audio/README.md), [architecture](../research/earbud-audio/ARCHITECTURE.md), [SDK integration](../research/earbud-audio/SDK_INTEGRATION.md), [next trial](../research/earbud-audio/NEXT_TRIAL.md)
- Handoffs: [docs/handoff](handoff/)

## Articles

Development notes in Japanese:

- Qiita #1 · [BluetoothイヤホンでA2DPとeSCOを同時に動かしてみた](https://qiita.com/ino_shun/items/3937aab26d955e3a484b)
- Qiita #2 · [A2DPを止めずに、マイク音声をRFCOMMで返してみた](https://qiita.com/ino_shun/items/2689b63ce5180ef42af4)

The articles summarize the records above; where they differ, the records win.
