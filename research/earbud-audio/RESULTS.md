# 2026-11-30 夜間研究

1. 44.1 kHz ステレオの変換、マイクと独立した再生、遅延・欠落に対応する仮想通信キューを実装した。
2. ステレオとマイクを同時に扱いながら、送受信の時計がずれた仮想条件でも再生バッファの欠落とあふれを抑えられた。
3. 実際の無線、製品ファームウェア、実機の負荷は未検証。
4. 参照機の純正状態と、許可された開発基板での試験に向け、書き込みを伴わない対照測定を準備した。

## 44.1/48 kHz media resampler

The streaming C resampler uses a 79-tap Q15 Blackman-windowed sinc. It stores 81 of 160 phase rows and reflects the remaining phases. Adjustable source consumption interpolates between adjacent filtered samples. Each output block is 480 stereo frames. The FIR group delay is 39 source samples, or 0.88 ms at 44.1 kHz. The coefficients occupy 12,636 bytes before alignment. The resampler holds 512 bytes of sample history plus phase state.

Zig 0.15.2 on Windows passed the C11 test with strict compiler warnings and undefined-behavior instrumentation. The test compared each output sample with an analytic 1 kHz left/19 kHz right reference across 200 blocks per condition. The best-fit timing was fixed from the known FIR delay. Values below are signal-to-error ratios for the synthetic tones.

| Source | Correction | Consumed frames | Left / right |
| --- | --- | --- | --- |
| 44.1 kHz | 0 ppm | 88,200 | 78.0 / 77.4 dB |
| 44.1 kHz | +800 ppm | 88,270 | 79.1 / 66.0 dB |
| 44.1 kHz | -800 ppm | 88,129 | 79.1 / 66.0 dB |
| 48 kHz | +1200 ppm | 96,115 | 78.0 / 58.6 dB |
| 48 kHz | -1200 ppm | 95,884 | 78.0 / 58.6 dB |

A short block, unsupported sample rate or out-of-range correction is rejected without advancing a running stream. Coefficients can be reproduced with `python design_media_filter.py --check`. The test measures selected digital tones. Device audio quality, scheduler limits, and tolerance of radio or codec errors remain separate checks.

