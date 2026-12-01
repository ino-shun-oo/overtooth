# Overtooth Duplex protocol

This page summarizes **draft 1**. The normative text is the Japanese specification [research/duplex-arch/PROTOCOL.md](../research/duplex-arch/PROTOCOL.md). The earbud-side reading of the same contract is [research/earbud-audio/duplex/INTERFACE.md](../research/earbud-audio/duplex/INTERFACE.md). Where the two differ, the specification wins and the difference is a bug.

## Transport

- RFCOMM on the same ACL link as A2DP. No SCO or eSCO.
- SDP service class UUID `0f7e0001-4f54-4455-504c-455800000000`.
- Each packet is preceded by a 2-byte little-endian length that does not count itself.
- An L2CAP variant (PSM `0x1055`) exists for experiments only.

## Packet

An 8-byte little-endian header followed by the payload.

| Bytes | Field |
| --- | --- |
| 0 | Type |
| 1 | Flags. For AUDIO, bit 0 means "discontinuity before this frame" (session start or after a gap) |
| 2–3 | Sequence number (AUDIO only), wraps at 65,536 |
| 4–7 | Timestamp (AUDIO only): first sample of the frame at 16 kHz, wraps at 2³² |
| 8– | Payload |

| Type | Name | Direction | Payload |
| --- | --- | --- | --- |
| `0x01` | HELLO | host → earbud | `{"v":0}` |
| `0x01` | HELLO | earbud → host | `{"v":0,"codecs":[…]}`, offered configurations in order 20, 10, 40 ms |
| `0x02` | START | host → earbud | One entry of `codecs`, unchanged |
| `0x03` | STOP | host → earbud | Empty |
| `0x04` | PING | host → earbud | `{"id":n}` |
| `0x05` | PONG | earbud → host | `{"id":n,"pos":p}`, captured samples at 16 kHz, or `null` while stopped |
| `0x10` | AUDIO | earbud → host | One Opus frame |

Control payloads are UTF-8 JSON.

## Session

1. The host opens RFCOMM and sends HELLO. The host speaks first.
2. The earbud answers with HELLO and its configurations.
3. The host sends START with one configuration. AUDIO starts at sequence 0, timestamp 0.
4. The host sends PING when it needs a clock reference (the Android implementations send one per second).
5. STOP or closing the channel stops audio. A new START restarts at sequence 0. After a disconnect, start again from HELLO.

## Audio

Opus, 16 kHz, mono, 24 kbit/s constant bitrate. Required frame lengths are 10, 20 and 40 ms (30, 60 and 120 bytes). A 5 ms low-delay configuration exists on the PC earbud role only.

## Interoperability evidence

| Pair | Evidence |
| --- | --- |
| C endpoint × Python reference host | Desk test, all three modes |
| C endpoint × Android measurement app | Over the air, all three modes, no sequence gaps, 1 kHz tone decoded |
| Python PC earbud role × Android app | Over the air, many runs ([Phase 3](../research/duplex-arch/results/2026-11-30-phase3.md), [Phase 4](../research/duplex-arch/results/2026-11-30-phase4.md)) |
| Raspberry Pi endpoint × Android measurement app and SDK | Over the air with SBC music ([Pi Phase 4](../research/earbud-audio/linux/PHASE4.md), [Phase 7](../research/duplex-arch/results/2026-12-01-phase7.md)) |
| SDK × reference byte sequences | 11 packet vectors and the C endpoint's recorded replies, on the JVM |

Draft 1 has no version negotiation beyond `v`, no authentication of its own (it relies on the RFCOMM link's pairing, authentication and encryption), and no downlink audio. These are open design questions, tracked in the [roadmap](../ROADMAP.md).
