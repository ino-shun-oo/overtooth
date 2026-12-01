# Overtooth Duplex Phase 3

1. 最新ホストに合わせて PING/PONG と 10 / 20 / 40 ms の Opus を実装した。LyraT v4.3 用の SBC・AAC-LC とマイク上りを含むファームウェアを用意した。
2. 独立したホストから設定、復号、STOP、再接続を検証した。SBC・AAC-LC の両方で仮想 A2DP と RFCOMM を同じ ACL 接続で通した。
3. 実基板の起動、実マイク、Android 実機との無線動作、30 ms 目標と実機負荷は未計測。Redmi の書き込み・復旧権限と手順は未確定。
4. Owner の承認後、LyraT の有線対照試験を行い、直後の統合マイルストーンを独立した Android ホストとの相互接続に置く。[機材・接続手順](../lyrat/README.md)

## Protocol and virtual interoperability

The host's Android source uses the secure RFCOMM socket API, a fixed service UUID, HELLO wire version 0, advertised codec indexes, and PING once per second during capture. The [updated interface](INTERFACE.md) follows its observed message formats and the host's 20, 10, 40 ms offer order. PONG reports the session-relative capture clock at 16 kHz and returns null when idle. START re-arms a new stream lifetime. A reconnect needs a new HELLO. Timeout accounting distinguishes capture misses, overwrite, expiry and write failures.

The independent host test generated the controls and decoded the C endpoint's Opus in all three modes. The stereo processing engine continued for all 96 ticks including STOP, an attempted START before a new HELLO, and a second authorized connection. The LocalLink integration test negotiated SDP and RFCOMM and delivered 32 stereo AVDTP packets and 30 mic Opus packets per codec. SBC and AAC-LC were separate A2DP sessions. The AAC fixture used an A2DP RTP LATM payload, then decoded the received audio through PyAV. The C endpoint used a synthetic equivalent PCM downlink. The fixtures observed zero synchronous audio links. Runtime link authentication and encryption remain board test items.

Windows ran strict C and UBSan checks. Length parsing, fragmented and coalesced messages, 16-bit sequence and 32-bit timestamp wrap, stale send expiry, and old audio after reconnection were covered. The saved UART log parser passed two unit tests. See [Phase 2 reproduction](RESULTS.md#reproduction). The optional stress count is a multiple of four so each mode ends on a frame boundary.

The phase-3 stress test ran 264,000 synthetic 10 ms stereo ticks, or 44 minutes of simulated audio per mode. Every run kept all stereo ticks without a media underrun or overrun. User-space capture and transport stalls were injected deliberately. Their counts explain every gap and the 40 ms mode crossed the sequence wrap.

| Frame mode | Delivered | Capture gaps | PCM overwritten | Encoded packets overwritten |
| --- | --- | --- | --- | --- |
| 10 ms | 251,107 | 312 | 701 | 11,880 |
| 20 ms | 126,568 | 156 | 260 | 5,016 |
| 40 ms | 64,286 | 78 | 52 | 1,584 |

## Target-specific implementation

The board uses 48 kHz stereo I2S RX/TX, 16 kHz microphone DSP, fixed-point Opus, A2DP external SBC/AAC decoding, authorized RFCOMM and an SDP service with the host UUID. The original ESP32 has a separate audio task, media decoder task, and serialized Opus/RFCOMM task. This structure lets A2DP continue while the microphone queue is congested. Buffers are bounded and only one accepted SPP write is in flight. The ACL-triggered AVDTP fallback waits two seconds so the remote host can initiate normally.

The transport uses a 30 ms age threshold before SDK submission for 10 / 20 ms modes and counts discarded packets. The 40 ms control uses a separate 60 ms budget. There is no measured hardware deadline yet. I2S timestamp estimates, SPP write completion, the Android receiving clock and the RF delivery timestamp measure different stages. The [measurement procedure](../lyrat/README.md#遅延と処理負荷の記録) keeps the endpoints explicit and requires the stale-drop rate alongside the duration statistics.

ESP-IDF 6.1.1 and managed codec versions are pinned. The board backend uses Espressif-specific codec binaries. The common C protocol and DSP remain reusable with a different SoC's decoder, audio I/O and transport. [Development-board build and dependencies](../lyrat/README.md#ビルド) · [BES2600IHC3 manufacturer research](../lyrat/BES2600IHC3.md)

The final image built with ESP-IDF 6.1.1 and Espressif Xtensa GCC 15.2. It contains 1,068,288 bytes in a 1,536,000-byte app partition. The move to PSRAM reduced the linker-reported internal static DRAM from 116,343 to 55,864 bytes, with 60,852 bytes of static SPI DRAM. This is a static link measurement. Hardware timing, free heap after pairing, and the cache cost of using PSRAM remain open. The compiled wired image and its Espressif dependencies are held outside Git. The image SHA-256 is `7fdd93cee1e9938824753bbb16d086ca96ac256c7e6fe924c22a200267848073`.

The updated protocol and Opus wrapper also compiled for Cortex-M33 with a soft-float Arm EABI. This was a compile-only portability check. The signed factory image, approved loader and board-specific recovery process for the BES2600IHC3 reference remain outstanding.