The original A2DP experiment selected 44.1 kHz SBC. A2DP packet timestamps use the encoded audio sample clock, which motivates normalizing packet positions before buffering. [Earlier experiment](../a2dp-mic/results/2026-11-29-policy-free-host.md) · [Bluetooth SIG A2DP 1.4.1](https://www.bluetooth.com/wp-content/uploads/Files/Specification/HTML/a2dp_v1-4-1_1752513648/A2DP_v1.4.1/out/en/index-en.html)

## Virtual PCM transport and HAL

A 4,096-frame timestamped stereo queue supports reordered arrival, duplicates, late arrivals, counter wrap, concealment and rebuffering. A connection or codec negotiation establishes the timestamp base. Packets from an old configuration are rejected by the session generation. The portable ot_audio_session drives the PCM engine through a small HAL. Voice opens or changes rate without resetting media playout.

The Windows host passed C11 strict compilation and undefined-behavior checks. Each synthetic packet contains 147 decoded 44.1 kHz source frames. Virtual latency is 12 ms plus asymmetric jitter from -4.75 ms to +4.1 ms. The target queue is 1,764 source frames (40 ms). Table counts are source frames.

| Condition | Clock correction | Concealed | Overflow | Rebuffers |
| --- | --- | --- | --- | --- |
| 5 s, two lost packets and one delayed past playout | off | 441 | 0 | 0 |
| 5 s, 200 consecutive lost packets | on | 1,469 | 0 | 1 |
| 70 s, -950 ppm drift | off | 257,838 | 0 | 1 |
| 70 s, -950 ppm drift | on | 0 | 0 | 0 |
| 70 s, +950 ppm drift | off | 303,689 | 393,419 | 1 |
| 70 s, +950 ppm drift | on | 0 | 0 | 0 |

All cases maintained the logical DAC cadence and switched mic output from 8 to 16 kHz independently. Each deliberately failed mic capture was isolated to one uplink block. A 667 ms blackout triggered 640 ms of silent rebuffer ticks and recovered. Concealed counts omit silent rebuffer ticks. With correction enabled the peak fill was 1,917 frames (43.5 ms) for the slow-source case and 2,139 frames (48.5 ms) for the fast-source case. Preroll gated the first five 10 ms synthetic DAC ticks, including transport delay.

**Rejected for the tested model.** A fixed buffer alone is insufficient under sustained clock mismatch, even though a bounded rebuffer helps recover from a full blackout. The corrected results depend on the arrival pattern and controller tuning. Radio jitter, codec decoding, wireless latency and inter-bud scheduling are unmeasured. The complete session occupies 23,312 bytes on the Windows test build, before decoder, driver, and device scheduler queues.

## Device compatibility

Five automated tests cover stock Redmi, an ESP32 board revision mismatch, unsupported identities, missing runtime voice evidence, and the virtual backend. A separately supplied synthetic profile can add a different device and SoC with the same orchestration code. The virtual fixture reports simulated duplex, and stock Redmi remains unverified for that capability. The profile evaluator uses only local inputs.

## ESP32 build and emulator assessment

The integrated pipeline built with PlatformIO Core 6.2.0, Espressif32 6.12.0 and ESP-IDF 5.5.0. One portability issue was found and fixed: Xtensa GCC rejected a comparison between two different enum types in a compile-time assertion. The benchmark image has no Bluetooth or analog codec driver. It used 39,068 bytes of static RAM and 198,781 bytes of program flash. The session itself occupied 23,296 bytes on the ESP32 build.

The following are 100-block runs in Espressif QEMU 9.0.0. Duplex benchmarks include buffer insertion, rate conversion, microphone DSP and an emulated HAL. Each run maintained both channels and the requested microphone sample count across timestamp wrap. These are simulated timer results under synthetic input.

| Case | Mean per 10 ms block | Maximum in this run |
| --- | --- | --- |
| Media SRC, 44.1 kHz, nominal clock | 635 µs | 2,221 µs |
| Media SRC, 44.1 kHz, +950 ppm | 1,188 µs | 1,768 µs |
| Integrated stereo and 8 kHz uplink | 1,511 µs | 2,193 µs |
| Integrated stereo and 16 kHz uplink | 1,533 µs | 1,657 µs |

The wideband run used about 15% of a block interval by the emulator's timer. Hardware timing and CPU load remain open. Repeat with an approved board while its Bluetooth and DMA tasks are active before setting a real-time budget. [Espressif QEMU documentation](https://docs.espressif.com/projects/esp-idf/en/v5.5.4/esp32/api-guides/tools/qemu.html)

## In-process Bluetooth and next trial

Bumble 0.0.236 instantiated two Classic controllers with LocalLink. The test established HFP service-level control over RFCOMM, opened and closed simulated CVSD eSCO, and decoded 128 SBC PCM frames per stereo channel before, during and after the voice link. The stock controller simulation implements synchronous-link events but does not forward SCO audio payloads. It also reports an unsupported Secure Connections setup command at startup. The test keeps the default behavior and covers signaling and A2DP media only. The C simulations cover synthetic mic PCM separately. [Bumble's test controller fixture](https://github.com/google/bumble/blob/v0.0.236/bumble/testing/test_utils.py) · [Bumble's HFP simulation tests](https://github.com/google/bumble/blob/v0.0.236/tests/hfp_test.py)

The offline measurement analyzer passed ten host-tool tests in combination with profile validation. Its second synthetic run scored 600 out of 600 simultaneous windows with no clipping. Individual fixtures correctly rejected mixed-to-mono output, absent mic stimulus and insufficient capture coverage. Digital fixture separation does not represent acoustic crosstalk. [Next physical trial](NEXT_TRIAL.md)

The complete host suite can run with `python run_offline_checks.py --cc zig --sanitize --virtual-classic`. The optional Classic test uses the existing [self-test requirements](../../requirements/selftest.txt). Each stage uses locally generated signals.

## PCM uplink framing

The codec boundary now has a fixed 512-sample mono queue. Host tests regrouped consecutive 10 ms PCM blocks into 7.5 ms synthetic groups at both rates (80 to 60 samples at 8 kHz and 160 to 120 samples at 16 kHz), with exact ordering across ring wraps. Reconnection discarded pending samples and rejected callbacks from an old generation. Under a deliberately full queue, the test confirmed that pending old audio was counted and dropped before admitting a fresh complete block. The framer occupies 1,048 bytes on the Windows test build.

The verified host suite includes 10 Python tests, four instrumented C executables, both coefficient checks and the in-process Bluetooth test. The mock PCM group size describes an encoder input cadence. Codec bytes, HCI payload ownership and physical SCO audio remain open.

The Xtensa GCC object built with strict warnings. The complete ESP32 image built with the same PlatformIO and ESP-IDF versions and used 40,116 bytes of static RAM and 199,221 bytes of program flash. The RAM increment from the preceding image was 1,048 bytes, and the session occupied 23,296 bytes within the total. The ESP32 QEMU run produced the following results, with 100 synthetic 10 ms blocks per case.

| Case | Mean per block | Maximum in the run | Framed and pending mic samples |
| --- | --- | --- | --- |
| Media SRC, nominal clock | 663 µs | 1,370 µs | — |
| Media SRC, +950 ppm | 1,264 µs | 1,851 µs | — |
| Duplex with 8 kHz uplink framing | 1,642 µs | 3,585 µs | 7,980 + 20 |
| Duplex with 16 kHz uplink framing | 1,486 µs | 1,753 µs | 15,960 + 40 |

The totals include both complete PCM groups and the partial tail. No samples were dropped in either run. These are emulator timer readings. Hardware CPU load, DSP performance, radio deadlines and end-to-end latency remain unmeasured.
