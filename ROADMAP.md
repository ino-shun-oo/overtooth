# Roadmap

Overtooth was archived on 7 December 2026. The sections below record where the research stopped; items under Now, Next and Later were not completed.

## Done

- **Problem confirmed on one headset.** With A2DP and eSCO together on a commercial earbud, music was not heard while eSCO was open (29 November 2026).
- **Overtooth Duplex draft 1.** Opus microphone frames over RFCOMM beside A2DP, interoperable between a Python host, an Android app and a C endpoint in 10, 20 and 40 ms modes.
- **PC earbud role.** Android ↔ PC with AAC or SBC stereo and the microphone channel together; a 30-minute AAC run with no sequence gaps.
- **Raspberry Pi 4 physical duplex (P4.4).** SBC stereo on wired speakers and live USB-microphone uplink at the same time, no SCO/eSCO observed in two HCI captures.
- **Built-in SDK 0.2.0 and Showcase.** Running on a real Android phone against the PC earbud role and the Pi (single runs).

## Now · v0.3 research milestone

1. Verdict measurements with the SDK engine and music playing: AAC and SBC, 10-minute runs, then one hour. Targets: median ≤ 80 ms, P95 ≤ 100 ms, P99 ≤ 120 ms, no drift, unconcealed silence < 0.01 %. Results are reported whether or not they meet the targets.
2. Attribute the 80–255 ms link stalls with the new timing traces (PC role vs Pi).
3. AAC-LC left/right separation on the Pi (P4.5) and the delayed uplink start.
4. SDK: a public way to wait longer for earbuds that ask for approval.

## Next

- Pi long runs (10 minutes, 30 minutes, 3 hours), CPU, temperature and drop rates (P4.6–P4.8).
- Phone power with and without the microphone channel.
- Acoustic end-to-end latency with a clap test and a separate recorder.
- Listening evaluation of concealment and clock correction.
- Phone-to-phone calls with two Showcase phones.
- ESP32-LyraT firmware on the board: wired I2S control, then Android over the air.

## Later

- Protocol draft 2: version negotiation, capability discovery, optional downlink voice.
- SDK preview release under the criteria in [docs/releases.md](docs/releases.md).
- A path to real earbud hardware. This depends on an authorized SDK and recovery procedure from a chip or earbud vendor, which the project does not have.

## Out of scope

- A virtual microphone for existing apps.
- Modifying commercial earbud firmware without the vendor's authorization.
- Rooting or modifying the phone OS.
