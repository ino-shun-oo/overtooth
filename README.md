# Overtooth

*Beyond the limits of Bluetooth.*

[日本語](README.ja.md)

Overtooth is an open research project that investigates the limits of Bluetooth audio and explores new wireless audio architectures. The initial question is whether a Bluetooth Classic headset can play uninterrupted A2DP stereo while its own microphone sends audio over a hands-free voice link.

## Overtooth Duplex · 1 December 2026

| Status | Result |
| --- | --- |
| Implemented | The Raspberry Pi 4 prototype uses BlueZ and private PipeWire for A2DP and a separate ALSA/Opus/RFCOMM uplink. The stereo probe measures channel isolation at the Bluetooth source and the wired-sink monitor. |
| Verified on hardware | P4.4 passed. The same Android phone played SBC stereo on the Pi’s wired speakers and received live C270 microphone audio over RFCOMM. The host received 5,705 consecutive 10 ms Opus frames in the stereo and speech quality run. In a separate concurrent run, the operator confirmed stereo playback and the 90-second HCI capture showed zero SCO/eSCO events. |
| Verified on Windows and in simulation | 19 Linux-backend Python tests passed. A local FFmpeg SBC stereo round trip preserved isolation of the synthetic channels. Earlier virtual trials exercised 10, 20 and 40 ms Opus and separate SBC and AAC-LC sessions. |
| Pending on the Pi | AAC-LC, resource and latency measurements, and longer runs. Audio arrived late during the HCI-monitored run. The connection startup delay needs investigation. |

See the [Phase 4 evidence and diagnostics](research/earbud-audio/linux/PHASE4.md), [handoff](HANDOFF.md), and [changelog](CHANGELOG.md).

## Findings · 29 November 2026

| Evidence | Result |
| --- | --- |
| Windows 11 baseline | One listener reported that the alternating left and right tones became mono when the microphone opened. Windows reported 2 channels at 48 kHz throughout. The over-the-air codec was unmeasured. [Baseline record](research/a2dp-mic/results/2026-11-29-windows-baseline.md) |
| Direct host experiment | With Redmi Buds 6 Lite, the Bumble host kept delivering A2DP packets while an eSCO link was open. The CVSD trials captured microphone audio. The listener heard no A2DP stereo across five tested conditions, and stereo returned after eSCO closed. The mSBC trial recorded undecoded voice-link bytes. [Experiment record](research/a2dp-mic/results/2026-11-29-policy-free-host.md) |
| Failed approaches | The initial WinUSB attempt timed out. In later trials, periodic eSCO cycling produced audible dropouts, and the evaluated mono fill sounded worse. One legacy SCO run failed to restore playback before the tool exited unexpectedly. [WinUSB record](research/a2dp-mic/results/2026-11-29-stage0-winusb.md) · [Experiment record](research/a2dp-mic/results/2026-11-29-policy-free-host.md) |
| Source inspection and open questions | AOSP source inspection identified host-side switching paths. Device traces for the Android build are pending. The eSCO results support an earbud-side output-selection hypothesis for the tested setup. The internal cause, behavior on other headsets, and repeatability are open. [Observations](research/a2dp-mic/docs/observations.md) · [Experiment record](research/a2dp-mic/results/2026-11-29-policy-free-host.md) |

The milestone of audible stereo and live microphone capture at the same time remains open. The listening results come from one headset and one listener, generally one run per condition.

## Research and reproduction

- [A2DP and microphone research](research/a2dp-mic/README.md) links to the experiment plan, hypotheses, prior art, dated results, and tools. Dated results supersede earlier planning notes where the records differ.
- [Reproduction guide](docs/REPRODUCIBILITY.md) covers the hardware-free check and the limits of the hardware record.
- [Research inventory](docs/RESEARCH_INVENTORY.md) describes the primary experiments and the earlier exploratory work.

See the [roadmap](ROADMAP.md), [contribution guide](CONTRIBUTING.md), [security policy](SECURITY.md), and [third-party license review](docs/DEPENDENCIES.md). Original Overtooth code and documentation are licensed under the [Apache License 2.0](LICENSE).
