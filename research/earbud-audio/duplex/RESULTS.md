# Overtooth Duplex 組み込み側の検証

1. 既存の音声処理に、マイクの Opus 圧縮と Overtooth Duplex 草案0の送信処理を追加した。独立したホスト実装で復号できた。
2. 仮想 Bluetooth では、1本の接続で標準 A2DP のステレオと RFCOMM のマイク音声が流れた。同期音声回線の開設は観測されなかった。
3. 市販イヤホンでの動作、実際の音質・遅延・無線負荷、BES2600IHC3 の CPU / DSP 性能は未検証。公開資料から正規 SDK と書き込み・復旧経路を確定できていない。
4. 次は、承認された開発基板で先に有線の同時入出力を測り、文書化した SDK 境界に沿って A2DP と RFCOMM を段階的に統合する。

## Host and virtual interoperability

- An unmodified draft-0 host module outside this Worktree generated controls, parsed the firmware bytes and decoded mono Opus through its own decoder. The independent 10 and 20 ms suites recovered the expected 1 kHz source. Stereo ran through all 88 DSP ticks, including before START, after STOP and after disconnect. The Python exchange was run with PyAV 19.0.2 and NumPy 2.5.5.
- On Bumble 0.0.236 LocalLink, the host found the custom UUID through SDP and opened RFCOMM on the same ACL connection as AVDTP. The fixture delivered and decoded 32 SBC stereo packets and the independent host recovered 30 Opus mic packets at 20 ms cadence. The simulator observed no synchronous-link request or connection events. This test uses an equivalent synthetic PCM stream inside the separate C endpoint. The virtual AVDTP SBC stream is decoded on the Python side. Neither stage contains a physical codec, RF or hardware DMA. Bumble logs its known unsupported Secure Connections setup command. No physical link authorization or encryption was measured.
- The strict C/UBSan suite exercised control parsing, fragmented and coalesced stream input, reconnect and stale PCM, media handling, malformed length, queue bounds, missing samples, overrun and simultaneous sequence/timestamp wrap. The transport, codec wrapper and fixed-point libopus archive also compiled for a Cortex-M33 target with Zig 0.15.2 and a soft-float Arm EABI. The Arm build used musl headers for a compile-only check. The code was neither linked against a BES runtime nor executed on that SoC.

## One simulated hour per mode

The Windows harness processed 360,000 10 ms stereo blocks for each configuration, with fixed synthetic missing mic captures, encoder scheduling stalls and send congestion. The expected sequence holes exactly matched the sum of the three injected fault categories. Both runs kept all 360,000 stereo block deadlines in logical simulation, with no media underflow or overflow.

| Mic frame | Delivered | Missing capture | PCM overwritten | Encoded audio overwritten | Windows elapsed |
| --- | --- | --- | --- | --- | --- |
| 10 ms | 342,397 | 432 | 971 | 16,200 | 90.6 s |
| 20 ms | 172,584 | 216 | 360 | 6,840 | 89.5 s |

Packet losses in the table came from the test's intentional stalls. The test did not exercise real-time wall-clock pacing. The wall-clock timer around the encoder measured about 63 µs and 170 µs mean per frame on this host, with outliers above 18 ms while other builds ran. These are host observations and cannot set a firmware deadline or decide the frame duration.

Storing the fixed HELLO reply in read-only memory decreased portable per-session state from 2,648 to 2,392 bytes. Building libopus with fixed-point enabled and the unused floating-point API disabled reduced the reported mono encoder allocation from 29,276 to 15,268 bytes on the test host. The existing PCM session used 23,312 bytes. The three states total 40,972 bytes before stack, SDK, decoder, I/O queues and DMA. Caller-owned codec memory is allocated once, with bounded queues and no per-frame application allocations. Complexity 2 is a starting configuration. Speech quality, echo and battery use still need comparative measurements.

## Reproduction

