# Architecture

Overtooth keeps standard A2DP for music and adds a second, application-level channel for the microphone on the same Bluetooth Classic connection. No synchronous link (SCO/eSCO) is opened, so the headset never has to switch from music to a call stream.

```mermaid
flowchart LR
    subgraph Phone["Android phone"]
        Music["Any music app"]
        App["App with the Overtooth SDK"]
    end
    subgraph Earbud["Overtooth earbud (today: Raspberry Pi 4 or PC)"]
        Sink["A2DP sink → left and right output"]
        Mic["Microphone → 16 kHz DSP → Opus"]
        Service["RFCOMM service (Overtooth Duplex)"]
    end
    Music -- "A2DP · SBC or AAC · stereo" --> Sink
    Mic --> Service
    Service -- "Opus frames · 10, 20 or 40 ms" --> App
```

## Paths

| Path | Transport | Owner |
| --- | --- | --- |
| Music, phone to earbud | A2DP (AVDTP over L2CAP) on the ACL link, unchanged | The phone's normal media stack |
| Microphone, earbud to phone | Overtooth Duplex over RFCOMM on the same ACL link | The earbud endpoint and the app's SDK |
| Control | HELLO, START, STOP, PING/PONG on the same RFCOMM channel | The SDK (host) talks first |

Android apps can open RFCOMM with the standard `BluetoothSocket` API, so neither root access nor OS changes are needed. The trade-off is that only apps that embed the SDK can use the earbud microphone. This is the **Overtooth Built-in** model. A virtual microphone for existing apps was investigated and set aside ([notes](../research/duplex-arch/EXISTING_APPS.md)).

## Phone side: the SDK

| Part | Responsibility |
| --- | --- |
| `DuplexSession` | Connect, HELLO/START, PING, reconnect, silence detection, link quality |
| `PlayoutEngine` | Jitter buffer sized from recent lateness, clock-drift correction by small timing and frame-length adjustments, packet-loss concealment through libopus |
| `MicController` | Prefer the earbud; fall back to the phone microphone when the earbud is unsupported or lost; return when it is back |
| `OvertoothMic` (public API) | The app-facing entry point: states, listeners, PCM stream, quality |

`sdk-core` is plain Java and runs its tests on any JVM. The Android module adds Bluetooth, the native Opus decoder and audio I/O. See [Android SDK](android-sdk.md).

## Earbud side

| Target | State | Where |
| --- | --- | --- |
| Raspberry Pi 4 (Linux) | Verified on hardware with SBC; AAC-LC under investigation | [research/earbud-audio/linux](../research/earbud-audio/linux/) |
| PC earbud role (Windows, Bumble) | Verified on hardware; used for most host measurements | [research/duplex-arch/pc_earbud.py](../research/duplex-arch/pc_earbud.py) |
| Portable C core and Duplex endpoint | Verified in software (UBSan, independent host, virtual Bluetooth) | [research/earbud-audio](../research/earbud-audio/) |
| ESP32-LyraT v4.3 firmware | Implemented and built; not yet run on the board | [research/earbud-audio/lyrat](../research/earbud-audio/lyrat/) |
| Commercial earbuds | Not started on hardware. Vendor SDK and recovery path for the reference earbud are unresolved | [BES2600IHC3 notes](../research/earbud-audio/lyrat/BES2600IHC3.md) |

The embedded layers (PCM core, transport control, HAL, SoC backend, device profiles) are described in the [embedded architecture](../research/earbud-audio/ARCHITECTURE.md).

## Why not HFP

The first experiments ([records](../research/a2dp-mic/README.md)) found that, on the tested commercial earbud, opening eSCO silenced A2DP playback even though A2DP packets kept arriving. Reading the AOSP source shows Android's host stack also suspends A2DP around SCO in several layers (source reading, not traced on a device). Overtooth therefore avoids the synchronous link altogether and carries the microphone as data. The cost is a custom protocol on both ends and an app that understands it.
