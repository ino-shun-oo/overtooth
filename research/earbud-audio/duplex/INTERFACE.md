# Overtooth Duplex draft 1 at the earbud boundary

The host's Python protocol module, Android app and firmware requirements are the independent draft-1 reference. Its HELLO wire version remains 0. The firmware binds one authorized RFCOMM channel alongside an independent A2DP sink. The SDP service UUID remains `0f7e0001-4f54-4455-504c-455800000000`.

| Message | Direction | Body |
| --- | --- | --- |
| HELLO `01` | Host to earbud | `{"v":0}` |
| HELLO `01` | Earbud to host | Version and Opus configurations in host order 20, 10, 40 ms |
| START `02` | Host to earbud | One offered configuration, including `codec`, `rate`, `frame_ms` and `bitrate` |
| AUDIO `10` | Earbud to host | One mono Opus frame at 16 kHz and 24 kbit/s CBR |
| STOP `03` | Host to earbud | Empty body |
| PING `04` | Host to earbud | JSON object with unsigned `id` |
| PONG `05` | Earbud to host | The same `id` and a `pos` value in 16 kHz samples. While stopped `pos` is `null` |

RFCOMM adds a two-byte little-endian byte count excluding the prefix. The eight-byte header is type, flags, sequence modulo 2¹⁶ and timestamp modulo 2³², with multi-byte fields in little-endian order. The timestamp counts samples at 16 kHz. The 10, 20 and 40 ms modes yield 30, 60 and 120 Opus payload bytes. Controls accept the specified keys in any order and JSON whitespace. The parser rejects duplicate, missing, unknown or unsupported keys and bounds each incoming packet at 256 bytes excluding the prefix. A malformed length closes the RFCOMM session.

The host speaks first. A valid START after HELLO arms capture. STOP or disconnect disarms capture and discards queued audio and partial PCM. A second START while active is rejected. A new session begins at sequence and timestamp zero. The first transmitted audio and the first after a skipped sequence carry flag bit 0. Sequence advances for missing capture, overwritten input and output, and failed encoding. The reset flag indicates a discontinuity, including when a queued packet was lost. Starting a session reinitializes the encoder.

The PCM producer supplies 10 ms blocks after 48 kHz capture and decimation. Missing blocks still advance the capture clock. PONG samples that clock at the last complete 10 ms block, independently of how many packets have left the queue. PONG is prioritized over audio and retains only the latest unsent response. The first captured sample time can travel alongside a PCM frame and its encoded packet so the backend can discard expired unsent audio. Encoding and transport writes run outside the DMA task. One task owns the protocol state. The backend filters stale events, bounds handoff queues and retains any in-flight transport buffer until write completion.

The 40 ms mode is intended for throughput comparison. Its frame duration alone exceeds the 30 ms capture-to-submit target. RFCOMM is the integration target. Optional L2CAP and multi-packet aggregation remain separate experiments.

The independent input snapshot SHA-256 values are `060f2714d028654d3c939e7c736ca0cf25fe71bae736088e3832bd072b48a107` for the Python module, `2e8d3c1aa5476314333be9b4e0fc44f93fb8a530100a8710f7c788276f8aef4c` for firmware requirements and `726e5fc378ac3e6509e8ce77b9810778627d737054de6db0bffb4e233424043e` for the Android `Main.java`.
