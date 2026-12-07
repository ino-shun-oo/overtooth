<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/brand/banner-dark.png">
    <img alt="Overtooth — stereo music and a live microphone over one Bluetooth Classic link" src="docs/assets/brand/banner-light.png" width="100%">
  </picture>
</p>

<p align="center">
  <a href="https://github.com/ino-shun-oo/overtooth/actions/workflows/checks.yml"><img alt="Checks" src="https://github.com/ino-shun-oo/overtooth/actions/workflows/checks.yml/badge.svg?branch=main"></a>
  <a href="LICENSE"><img alt="License: Apache-2.0" src="https://img.shields.io/badge/license-Apache--2.0-0B9E86"></a>
  <img alt="Stage: archived" src="https://img.shields.io/badge/stage-archived-8A8F98">
</p>

<p align="center"><a href="README.ja.md">日本語</a> · <a href="docs/getting-started.md">Getting started</a> · <a href="docs/README.md">Documentation</a> · <a href="ROADMAP.md">Roadmap</a></p>

Overtooth is an open research project on Bluetooth Classic audio. It asks whether an earbud can keep playing **stereo music while its own microphone is in use**, and builds the protocol, Android SDK and reference hardware to test the answer.

> [!IMPORTANT]
> Overtooth is research software, not a consumer product. No commercial earbud runs Overtooth today. Every result below is stated with the setup it was measured on.

