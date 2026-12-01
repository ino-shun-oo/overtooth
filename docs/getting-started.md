# Getting started

Overtooth has three levels of setup. Start at the first one; it needs no Bluetooth hardware.

## 1. Without hardware

Python 3.13 in a virtual environment:

```sh
python -m venv .venv
. .venv/bin/activate            # Windows: .\.venv\Scripts\Activate.ps1
python -m pip install -r requirements/selftest.txt
```

| Check | Command | What it shows |
| --- | --- | --- |
| A2DP signal self-test | `python research/a2dp-mic/tools/dual_link.py --selftest` | SBC frame generation, left/right tone separation and synthetic microphone detection |
| Duplex reference | `python research/duplex-arch/overtooth_duplex.py` | Opus framing, packet format and the reference jitter buffer on synthetic audio |
| Stall attribution | `python research/duplex-arch/attribute_stalls.py --self-test` | Classification of link stalls on made-up traces |
| Pi backend unit tests | `python -m unittest discover -s research/earbud-audio/linux -p "test_*.py"` | Route selection, diagnostics and metrics on simulated PipeWire graphs |
| Privacy audit | `python scripts/check_public_tree.py` | Tracked files and local Git objects contain no identifiers or credentials |

The embedded C checks need a C compiler: `python research/earbud-audio/run_offline_checks.py --cc gcc --sanitize`. The Opus-based checks also need libopus; see the [embedded research README](../research/earbud-audio/README.md).

## 2. Android SDK and Showcase

Requirements: JDK 17, the Android SDK (compile SDK 36) and the NDK.

```sh
cd research/overtooth-android
./gradlew :sdk-core:test                 # 49 JVM tests, no device needed
```

The SDK decodes Opus in a small native library, `libovertooth.so`, which links a libopus 1.6.1 static library built for Android arm64. Neither binary is kept in Git. Build libopus with the NDK's CMake toolchain, then:

```sh
OPUS_LIB=/path/to/libopus.a OPUS_INCLUDE=/path/to/opus/include python tools/build_native.py
./gradlew :sdk:assembleRelease :sdk:publish     # AAR in dist/maven
./gradlew :showcase:assembleDebug               # Showcase APK
```

`tools/build_native.py` currently looks for the Windows NDK toolchain; on Linux or macOS adjust the clang path in the script. Details: [Android SDK](android-sdk.md) and [Showcase](showcase.md).

## 3. Over Bluetooth

| Setup | Needs | Guide |
| --- | --- | --- |
| PC as the earbud | Windows 11, a USB Bluetooth controller switched to WinUSB (tested: Realtek `0BDA:C820`), Python 3.13, an Android phone | [Host research README](../research/duplex-arch/README.md) · [Reproduction guide](REPRODUCIBILITY.md) |
| Raspberry Pi 4 as the earbud | Pi 4 with Raspberry Pi OS (Debian 13, arm64), wired speakers on the 3.5 mm jack, a USB microphone (tested: Logitech C270), an Android phone | [Raspberry Pi](raspberry-pi.md) |
| Phone side | Android 8 or later with Bluetooth; the measurement app or the Showcase | [Showcase](showcase.md) |

Switching a USB controller to WinUSB removes it from Windows Bluetooth until you switch back. Keep device addresses, pairing keys, recordings and logs under `private/`, which Git ignores.

## Next

- Learn the design: [Architecture](architecture.md), [Protocol](protocol.md)
- See what has been measured: [Benchmarks](benchmarks.md), [Compatibility](compatibility.md)
- Help out: [CONTRIBUTING.md](../CONTRIBUTING.md)
