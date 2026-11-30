"""Overtooth Duplex (OTD), draft 0: a microphone uplink that rides on the ACL link next to A2DP.

Why: on the earbuds studied in ../a2dp-mic, the mere existence of an SCO/eSCO link makes the earbud
stop rendering A2DP. HFP offers no other way to carry the microphone. OTD carries it as ordinary
data on the ACL link instead, so no synchronous link is ever created. The hypothesis (untested on any
earbud) is that an audio path which switches on "an SCO link exists" then has no reason to switch.
The downlink stays plain A2DP, so a device with OTD still plays music from any phone; the microphone
needs an app or driver on the phone that speaks OTD.

This module is transport-agnostic: packet format, uplink codec, and the receive-side jitter buffer.

Wire format (little endian), one L2CAP SDU per packet:

    byte 0      type      0x01 HELLO   0x02 START   0x03 STOP   0x04 PING   0x05 PONG   0x10 AUDIO
    byte 1      flags     AUDIO: bit0 = first packet after a gap (decoder should reset)
    bytes 2-3   sequence  AUDIO: +1 per packet, wraps at 65536
    bytes 4-7   timestamp AUDIO: index of the first sample in the packet, at the codec sample rate
    bytes 8-    payload   HELLO/START: UTF-8 JSON;  AUDIO: one codec frame

The host speaks first: HELLO (host -> earbud) with its version, answered by HELLO (earbud -> host)
listing what the earbud can do. START (host -> earbud) picks one configuration; AUDIO then flows
earbud -> host until STOP. The earbud never sends anything it was not asked for. (An earlier draft had
the earbud greet as soon as the channel opened; in simulation that greeting reached the host before
the host had a receiver installed and was lost.)
"""
from __future__ import annotations

import json, struct
from dataclasses import dataclass

import numpy as np

PSM = 0x1055                 # dynamic PSM (odd low byte, even high byte), not assigned to anything
VERSION = 0
HELLO, START, STOP, PING, PONG, AUDIO = 0x01, 0x02, 0x03, 0x04, 0x05, 0x10
HEADER = struct.Struct("<BBHI")
FLAG_RESET = 0x01


@dataclass
class Packet:
    type: int
    flags: int = 0
    sequence: int = 0
    timestamp: int = 0
    payload: bytes = b""

    def to_bytes(self) -> bytes:
        return HEADER.pack(self.type, self.flags, self.sequence & 0xFFFF, self.timestamp & 0xFFFFFFFF) + self.payload

    @classmethod
    def from_bytes(cls, data: bytes) -> "Packet":
        if len(data) < HEADER.size:
            raise ValueError("short OTD packet")
        t, f, s, ts = HEADER.unpack_from(data)
        return cls(t, f, s, ts, bytes(data[HEADER.size:]))

    @classmethod
    def control(cls, type_: int, **fields) -> "Packet":
        return cls(type_, payload=json.dumps(fields, separators=(",", ":")).encode())

    def json(self) -> dict:
        return json.loads(self.payload or b"{}")