> [!NOTE]
> **Archived on 7 December 2026.** Overtooth is no longer developed. The repository stays readable as a research record.
>
> **Where it ended.** The Overtooth Duplex approach worked on reference hardware: a Raspberry Pi 4 and a PC in the earbud role kept A2DP stereo playing while returning the microphone as Opus over RFCOMM (see [Status](#status--1-december-2026)). That approach needs Overtooth support on the earbud, and no commercial earbud has it.
>
> On unmodified commercial earbuds, the standard Bluetooth Classic profiles offer either A2DP stereo without a microphone or HFP with a mono call stream. With the phone and earbuds we tested, we found no way to get both at once from the phone side alone. LE Audio, which can carry both, was not available on that phone and earbud pair.
>
> The open items in the [Roadmap](ROADMAP.md) and the open issues were not completed. The code, records and SDK remain available under the Apache License 2.0.

## The problem

With today's Bluetooth headsets, opening the microphone usually switches the audio to the Hands-Free Profile (HFP). Music then drops from A2DP stereo to a mono, narrow-band call stream. In the first experiment with a commercial earbud, A2DP data kept flowing while an eSCO voice link was open, but the listener heard no music until eSCO closed. ([record](research/a2dp-mic/results/2026-11-29-policy-free-host.md))

## The approach

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/assets/brand/approach-dark.png">
  <img alt="Conventional Bluetooth switches to a mono HFP call stream when the microphone opens. Overtooth Duplex keeps A2DP stereo and returns the microphone as Opus over RFCOMM on the same connection." src="docs/assets/brand/approach-light.png" width="100%">
</picture>

| | Conventional headset audio | Overtooth |
| --- | --- | --- |
| Music while the mic is on | Switches to the HFP call stream (mono, 8 or 16 kHz) | Stays on A2DP (SBC or AAC) in stereo |
| Microphone path | SCO/eSCO synchronous link | Opus frames over RFCOMM on the same ACL link, no SCO/eSCO |
| Who reads the microphone | The operating system's call path | An app that embeds the Overtooth SDK |

- **Overtooth Duplex** is the wire protocol: HELLO/START/PING/STOP control and 10, 20 or 40 ms Opus frames with sequence numbers and capture timestamps. [Protocol](docs/protocol.md)
- **Overtooth Built-in** is the integration model: an app embeds the SDK and uses the earbud microphone directly. A virtual microphone for existing apps is out of scope. [Architecture](docs/architecture.md)

## Components

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/assets/brand/components-dark.png">
  <img alt="Three components: the Android SDK (Built-in), the Showcase reference app, and the Raspberry Pi 4 earbud reference, each with its verification status." src="docs/assets/brand/components-light.png" width="100%">
</picture>

| Component | What it is | Location |
| --- | --- | --- |
| Android SDK 0.3.1 | Overtooth Built-in SDK for Android 8+: connection, playout engine, fallback to the phone microphone. Development version, not published to a package registry | [research/overtooth-android](research/overtooth-android/) · [guide](docs/android-sdk.md) |
| Showcase | Reference app built on the SDK: stereo demo track, echo call, Wi-Fi call, live link quality. Japanese and English, light and dark | [research/overtooth-android/showcase](research/overtooth-android/showcase/) · [guide](docs/showcase.md) |
| Raspberry Pi 4 reference | An earbud stand-in: A2DP sink to wired speakers through BlueZ and PipeWire, USB-microphone uplink over Overtooth Duplex | [research/earbud-audio/linux](research/earbud-audio/linux/) · [setup](docs/raspberry-pi.md) |
| Embedded core and firmware | Portable C audio core, Duplex endpoint, ESP32-LyraT firmware (built, not yet run on the board) | [research/earbud-audio](research/earbud-audio/) |
| Host research tools | PC earbud role, measurement app, simulations and analysis | [research/duplex-arch](research/duplex-arch/) |

## Status · 1 December 2026

| | Result | Evidence |
| --- | --- | --- |
| **Verified on hardware** | A Raspberry Pi 4 played SBC stereo on wired speakers while sending live USB-microphone audio to an Android phone (milestone P4.4). A 60 s run received 5,705 consecutive 10 ms Opus frames with no sequence gaps. Two other runs with HCI capture (75 s and 90 s windows) counted zero SCO/eSCO commands, events and data | [Pi Phase 4](research/earbud-audio/linux/PHASE4.md) |
| **Verified on hardware** | The Showcase app on an Android 16 phone used the SDK against the PC earbud role and the Pi: device detection, music with the microphone, fallback to the phone microphone and return, and a Wi-Fi call. Single runs; stereo confirmed by ear | [Phase 7](research/duplex-arch/results/2026-12-01-phase7.md) |
| **Verified on hardware** | A PC in the earbud role received AAC or SBC stereo from Android while returning Opus over RFCOMM. A 30-minute AAC run received 179,980 frames with no sequence gaps or disconnects | [Phase 3](research/duplex-arch/results/2026-11-30-phase3.md) |
| **Verified in software** | 62 JVM tests (SDK core 49, Showcase 13); Python and C checks of the protocol and audio core; emulator calls against a PC peer | [Phase 6](research/duplex-arch/results/2026-12-01-phase6.md) · [Benchmarks](docs/benchmarks.md) |
| **Open** | AAC-LC on the Pi connects, but left and right are not heard separately (P4.5 on hold). Long runs, power, latency with music playing, phone-to-phone calls and firmware on real earbud hardware are untested | [Known issues](docs/known-issues.md) |

Full matrix: [Compatibility](docs/compatibility.md). Each run was measured once unless its record says otherwise.

## Quick start

Hardware-free checks (Python 3.13):

```sh
python -m pip install -r requirements/selftest.txt
python research/a2dp-mic/tools/dual_link.py --selftest
python research/duplex-arch/overtooth_duplex.py
```

SDK core tests (JDK 17 and the Android SDK):

```sh
cd research/overtooth-android
./gradlew :sdk-core:test
```

Building the SDK AAR and the Showcase APK also needs libopus built for Android; see [Getting started](docs/getting-started.md). Hardware experiments need a Bluetooth adapter, an Android phone and, for the Pi, the setup in [Raspberry Pi](docs/raspberry-pi.md).

## Documentation

| For | Read |
| --- | --- |
| First steps | [Getting started](docs/getting-started.md) · [Troubleshooting](docs/troubleshooting.md) |
| How it works | [Architecture](docs/architecture.md) · [Protocol](docs/protocol.md) |
| Building with it | [Android SDK](docs/android-sdk.md) · [Showcase](docs/showcase.md) · [Raspberry Pi](docs/raspberry-pi.md) |
| Results | [Benchmarks](docs/benchmarks.md) · [Compatibility](docs/compatibility.md) · [Known issues](docs/known-issues.md) · [Research logs](docs/research-logs.md) |
| Project | [Roadmap](ROADMAP.md) · [Releases](docs/releases.md) · [Changelog](CHANGELOG.md) · [Handoff](HANDOFF.md) |

Articles in Japanese are listed under [Research logs](docs/research-logs.md#articles).

## Contributing and security

Issues, replications and pull requests are welcome; read [CONTRIBUTING.md](CONTRIBUTING.md) first. Report vulnerabilities or exposed data privately as described in [SECURITY.md](SECURITY.md). Keep Bluetooth addresses, keys, recordings and raw logs out of public issues.

## License

Original Overtooth code and documentation are licensed under the [Apache License 2.0](LICENSE). Bundled third-party material keeps its own license, such as the LINE Seed JP font (SIL OFL 1.1). See [dependencies and licenses](docs/DEPENDENCIES.md).
