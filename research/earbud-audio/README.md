# Earbud audio research

## Hardware evidence

The [earlier direct-host experiment](../a2dp-mic/results/2026-11-29-policy-free-host.md) delivered A2DP while eSCO was open. CVSD microphone audio was captured and stereo was inaudible until eSCO closed. The mSBC run recorded undecoded data. One listener and one unit were tested, generally once per condition. The result supports an earbud-side output-selection hypothesis. A routing decision and limited simultaneous DSP, codec, radio or inter-ear resources remain possible explanations.

| Evidence | Finding |
| --- | --- |
| Product identity and chip marking | Xiaomi identifies Redmi Buds 6 Lite as `M2349E1`. Xiaomi's FCC submission `2AFZZM2349E1` shows `BES2600IHC3` on the earbud PCB in Part 1 PDF pages 7, 20 and 23, and Part 2 pages 14 and 17. The marking matches across multiple photographs. The previously tested unit reported Bluetooth company identifier `0x02B0`, assigned to Bestechnic. The tested unit's package was left unopened, so the physical identification applies directly to the filing samples. [Xiaomi product manual](https://www.mi.com/jp/support/user-guide-pdf/redmi-buds-6-lite/) · [Applicant's internal photos, Part 1](https://fccid.io/2AFZZM2349E1/Internal-Photos/Interal-Photos-part1-7395173.pdf#page=7) · [Part 2](https://fccid.io/2AFZZM2349E1/Internal-Photos/Interal-Photos-part2-7395174.pdf#page=17) · [Bluetooth SIG company identifiers](https://www.bluetooth.com/specifications/assigned-numbers/) |
| CPU and memory | A Bestechnic launch interview identifies dual STAR-MC1 cores for the BES2600IHC family. Arm China identifies STAR-MC1 as Armv8-M Mainline. The accompanying family specifications report 512 KB RAM and embedded flash options that vary by model. Exact flash capacity, CPU clock, memory map, usable RAM and system partitions on the sampled `IHC3` remain unverified. [Bestechnic interview and family specifications](https://www.52audio.com/archives/112035.html) · [Arm China processor manual](https://www.armchina.com/webarm/arm/material/download/profile/resource/2024/10/12/9ab28b1f-e1bc-4df3-b806-55478218b56d.pdf) |
| Audio DSP | The same launch interview describes vendor SDK algorithms for hybrid ANC and call noise reduction. The exact DSP core, DSP memory, audio DMA paths and route-control logic of this SKU remain unverified. The chip marking cannot tell us how the production firmware allocates its audio resources. [Bestechnic interview](https://www.52audio.com/archives/112035.html) |

The FCC site did not return the attachments to the research environment. The mirror copies matched the SHA-256 values listed for the exhibits before image inspection. The published photographs contain additional package codes and board markings. The research retains only the part marking and page references.

## SDK and target selection

| Target | Development path and limits |
| --- | --- |
| Redmi Buds 6 Lite / BES2600IHC3 | The vendor describes a turnkey SDK for the family. A publicly licensed IHC3 SDK, board support for this Xiaomi model, accepted custom image format and recovery image could not be verified. Start with an authorized vendor SDK and the matching board documentation if access becomes available. [Bestechnic interview](https://www.52audio.com/archives/112035.html) |
| BES2600WM evaluation board | OpenHarmony publishes BES2600 adaptation code. OpenVela documents the BEST2003 evaluation board and specifies BES2600WM-AX4F for that port. OpenVela's vendor component states separate proprietary terms. This material supports evaluating an authorized WM board, and provides no evidence of IHC3 board or image compatibility. [OpenHarmony BES adaptation](https://github.com/openharmony/device_soc_bestechnic) · [OpenVela BES vendor support and terms](https://github.com/open-vela/vendor_bes#license) |
| Original ESP32 / LyraT v4.3 | ESP-IDF exposes Classic A2DP Sink and HFP Hands-Free roles. LyraT uses an ESP32-WROVER-E and an ES8388 stereo ADC/DAC for a wired full-duplex experiment. The upstream examples establish API availability, and simultaneous playback and uplink still require measurement. This board is the reference target for the independent implementation. [ESP-IDF A2DP Sink](https://github.com/espressif/esp-idf/tree/v5.5/examples/bluetooth/bluedroid/classic_bt/a2dp_sink) · [ESP-IDF HFP Hands-Free](https://github.com/espressif/esp-idf/tree/v5.5/examples/bluetooth/bluedroid/classic_bt/hfp_hf) · [LyraT hardware reference](https://docs.espressif.com/projects/esp-adf/en/latest/multimedia-boards/dev-boards/board-esp32-lyrat-v4.3.html) |

## Overtooth Duplex uplink

The embedded draft-1 implementation carries mono Opus over RFCOMM on the same ACL link as A2DP. It uses the existing 48 kHz audio engine and its 16 kHz mic output. The portable session can also run the separate HFP research path. See the [Duplex contract](duplex/INTERFACE.md), [Phase 3 results](duplex/PHASE3.md) and [LyraT hardware trial](lyrat/README.md).

Phase 4 integrates the same core on [Raspberry Pi 4](linux/README.md) with an independent ALSA microphone clock and a headset-profile-free A2DP playback graph. [Verification status](linux/PHASE4.md)

## Routing design and implementation

```mermaid
flowchart LR
    A[Decoded stereo PCM] --> B[Timestamped jitter buffer and sample-rate conversion]
    B --> C[Stereo playback and optional mono overlay]
    D[Optional 48 kHz mono overlay] -.-> C
    C --> F[48 kHz stereo codec playback]
    G[48 kHz codec mic capture] --> H[DC removal and anti-alias filtering]
    H --> I[8 or 16 kHz mono uplink]
    I --> J[Backend PCM framing]
    J --> K[Voice encoder or verified SDK PCM input]
```

The C implementation processes one 10 ms block of signed 16-bit PCM at a 48 kHz codec clock. It preserves left and right music samples independently at unity gain with the overlay disabled. The optional downlink adds the same mono voice signal to both channels at one quarter gain and counts saturated samples. The microphone is routed independently through DC removal and a fixed-point FIR, then decimated to 8 kHz or 16 kHz. Closing the voice route clears pending mic state. The core uses caller-owned buffers and no heap.

The portable session handles timestamped 44.1 or 48 kHz stereo PCM, converts it to the codec rate and corrects source-clock drift against the jitter-buffer target. The uplink framer groups microphone samples at the backend's selected PCM cadence. Physical Bluetooth and codec adapters, the HFP downlink converter and acoustic echo cancellation remain integration work. On ESP32, paired standard-mode I2S RX and TX share their clock and slot configuration. A voice event should change the mic/uplink state without reconfiguring or restarting the codec clock. [Espressif full-duplex I2S documentation](https://docs.espressif.com/projects/esp-idf/en/release-v5.5/esp32/api-reference/peripherals/i2s.html#full-duplex)

| Microphone output | FIR | Rate and group delay |
| --- | --- | --- |
| 8 kHz | 159-tap Blackman low-pass, 3.2 kHz cutoff | 80 samples per block, 1.65 ms FIR group delay |
| 16 kHz | 111-tap Blackman low-pass, 6.5 kHz cutoff | 160 samples per block, 1.15 ms FIR group delay |

These are FIR group delays. Queues, block scheduling and wireless transport contribute additional latency. The FIRs require about 1.27 and 1.78 million tap multiplications per second respectively. Coefficients occupy 540 bytes. A complete set of PCM block buffers including optional voice downlink occupies 6,080 bytes before caller queues, DMA and codec/BT memory. Target utilization and acoustic performance still require measurement.

## Reproduce the proof

The [night research results](RESULTS.md) cover the integrated sample-rate converter, transport buffer, HAL and device profile tests. The initial DSP-only results below remain useful as a baseline.

From this directory with Python 3.13 and Zig 0.15.2:

```powershell
py -3.13 design_mic_filters.py --check
$proof = Join-Path $env:TEMP 'overtooth-earbud-verify.exe'
zig cc -std=c11 -Wall -Wextra -Wconversion -Werror -O2 audio_router.c verify_audio.c -o $proof
& $proof
```

On the Windows host, four one-second synthetic tone runs preserved all 48 kHz stereo samples while the mic path was active. A 1 kHz mic tone remained within the test gain tolerance. Rejection at the selected alias test tones was 72.7 dB at 5 kHz for the 8 kHz output and 75.0 dB at 10 kHz for the 16 kHz output, relative to the respective 1 kHz result. The harness also verified mixing gain, clipping at both rails, behavior without media, and mic history clearing across close and reopen. These are deterministic digital tests using synthetic data. The Q15 FIR response, sampled on a 25 Hz grid, stayed within 0.03 dB from 300 Hz to 2.5 kHz or 5.5 kHz respectively. The maximum stopband levels from the respective output Nyquist frequencies to 24 kHz were -66.9 dB and -67.3 dB. The C core also compiled as a freestanding Armv8-M-class object using a Cortex-M33 compiler target, which checks C portability to the ISA class used by STAR-MC1.

For the ESP32 benchmark, use an ESP-IDF 5.5 development shell and run the build-only commands below from this directory. The same C core processes in-memory signals and reports the block times over the development console. The app does not initialize audio peripherals or Bluetooth.

```text
idf.py -C esp32 set-target esp32
idf.py -C esp32 build
```

The initial DSP-only build was verified with PlatformIO Core 6.2.0 and Espressif32 platform 6.12.0, which uses ESP-IDF 5.5.0. The equivalent build command is `pio run --project-dir esp32`. The build reported 17,044 bytes of static RAM and 182,657 bytes of used program flash. These totals are for the benchmark image without Bluetooth and codec drivers.

In the initial DSP-only experiment, Espressif QEMU for ESP32 (9.0.0, Espressif build 20240606) booted that image from a temporary virtual flash. In each of the two 100-block runs the benchmark checked stereo sample equality and output counts. It produced 8,000 mic samples in the 8 kHz run and 16,000 in the 16 kHz run, then printed the success marker. Physical deadlines, DMA and radio scheduling remain unmeasured.

The current bench exercises the complete portable PCM pipeline and uses a synthetic HAL. With Espressif's QEMU tool installed in the ESP-IDF shell, run the simulator after the native IDF build:

```text
idf.py -C esp32 qemu monitor
```

[Espressif QEMU setup and virtual flash documentation](https://docs.espressif.com/projects/esp-idf/en/v5.5.4/esp32/api-guides/tools/qemu.html)

## Authorized flashing and recovery

- **Redmi Buds 6 Lite.** Xiaomi's documented reset clears pairing records and returns the earbuds to pairing mode. Xiaomi documents stock online firmware upgrades through the Xiaomi Earbuds app. A supported custom flash procedure, stock rollback image and recovery from a failed boot remain unverified. Treat the reset as pairing recovery. Any experiment on this model requires vendor-supported image loading and a recovery method applicable to both buds and the exact revision. [Xiaomi reset instructions](https://www.mi.com/ph/support/faq/details/KA-242943/) · [Xiaomi product page](https://www.mi.com/uk/product/redmi-buds-6-lite/)
- **Reference development board.** Espressif documents the LyraT USB-UART download interface and BOOT/RESET entry to the ROM loader. For a physical trial, first verify the exact board revision, boot mode, flash configuration and a known-good baseline image for that board. Keep the baseline image and generated flash arguments together so the original state can be restored by the documented loader. Confirm the procedure and obtain approval for the specific board and image before writing. [LyraT hardware reference](https://docs.espressif.com/projects/esp-adf/en/latest/multimedia-boards/dev-boards/board-esp32-lyrat-v4.3.html) · [Espressif boot mode](https://docs.espressif.com/projects/esptool/en/latest/esp32/advanced-topics/boot-mode-selection.html) · [ESP-IDF build and flash arguments](https://docs.espressif.com/projects/esp-idf/en/release-v5.5/esp32/api-guides/build-system.html#flash-arguments)

## Hardware experiment

Start with wired 48 kHz I2S playback and capture on the reference board. Record a stereo-only control, a mic-only control, and a simultaneous run using independent left/right tones and a separate mic stimulus at safe levels. Capture receive/transmit DMA underruns, mic sample counts, clipping and maximum processing time across at least 60 seconds per run. Connect A2DP and HFP after the wired path passes. Use a host that keeps delivering stereo during eSCO as the experimental control, then test consumer OS hosts separately. This distinguishes host policy from the sink routing and hardware. In the radio test, log link establishment, continued A2DP delivery, decoded microphone samples and physical left/right output as separate measurements. A production TWS follow-up also needs inter-ear synchronization, the ANC/transparent-mode paths and device power measurements.
