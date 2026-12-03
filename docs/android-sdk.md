# Android SDK (Overtooth Built-in)

The SDK lets an Android app use the microphone of an Overtooth earbud while music keeps playing in stereo. If the earbud does not support Overtooth, or the link is lost, it falls back to the phone microphone and returns when the earbud is back.

| | |
| --- | --- |
| Version | 0.4.6, development. Not published to Maven Central or any other registry |
| Android | 8.0 (API 26) and later; native library for arm64-v8a, armeabi-v7a and x86_64 |
| Language | Java API, usable from Kotlin |
| Source | [research/overtooth-android](../research/overtooth-android/) |
| Full guide (Japanese) | [SDK_GUIDE.md](../research/overtooth-android/docs/SDK_GUIDE.md) |
| API surface | [api/overtooth-sdk.api](../research/overtooth-android/api/overtooth-sdk.api), checked by `tools/api_check.py` |

## Add it to a project

The SDK is not in a public registry yet. Get the Maven folder in one of two ways:

- download the artifact `sdk-maven-repository` of a green run of the "Research checks" workflow on `main` (GitHub Actions; needs a GitHub account; artifacts expire after 90 days), or
- build it yourself (see [Build](#build)); it ends up in `research/overtooth-android/dist/maven`.

Put the folder next to your project, then:

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven { url = uri("../vendor/maven") }        // the Overtooth Maven folder
    }
}

// app/build.gradle.kts  (minSdk 26 or higher)
dependencies {
    implementation("dev.overtooth:overtooth-sdk:0.4.6")
}
```

- The SDK has no runtime dependencies and brings its own R8/ProGuard rules: a minified release build needs nothing more.
- Its manifest is merged into yours: BLUETOOTH_CONNECT (BLUETOOTH up to Android 11), RECORD_AUDIO and MODIFY_AUDIO_SETTINGS. You still request the runtime permissions (below).
- The AAR contains libopus (BSD 3-Clause). Show its notice in your app's licences screen; the text is in the AAR at `META-INF/overtooth-sdk/THIRD_PARTY_NOTICES.txt`.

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

The same in Kotlin, as a whole Activity (this compiled in a new project made from these instructions on 2026-12-02; it has not been run on a phone):

```kotlin
class MainActivity : Activity() {
    private var mic: OvertoothMic? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val overtooth = Overtooth.get(this)
        if (overtooth.hasPermissions()) start(overtooth) else requestPermissions(overtooth.requiredPermissions(), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        val overtooth = Overtooth.get(this)
        if (overtooth.hasPermissions()) start(overtooth)
    }

    private fun start(overtooth: Overtooth) {
        val m = overtooth.openMicrophone(overtooth.activeDevice())
        m.addListener(overtooth.mainExecutor()) { state, source, reason -> title = "$state / $source ${reason ?: ""}" }
        m.addAudioListener { pcm, sampleCount, info -> /* copy pcm[0 until sampleCount]; do not block */ }
        m.start()
        mic = m
    }

    override fun onDestroy() {
        mic?.stop()                                    // always: it holds a Bluetooth channel and threads
        super.onDestroy()
    }
}
```

Keep the microphone in a `ViewModel` (or a foreground service of type `microphone` if it must outlive the screen) rather than an Activity that is recreated on rotation. The API reference (Javadoc) is published next to the AAR as `overtooth-sdk-<version>-javadoc.jar`, and `./gradlew :sdk:apiJavadoc` writes it as HTML to `sdk/build/docs/api`.

A complete one-screen example is [sample-minimal](../research/overtooth-android/sample-minimal/src/main/java/dev/overtooth/sample/MainActivity.java).

## Build

Needs JDK 17 (the SDK treats every javac warning as an error, so a newer JDK may fail) and the Android SDK with an NDK and CMake.

```sh
cd research/overtooth-android
./gradlew :sdk-core:test                     # JVM tests, no device
python tools/build_native.py                 # libopus + libovertooth.so for three ABIs (OPUS_TARBALL or OPUS_SRC)
./gradlew :sdk:assembleRelease :sdk:publish  # dist/maven/dev/overtooth/overtooth-sdk/0.4.6/
python tools/api_check.py                    # fails if the public API changed
```

`dist/maven` is a plain Maven-layout folder. Point a project at it with `maven { url = uri(".../dist/maven") }` and depend on `dev.overtooth:overtooth-sdk:0.4.6`. `tools/build_native.py` builds libopus 1.6.1 from source with the NDK's CMake toolchain and links `libovertooth.so` for arm64-v8a, armeabi-v7a and x86_64, on Windows, Linux or macOS. Give it the Opus source with `OPUS_SRC=<unpacked opus-1.6.1>` or `OPUS_TARBALL=<opus-1.6.1.tar.gz>` (plus `OPUS_SHA256` to check it); `OVERTOOTH_NDK_VERSION` and `OVERTOOTH_CMAKE_VERSION` pin the toolchain. CI runs exactly this on Linux (job "SDK native library, AAR, API and Showcase tests"). Versioning rules: [VERSIONING.md](../research/overtooth-android/docs/VERSIONING.md) and [Releases](releases.md).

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

- `ACTIVE` means sound is there: the first block of the reported source has already reached your audio listeners when you hear `ACTIVE`, for the earbud and the phone microphone alike, and blocks come from one source at a time, also while switching (0.4.2; the earbud hand-over fixed in 0.4.6 and 0.4.5; since 0.4.6 a late earbud block from a lost link no longer silences the phone microphone while bridging).
- When the earbud link drops, the default is `RECONNECTING` (silent) until the link is back or `reconnectTimeoutMs` passes, then the phone microphone. `MicOptions.bridgeWhileReconnecting = true` carries on with the phone microphone at once and returns to the earbud when it streams again (0.4.0; the Showcase uses it in calls). It is off by default so that the microphone never changes without the app asking for it.
- `OpusCodec` checks its arguments: a null array throws `NullPointerException`, a frame size that is not an Opus frame or does not fit the array throws `IllegalArgumentException`; the native layer never reads or writes outside the arrays (0.4.1).
- Options are checked before use: NaN, infinite and out-of-range `MicOptions` values throw `IllegalArgumentException` naming the field, times are limited to one hour, `openStream(bufferMs)` accepts at most 60000 ms, `Overtooth.get(null)` always throws, and `MicStream.read` checks its array arguments up front (0.4.3).
- The SDK logs one line when it starts: `Overtooth SDK <version>+<commit>[.dirty].<build>, protocol 0`. Add it to bug reports.
- The default connection wait is 8 seconds. For earbuds that ask for approval on every connection (the Pi in its current setup), 0.3.0 waits up to `MicOptions.approvalTimeoutMs` (30 s) while the device is connected for audio. Tested on the JVM only so far ([#5](https://github.com/ino-shun-oo/overtooth/issues/5)).
- The SDK does not route audio to the earbud; that stays with Android's media stack.
- No downlink voice. Calls send the far end's audio as ordinary media playback.
