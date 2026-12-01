# Raspberry Pi 4 reference earbud

A Raspberry Pi 4 stands in for an Overtooth earbud. It receives A2DP music and plays it on wired speakers, captures a USB microphone, and sends the voice to the phone over Overtooth Duplex. It is a test rig, not a product.

The step-by-step procedure, written in Japanese, is [research/earbud-audio/linux/README.md](../research/earbud-audio/linux/README.md). The measurements are in [PHASE4.md](../research/earbud-audio/linux/PHASE4.md).

## Hardware and software

| Part | Tested |
| --- | --- |
| Board | Raspberry Pi 4 |
| OS | Raspberry Pi OS, Debian 13 arm64 |
| Bluetooth stack | BlueZ `5.82-1.1+rpt2` |
| Audio | PipeWire `1.4.2-1+rpt5` with WirePlumber, started as a private instance for the test service |
| Output | 3.5 mm jack (ALSA `Headphones`) to wired stereo speakers |
| Microphone | Logitech C270 USB webcam microphone (ALSA `WEBCAM`), 48 kHz, reduced to 16 kHz mono |
| Phone | Android with the measurement app or the Showcase |

## How it is set up

The test configuration gives BlueZ only the A2DP sink role and disables WirePlumber's automatic switch to the headset profile, so HFP is never offered. The incoming A2DP node is created as `Audio/Source` and linked to the wired output by the project's own loopback. The microphone is read straight from ALSA and encoded with libopus by the shared C endpoint, so the music and microphone clocks are not coupled.

```sh
# On the Pi, from the unpacked bundle
python3 linux/pi_ctl.py setup            # dependencies, native build
python3 linux/pi_ctl.py pair             # first pairing with the phone
python3 linux/pi_ctl.py start duplex     # A2DP sink and microphone service
python3 linux/pi_ctl.py inspect          # codec and active links
python3 linux/pi_ctl.py radio --seconds 75   # count HCI events, including SCO/eSCO
```

The Pi asks for service authorization on each RFCOMM connection in this setup. Run `bluetoothctl --agent DisplayYesNo`, enter `default-agent`, and approve the Overtooth Duplex request during the test.

## Milestones

| Milestone | Result |
| --- | --- |
| P4.1 Environment | Passed: native arm64 build, both ALSA cards, Bluetooth and user services |
| P4.2 A2DP alone | Passed with SBC: a channel-isolated test WAV was heard only on the matching speaker, and the output monitor showed no crosstalk |
| P4.3 Microphone alone | Passed: live C270 voice heard on the phone; 2,453 frames in one session, no sequence gaps |
| P4.4 Physical duplex | Passed with SBC: music on the speakers and live microphone uplink at the same time (details below) |
| P4.5 AAC-LC | On hold: AAC-LC is negotiated and the PipeWire links are correct, but left and right were not heard separately |
| P4.6–P4.8 Load and long runs | Not started |

## P4.4 in numbers

| Run | Opus received (10 ms, 16 kHz) | Stereo | HCI capture |
| --- | --- | --- | --- |
| First, 30 s | 2,633 frames, no gaps | Not heard as separate; source not compared | 75 s: 6,974 ACL data, 0 SCO/eSCO |
| 60 s | 5,705 frames, no gaps, 58 PONGs | Separate, by ear and by output monitor | Not received |
| With HCI, 60 s | 1,375 frames, no gaps; first audio 46.26 s after start | Separate, by ear | 90 s: 6,119 ACL data, 0 SCO/eSCO |

HCI counts come from `btmon` on the Pi (`linux/radio.py`): synchronous connection commands, their completion events, legacy SCO commands and SCO data. This is the host-controller interface, not an over-the-air capture. The late start in the HCI run is under investigation.
