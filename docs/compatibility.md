# Compatibility

What has been run, on what. An empty or "untested" cell means no evidence, not a known failure. A combination listed here worked on the stated hardware in the stated number of runs; it is not a support promise.

## Earbud side × music codec

| Earbud side | SBC | AAC-LC | Microphone uplink with music | No SCO/eSCO observed |
| --- | --- | --- | --- | --- |
| Raspberry Pi 4 (BlueZ, PipeWire) | Verified on hardware, stereo by ear and output monitor | Connects; left and right not separated by ear (P4.5 on hold) | Verified with SBC | Yes, HCI counts in two runs |
| PC earbud role (Windows, Bumble) | Verified on hardware, stereo checked by decoding on the PC | Verified on hardware, stereo checked by decoding on the PC | Verified with both | Not counted; no SCO is opened by the tool |
| C endpoint on a PC | — | — | Verified on hardware (recorded or synthetic audio) | — |
| ESP32-LyraT v4.3 firmware | Built, not run | Built, not run | Not run | — |
| Commercial earbuds | Not supported | Not supported | Not supported | — |

## Phone side

| Phone software | Hardware tested | Result |
| --- | --- | --- |
| Measurement app (`research/duplex-arch/android`) | One Android 16 phone (Xiaomi, no root) | Verified on hardware with the PC earbud role and the Pi |
| SDK 0.2.0 in the Showcase | Same phone; Android emulator API 36 | Verified on hardware (single runs) and on the emulator |
| SDK 0.3.0 in the Showcase | Android emulator API 36 (x86_64), portrait, landscape, tablet size | Verified on emulator; on the phone only installed and started |
| SDK `sample-minimal` | Android emulator API 36 | Verified on emulator (phone-microphone path) |
| Other phones, Android versions, tablets | — | Untested |

The SDK targets Android 8.0 (API 26) and later and ships its native library for arm64-v8a, armeabi-v7a and x86_64. Only Android 16 has been run; armeabi-v7a has not run on a device.

## Duplex frame modes

| Mode | PC earbud role | Raspberry Pi | C endpoint | SDK |
| --- | --- | --- | --- | --- |
| 40 ms | Verified on hardware | Offered, not measured | Verified on hardware | Verified in software |
| 20 ms | Verified on hardware | Offered, not measured | Verified on hardware | Verified in software |
| 10 ms | Verified on hardware | Verified on hardware | Verified on hardware | Verified on hardware |
| 5 ms low delay | Verified on hardware (measurement app) | Not offered | Not offered | Implemented, not measured on hardware |

## Conventional comparison

| Reference | Result |
| --- | --- |
| Redmi Buds 6 Lite, direct host, A2DP with eSCO open | A2DP packets delivered, microphone captured (CVSD), music not heard until eSCO closed. One headset, one listener |
| Windows 11 with the same headset, microphone opened | Stereo test tones heard as mono by one listener |
| Android switching to a real HFP headset from the SDK | Untested; needs an HFP headset |
