# Known issues

Open problems as of 1 December 2026. Each links to the record that describes it. GitHub issues track the ones being worked on.

| Area | Issue | Record |
| --- | --- | --- |
| Raspberry Pi | AAC-LC: the Pi negotiates MPEG-2 AAC-LC and PipeWire links FL→FL and FR→FR, but left and right are not heard separately. A Windows FFmpeg round trip keeps them separate, so the Android encoder and FDK AAC decoder are untested suspects. P4.5 is on hold | [PHASE4 P4.5](../research/earbud-audio/linux/PHASE4.md#p45-aac-lcの左右分離) |
| Raspberry Pi | Uplink started 46 s after the trial began in the HCI-monitored run. The first RFCOMM attempt ended with an I/O error; BlueZ logged `ENOTCONN` on disconnect. Cause unknown | [PHASE4 start delay](../research/earbud-audio/linux/PHASE4.md#上り開始遅れの切り分け) |
| Raspberry Pi | A left-only video was heard on the right speaker, while a channel-isolated WAV was not. The tap right after SBC decoding returned no samples, so the mixing point is unknown | [PHASE4 P4.2](../research/earbud-audio/linux/PHASE4.md#2026-12-01-sbc再生復旧と左右分離) |
| Raspberry Pi | The Pi asks for service authorization on every connection; the SDK's 8-second default wait is too short when a person has to approve | [Phase 7 §2.1](../research/duplex-arch/results/2026-12-01-phase7.md) |
| Link | Arrival stalls of 80–255 ms on the PC-to-phone route, in clusters of a few seconds, with and without music. Cause not isolated | [Phase 5 §6.2](../research/duplex-arch/results/2026-12-01-phase5.md) |
| Link | The 5 ms mode cannot meet "under 0.01 % silence" on links that stall (simulation: 0.04–0.19 %) | [Phase 5 §6.1](../research/duplex-arch/results/2026-12-01-phase5.md) |
| SDK | No public API to extend the connection wait for earbuds that need approval | [Phase 7 §2.1](../research/duplex-arch/results/2026-12-01-phase7.md) |
| SDK | With two Overtooth devices paired, Android routes media to the one connected last, which can differ from the microphone the app selected | [Phase 7 §2.1](../research/duplex-arch/results/2026-12-01-phase7.md) |
| Showcase | Calls end after about 5 s of silence from the peer and are not redialed automatically. Calls are unencrypted (demo only) | [Phase 6 §3](../research/duplex-arch/results/2026-12-01-phase6.md) |
| Measurement | `airtime.py` assumes 69 music packets per second; hardware showed 43 | [NEXT](../research/duplex-arch/NEXT.md) |
| Firmware | The LyraT firmware has not been run on the board; the commercial reference earbud has no authorized SDK or recovery path | [Phase 3 (embedded)](../research/earbud-audio/duplex/PHASE3.md) |

Not measured yet, and therefore not claimed: one-hour and longer runs, phone and Pi power, acoustic end-to-end latency, listening quality of concealment, phone-to-phone calls, other phones and Android versions.
