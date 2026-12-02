# Android SDK (Overtooth Built-in)

The SDK lets an Android app use the microphone of an Overtooth earbud while music keeps playing in stereo. If the earbud does not support Overtooth, or the link is lost, it falls back to the phone microphone and returns when the earbud is back.

| | |
| --- | --- |
| Version | 0.3.0, development. Not published to Maven Central or any other registry |
| Android | 8.0 (API 26) and later; native library for arm64-v8a, armeabi-v7a and x86_64 |
| Language | Java API, usable from Kotlin |
| Source | [research/overtooth-android](../research/overtooth-android/) |
| Full guide (Japanese) | [SDK_GUIDE.md](../research/overtooth-android/docs/SDK_GUIDE.md) |
| API surface | [api/overtooth-sdk.api](../research/overtooth-android/api/overtooth-sdk.api), checked by `tools/api_check.py` |

## Minimal use

```java
Overtooth overtooth = Overtooth.get(context);
if (!overtooth.hasPermissions()) {
    requestPermissions(overtooth.requiredPermissions(), 1);
    return;
}
OvertoothDevice device = overtooth.activeDevice();      // null: phone microphone
OvertoothMic mic = overtooth.openMicrophone(device);
mic.addListener(overtooth.mainExecutor(), (state, source, reason) -> {
    // ACTIVE + EARBUD: earbud microphone, music stays in stereo
    // ACTIVE + PHONE: phone microphone; reason says why (for example SERVICE_NOT_FOUND)
    // RECONNECTING: no audio until the link is back
});
mic.addAudioListener((pcm, sampleCount, info) -> {      // audio thread, 16 kHz mono 16-bit
    encoder.feed(pcm, sampleCount);
});
mic.start();
// ...
mic.stop();
```

A complete one-screen example is [sample-minimal](../research/overtooth-android/sample-minimal/src/main/java/dev/overtooth/sample/MainActivity.java).

## Build

```sh
cd research/overtooth-android
./gradlew :sdk-core:test                     # JVM tests, no device
python tools/build_native.py                 # libopus + libovertooth.so for three ABIs (OPUS_TARBALL or OPUS_SRC)
./gradlew :sdk:assembleRelease :sdk:publish  # dist/maven/dev/overtooth/overtooth-sdk/0.3.0/
python tools/api_check.py                    # fails if the public API changed
```

`dist/maven` is a plain Maven-layout folder. Point a project at it with `maven { url = uri(".../dist/maven") }` and depend on `dev.overtooth:overtooth-sdk:0.3.0`. `tools/build_native.py` builds libopus 1.6.1 from source with the NDK's CMake toolchain and links `libovertooth.so` for arm64-v8a, armeabi-v7a and x86_64, on Windows, Linux or macOS. Give it the Opus source with `OPUS_SRC=<unpacked opus-1.6.1>` or `OPUS_TARBALL=<opus-1.6.1.tar.gz>` (plus `OPUS_SHA256` to check it); `OVERTOOTH_NDK_VERSION` and `OVERTOOTH_CMAKE_VERSION` pin the toolchain. CI runs exactly this on Linux (job "SDK native library, AAR, API and Showcase tests"). Versioning rules: [VERSIONING.md](../research/overtooth-android/docs/VERSIONING.md) and [Releases](releases.md).

## What has been verified

| Behavior | Evidence |
| --- | --- |
| Protocol, playout engine, session, fallback logic, resilience, concurrency (54 tests) | Verified in software on the JVM ([Phase 5](../research/duplex-arch/results/2026-12-01-phase5.md), [Phase 6](../research/duplex-arch/results/2026-12-01-phase6.md)) |
| 30 start/stop cycles with the phone microphone, no SDK threads left | Verified on emulator |
| Connection, earbud microphone with music, fallback (13 s) and return (19 s) with the PC earbud role | Verified on hardware, one phone, single runs ([Phase 7](../research/duplex-arch/results/2026-12-01-phase7.md)) |
| Earbud microphone with SBC music from the Raspberry Pi 4 | Verified on hardware, single runs ([Phase 7](../research/duplex-arch/results/2026-12-01-phase7.md)) |
| Latency, stability and power under the fixed verdict protocol | Untested. The 77 ms and 88 ms figures in older records come from the measurement app's engine, not the SDK |
| Behavior with a real non-Overtooth headset, phone-to-phone use | Untested |

## Known limits

- The default connection wait is 8 seconds. For earbuds that ask for approval on every connection (the Pi in its current setup), 0.3.0 waits up to `MicOptions.approvalTimeoutMs` (30 s) while the device is connected for audio. Tested on the JVM only so far ([#5](https://github.com/ino-shun-oo/overtooth/issues/5)).
- The SDK does not route audio to the earbud; that stays with Android's media stack.
- No downlink voice. Calls send the far end's audio as ordinary media playback.