class OpusUplink:
    """Opus, mono, constant frame duration. Thin wrapper over libopus through PyAV."""

    def __init__(self, sample_rate=16000, frame_ms=10, bitrate=24000, app="voip", fec=0, loss=0):
        """app: "voip" (6.5 ms look-ahead, can carry redundancy) or "lowdelay" (2.5 ms look-ahead, none).
        fec=1 asks the encoder to put a low-rate copy of each frame into the next packet; `loss` is the
        loss percentage it should plan for (it adds the copy only if this is above zero)."""
        import av
        self.av, self.sample_rate, self.frame_ms, self.bitrate = av, sample_rate, frame_ms, bitrate
        self.app, self.fec, self.loss = app, fec, loss
        self.frame_samples = sample_rate * frame_ms // 1000
        self.enc = av.CodecContext.create("libopus", "w")
        self.enc.sample_rate, self.enc.layout, self.enc.format, self.enc.bit_rate = sample_rate, "mono", "s16", bitrate
        self.enc.options = {"frame_duration": str(frame_ms), "application": app, "vbr": "off"}
        if fec:
            self.enc.options = {**self.enc.options, "fec": "1", "packet_loss": str(loss or 10)}
        self.dec = av.CodecContext.create("libopus", "r")
        self.dec.sample_rate, self.dec.layout = sample_rate, "mono"
        self.resample = av.AudioResampler(format="s16", layout="mono", rate=sample_rate)
        self._pts = 0
        self._last = np.zeros(self.frame_samples, np.int16)

    def describe(self) -> dict:
        out = {"codec": "opus", "rate": self.sample_rate, "frame_ms": self.frame_ms, "bitrate": self.bitrate}
        if self.app != "voip":
            out["app"] = self.app
        if self.fec:
            out["fec"] = 1
        return out

    def encode(self, pcm: np.ndarray) -> list[bytes]:
        """One frame of int16 samples in, zero or more codec frames out (libopus may buffer the first)."""
        frame = self.av.AudioFrame.from_ndarray(np.ascontiguousarray(pcm, np.int16).reshape(1, -1), format="s16", layout="mono")
        frame.sample_rate, frame.pts = self.sample_rate, self._pts
        self._pts += len(pcm)
        return [bytes(p) for p in self.enc.encode(frame)]

    def decode(self, data: bytes | None) -> np.ndarray:
        """A codec frame in, int16 samples out. `None` means the frame was lost: conceal it."""
        if data is None:
            self._last = (self._last * 0.5).astype(np.int16)        # repeat the last frame, fading
            return self._last.copy()
        # libopus always decodes at 48 kHz, whatever the encoder was fed: bring it back to our rate
        out = [r.to_ndarray().reshape(-1) for f in self.dec.decode(self.av.Packet(data)) for r in self.resample.resample(f)]
        if not out:
            return np.zeros(self.frame_samples, np.int16)
        pcm = np.concatenate(out)
        self._last = pcm[-self.frame_samples:].copy()
        return pcm


class JitterBuffer:
    """Reorders by sequence number and releases one frame per tick, `depth` frames behind the newest.

    Radio links deliver in bursts: a packet that is retransmitted arrives late, then several arrive
    at once. Holding a few frames back turns that into a steady stream at the cost of latency.
    """

    def __init__(self, depth=2):
        self.depth, self.frames, self.next = depth, {}, None
        self.received = self.lost = self.late = self.duplicate = 0

    def push(self, sequence: int, payload: bytes):
        if self.next is not None and ((sequence - self.next) & 0xFFFF) >= 0x8000:
            self.late += 1                                           # already played or concealed
            return
        if sequence in self.frames:
            self.duplicate += 1
            return
        self.frames[sequence] = payload
        self.received += 1
        if self.next is None:
            self.next = sequence

    def ready(self) -> bool:
        return self.next is not None and len(self.frames) > self.depth

    def pop(self) -> bytes | None:
        """The next frame in order, or None if it never arrived."""
        payload = self.frames.pop(self.next, None)
        if payload is None:
            self.lost += 1
        self.next = (self.next + 1) & 0xFFFF
        return payload


def selftest():
    codec = OpusUplink()
    t = np.arange(codec.sample_rate) / codec.sample_rate
    voice = (0.3 * np.sin(2 * np.pi * 220 * t) * (0.5 + 0.5 * np.sin(2 * np.pi * 3 * t)) * 32767).astype(np.int16)
    jb, out, seq = JitterBuffer(depth=2), [], 0
    sizes = []
    for i in range(0, len(voice) - codec.frame_samples + 1, codec.frame_samples):
        for frame in codec.encode(voice[i:i + codec.frame_samples]):
            pkt = Packet.from_bytes(Packet(AUDIO, 0, seq, i, frame).to_bytes())
            sizes.append(len(pkt.to_bytes()))
            if seq % 20 != 7:                                        # drop one packet in twenty
                jb.push(pkt.sequence, pkt.payload)
            seq += 1
        while jb.ready():
            out.append(codec.decode(jb.pop()))
    pcm = np.concatenate(out)
    assert jb.lost >= 3 and jb.received == seq - jb.lost, (jb.lost, jb.received, seq)
    assert abs(len(pcm) - (seq - jb.depth - 1) * codec.frame_samples) <= 2 * codec.frame_samples
    hello = Packet.from_bytes(Packet.control(HELLO, v=VERSION, codecs=[codec.describe()]).to_bytes())
    assert hello.json()["codecs"][0]["codec"] == "opus"
    print(f"selftest ok: {seq} frames, {jb.lost} concealed, mean packet {np.mean(sizes):.0f} bytes "
          f"= {np.mean(sizes) * 8 * 1000 / codec.frame_ms / 1000:.1f} kbit/s on the wire incl. 8-byte header")


if __name__ == "__main__":
    selftest()
