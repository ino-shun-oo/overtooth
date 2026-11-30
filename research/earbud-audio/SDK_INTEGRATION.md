# SDK integration and device evidence

## First reference and comparison products

The Redmi Buds 6 Lite certificate photographs identify `BES2600IHC3`; the single lab unit's Bluetooth company identifier matches Bestechnic. Original teardowns also show the `IHC3` marking in Redmi Buds 4 Youth Edition and OnePlus Buds Ace. This makes them useful comparison products for isolating product policy from SoC constraints. Chip identity alone supplies no evidence of compatible firmware, grants, flash layouts, calibration, or behavior during eSCO. [Redmi Buds 6 Lite FCC exhibit](https://fccid.io/2AFZZM2349E1/Internal-Photos/Interal-Photos-part1-7395173.pdf#page=7) · [Redmi Buds 4 teardown](https://www.52audio.com/archives/149168.html) · [OnePlus Buds Ace teardown](https://www.52audio.com/archives/151095.html)

BES2600WM-AX4F has documented evaluation support in OpenVela and a different application/MCU subsystem in the manufacturer's specification. The public vendor repository states separate permission terms. Treat its audio DMA, debug and programming support as evidence for that evaluation board. A public licensed IHC3 SDK, approved Redmi engineering firmware and signed recovery image remain open. [Bestechnic BES2600WM](https://www.bestechnic.com/en/article/56/69.html) · [OpenVela hardware scope and license](https://github.com/open-vela/vendor_bes#license) · [OpenHarmony BES adaptation](https://github.com/openharmony/device_soc_bestechnic)

The current independent backend candidate is original ESP32 with LyraT 4.3. Zephyr documents Classic A2DP Sink and HFP Hands-Free on the i.MX RT1170 evaluation kit. It is a second independent candidate for comparison once codec, radio and board access are available. The upstream samples establish those roles individually. The simultaneous route, SDK and radio version, physical codec, and scheduler budget require a compatibility test for each backend. [Espressif LyraT hardware](https://docs.espressif.com/projects/esp-adf/en/latest/multimedia-boards/dev-boards/board-esp32-lyrat-v4.3.html) · [Zephyr Classic samples](https://docs.zephyrproject.org/latest/samples/bluetooth/classic/index.html) · [Zephyr Hands-Free sample](https://docs.zephyrproject.org/latest/samples/bluetooth/classic/handsfree/README.html)

## ESP-IDF 5.5 Bluetooth mapping

| SDK boundary | Overtooth adapter |
| --- | --- |
| A2DP connection or codec event | Validate a stereo SBC configuration at 44.1 or 48 kHz and start a new media generation. Capture codec choice and state transitions separately from packet delivery. |
| A2DP audio callback | The installed 5.5 header exposes encoded data, frame count, and initial timestamp. Use a bounded mailbox to move ownership to a decoder task. Decode SBC there, send timestamped interleaved PCM to the session's single owner, and release the SDK buffer exactly once even on drop. The older decoded PCM callback and the 5.5 encoded callback have different contracts. |
| HFP audio-state event | Map the negotiated CVSD or mSBC path to 8 or 16 kHz only after the chosen board backend verifies concurrent capture and playback. Track the eSCO handle and negotiated frame size across reconnects. HFP voice changes the mic route and leaves media generation and DAC timing alone. |
| HFP Voice over HCI | Use the portable PCM framer at the codec boundary. Map negotiated timing to the encoder input length, then frame the output for the SDK. The mock uses 7.5 ms PCM groups. Actual CVSD/mSBC payload format, preferred buffer size and ownership still require verification against the chosen SDK and controller. |
| Shared-clock I2S RX/TX | Keep both codec channels on a fixed 48 kHz clock and run the PCM session at the DAC cadence. Keep ADC overrun, DAC underrun and radio loss as separate counters. |

[ESP-IDF 5.5 A2DP header](https://github.com/espressif/esp-idf/blob/v5.5/components/bt/host/bluedroid/api/include/api/esp_a2dp_api.h) · [ESP-IDF 5.5 HFP header](https://github.com/espressif/esp-idf/blob/v5.5/components/bt/host/bluedroid/api/include/api/esp_hf_client_api.h) · [ESP-IDF full-duplex I2S](https://docs.espressif.com/projects/esp-idf/en/release-v5.5/esp32/api-reference/peripherals/i2s.html#full-duplex) · [Bluetooth SIG A2DP](https://www.bluetooth.com/wp-content/uploads/Files/Specification/HTML/a2dp_v1-4-1_1752513648/A2DP_v1.4.1/out/en/index-en.html)

The generic PCM session and the ESP32 synthetic benchmark are implemented. The physical codec and SDK callbacks above are an integration contract. Bluetooth scheduling is independent of the DSP benchmark. Keep the proof based on observed packet delivery, decoded audio and measured speaker output.

## Overtooth Duplex ESP32 backend

The portable [draft-0 uplink](duplex/INTERFACE.md) adds an RFCOMM data path alongside A2DP. Keep 48 kHz capture, playback and 16 kHz mic decimation in the audio task. Pass a complete block or a missing-block event to the codec owner over a bounded mailbox. The Bluetooth task handles congestion and write completion without running the codec or blocking a DMA deadline.

| ESP-IDF 5.5 hook | Backend work and verification |
| --- | --- |
| A2DP encoded sink callback | Accept supported SBC configurations and decode into the timestamped PCM media queue. Track stereo independently of the mic stream. |
| SPP callback server | Start RFCOMM with `esp_spp_start_srv_with_cfg`. Require link authentication and encryption and bind the channel to an explicitly authorized peer. Identify each open with a distinct connection lifetime. |
| SDP raw record | Register the 128-bit OTD service UUID with the assigned RFCOMM channel using `esp_sdp_create_record`. The matching Bluedroid source implements raw creation. Verify the UUID byte order and assigned channel by host discovery. |
| `ESP_SPP_DATA_IND_EVT` | Copy bounded data while SDK storage is valid and parse it on the protocol owner. A valid START enables capture. STOP and disconnect drop application-queued PCM and encoded audio. |
| `esp_spp_write`, `ESP_SPP_WRITE_EVT` and `ESP_SPP_CONG_EVT` | Use one bounded in-flight copy and await completion and clearance of congestion before another write. Frames already accepted by the SDK may finish in flight after STOP. The receiver can discard residual frames. |
| Concurrent I2S and Bluetooth | Keep ADC/DAC DMA on the same 48 kHz clock. After wired verification, measure A2DP with the 50 and 100 packet/s uplinks. Record stack peaks, scheduling gaps, and packet loss by layer. |

The physical adapter, runtime authorization, board SDP discovery, and scheduling under real radio and DMA load remain open. BES2600IHC3 requires an authorized SDK and board package. A second SoC can reuse the portable protocol if its backend demonstrates Classic A2DP and RFCOMM on one ACL connection.

[ESP-IDF SPP header](https://github.com/espressif/esp-idf/blob/v5.5/components/bt/host/bluedroid/api/include/api/esp_spp_api.h) · [ESP-IDF SDP header](https://github.com/espressif/esp-idf/blob/v5.5/components/bt/host/bluedroid/api/include/api/esp_sdp_api.h) · [ESP-IDF SDP raw record implementation](https://github.com/espressif/esp-idf/blob/v5.5/components/bt/host/bluedroid/btc/profile/std/sdp/btc_sdp.c)