Build the ordinary [libopus 1.6.1 release](https://github.com/xiph/opus/releases/tag/v1.6.1) in a directory outside Git. Its source archive SHA-256 is `6ffcb593207be92584df15b32466ed64bbec99109f007c82205f0194572411a1`. Use `OPUS_FIXED_POINT=ON`, `OPUS_ENABLE_FLOAT_API=OFF`, `OPUS_DISABLE_INTRINSICS=ON`, `OPUS_BUILD_TESTING=OFF` and `OPUS_BUILD_PROGRAMS=OFF`. The compiler and archive must target the same host. The optional Opus dependency is distributed upstream under its [BSD-style license and patent terms](https://opus-codec.org/license/). There is no vendored Opus source, dependency binary or proprietary firmware in the worktree commit.

From `research/earbud-audio`, install the existing Python self-test requirements and use the two worktrees directly:

```text
python run_offline_checks.py --cc zig --sanitize --virtual-classic --opus-include PATH_TO_OPUS_INCLUDE --opus-library PATH_TO_NATIVE_OPUS_ARCHIVE --duplex-host PATH_TO_OTHER_CHECKOUT/overtooth_duplex.py --duplex-stress-blocks 360000
```

Omit `--duplex-stress-blocks` for a short run. Without the Opus options, the default tests still cover the C draft-0 protocol using a deterministic test codec. Neither option touches an external device.

## ESP32 bench build and reproduction

The optional ESP32 image built and ran in QEMU. Replacing the initial 32 KiB codec store and 32 KiB task stack with a 16 KiB codec store and 28 KiB stack saved 20,480 bytes of reserved static RAM. The final image used 87,900 bytes of static RAM and 362,737 bytes of program flash including the previous PCM benchmark. The protocol state was 2,376 bytes and the actual mono encoder state was 15,228 bytes. The minimum observed free task stack was 4,832 to 4,912 bytes across the final runs. The independent default build without Opus also passed at 40,116 bytes of static RAM and 199,221 bytes of program flash.

Each run encoded 200 frames at 10 ms and 100 frames at 20 ms. These are per-frame elapsed readings from the emulated ESP timer. The two runs of the final image used the same synthetic mic signal. The first ran alongside other host builds and the repeat ran after they finished.

| Frame and complexity | Repeat mean / maximum | Concurrent host builds mean / maximum |
| --- | --- | --- |
| 10 ms, complexity 0 | 0.94 / 23.51 ms | 6.19 / 155.85 ms |
| 10 ms, complexity 2 | 1.38 / 5.89 ms | 9.00 / 86.57 ms |
| 20 ms, complexity 0 | 1.25 / 2.40 ms | 7.44 / 46.64 ms |
| 20 ms, complexity 2 | 2.25 / 3.30 ms | 14.07 / 90.27 ms |

Complexity 0 lowered mean encoding time in these samples. The outliers exceeded some frame intervals even in the repeat. The benchmark ran without real-time scheduling, Bluetooth, DMA, and physical audio devices. Comparing the measured means therefore provides neither a hardware deadline nor a sound-quality conclusion. The next board trial measures wall-clock time, CPU cycles, stack and playback gaps with the production scheduler and compares speech at both complexity settings.

Build a separate libopus archive for original ESP32 with the same options used on the host. Use `xtensa-esp32-elf-gcc` from the same ESP-IDF toolchain as the app, `CMAKE_SYSTEM_NAME=Generic`, `CMAKE_TRY_COMPILE_TARGET_TYPE=STATIC_LIBRARY`, and `CMAKE_BUILD_TYPE=MinSizeRel`. Set `CMAKE_C_FLAGS` to `-mlongcalls -ffunction-sections -fdata-sections`. This experimental archive also used `OPUS_STACK_PROTECTOR=OFF`. The generic `xtensa-esp-elf-gcc` binary in this bundle emitted big-endian objects and the first ESP32 link rejected them. The ESP32-specific compiler supplied the correct little-endian target.

Set `OVERTOOTH_OPUS_INCLUDE` to the directory containing the upstream `opus.h` and `OVERTOOTH_OPUS_LIBRARY` to the new ESP32 `libopus.a`. Configure the optional bench from a fresh app build directory when enabling it or changing the archive path. Build `esp32` with ESP-IDF 5.5.0 or PlatformIO Core 6.2.0 and Espressif32 platform 6.12.0. Run only in Espressif QEMU 9.0.0 with a temporary virtual flash image. The default benchmark builds without the Opus options. The optional bench consumes in-memory PCM and contains no radio or I2S initialization. Its success marker is `Overtooth Duplex benchmark passed`.

[ESP-IDF ESP32 QEMU guide](https://docs.espressif.com/projects/esp-idf/en/v5.5.4/esp32/api-guides/tools/qemu.html) · [Board adapter integration boundaries](../SDK_INTEGRATION.md#overtooth-duplex-esp32-backend)
