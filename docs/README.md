# Overtooth documentation

Start with [Getting started](getting-started.md). Pages in this folder are the maintained reference. The dated records under `research/` are the evidence they cite and are kept as written, including their original Japanese.

| Page | Contents |
| --- | --- |
| [Getting started](getting-started.md) | What you can run without hardware, what each hardware setup needs, and where to go next |
| [Architecture](architecture.md) | Components, audio paths, and how the host, SDK and earbud side fit together |
| [Protocol](protocol.md) | Overtooth Duplex at a glance, with links to the normative draft and interface notes |
| [Android SDK](android-sdk.md) | Building and embedding the Overtooth Built-in SDK |
| [Showcase](showcase.md) | The reference app: features, build, debug controls and what has been verified |
| [Raspberry Pi](raspberry-pi.md) | The Raspberry Pi 4 earbud reference: hardware, setup and milestone procedure |
| [Benchmarks](benchmarks.md) | Measured numbers with their conditions |
| [Compatibility](compatibility.md) | What has been tested on which devices, codecs and modes |
| [Known issues](known-issues.md) | Open problems with links to their records |
| [Troubleshooting](troubleshooting.md) | Symptoms seen so far and how they were diagnosed |
| [Research logs](research-logs.md) | Index of dated research records and articles |
| [Releases](releases.md) | Versioning, release criteria and release-note format |
| [Reproduction guide](REPRODUCIBILITY.md) | The original hardware-free check and A2DP/eSCO hardware notes |
| [Research inventory](RESEARCH_INVENTORY.md) | The 29 November 2026 snapshot of all research tracks |
| [Dependencies and licenses](DEPENDENCIES.md) | Third-party software, fonts and their licenses |
| [Handoff notes](handoff/) | Per-track handoff notes from the embedded and host research branches |

## Status words

The documentation uses the same words for evidence everywhere:

| Word | Meaning |
| --- | --- |
| Verified on hardware | Ran over real Bluetooth on the stated devices. Usually one run |
| Verified on emulator | Ran on the Android emulator, without Bluetooth hardware |
| Verified in software | Automated tests, simulations or offline analysis on a PC |
| Implemented | The code exists and builds, but the behavior has not been exercised as described |
| Untested | Not run yet |
| Planned | A direction, not code |
