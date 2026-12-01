"""The far end of a Showcase call, run on a PC: speaks the Showcase's call protocol with real Opus, and can misbehave.

    python tools/call_peer.py --join 127.0.0.1:47600 --seconds 20                 # call a hosting Showcase
    python tools/call_peer.py --join 127.0.0.1:47600 --loss 10 --jitter 40        # ...over a bad network
    python tools/call_peer.py --join 127.0.0.1:47600 --blackout 6:2 --blackout 12:7   # go silent at 6 s for 2 s, at 12 s for 7 s
    python tools/call_peer.py --join 127.0.0.1:47600 --vanish 8                   # disappear without saying goodbye
    python tools/call_peer.py --join 127.0.0.1:47600 --listen-only                # say nothing, only listen

It sends a 440 Hz tone as its "voice" (Opus, 16 kHz, 20 ms, 24 kbit/s: what the Showcase sends) and decodes what
comes back, so that both directions of a call can be checked with one phone, or with an emulator and no phone at all.
What it prints at the end is measured at this end: packets sent, received, missing by sequence number, the level of
the decoded sound, and how the call ended.

It is a test tool for the Showcase's demonstration link (UDP, no encryption). It is not part of Overtooth Duplex.
Packet: "OTC1", type (1 HELLO, 2 HELLO_ACK, 3 AUDIO, 4 BYE, 5 KEEPALIVE), 0, sequence (16 bit LE), payload.
"""
from __future__ import annotations

import argparse, json, random, socket, struct, sys, time

import av
import numpy as np

MAGIC = b"OTC1"
HELLO, HELLO_ACK, AUDIO, BYE, KEEPALIVE = 1, 2, 3, 4, 5
RATE, FRAME = 16000, 320


def packet(kind: int, seq: int = 0, payload: bytes = b"") -> bytes:
    return MAGIC + bytes([kind, 0]) + struct.pack("<H", seq & 0xFFFF) + payload


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--join", required=True, help="HOST:PORT of the hosting Showcase")
    ap.add_argument("--seconds", type=float, default=20)
    ap.add_argument("--loss", type=float, default=0, help="percent of this end's packets thrown away")
    ap.add_argument("--jitter", type=float, default=0, help="ms; each packet is held back by a random time up to this")
    ap.add_argument("--blackout", action="append", default=[], help="AT:LENGTH in seconds: send nothing during that time")
    ap.add_argument("--vanish", type=float, help="stop sending at this second and never say goodbye")
    ap.add_argument("--listen-only", action="store_true", help="send no voice, only a keep-alive once a second")
    ap.add_argument("--wav", help="send this recording (any rate, mono or stereo) as the voice instead of the 440 Hz tone")
    ap.add_argument("--gain", type=float, default=0.15, help="level of what this end sends, 0..1 of full scale (default 0.15: quiet)")
    ap.add_argument("--save", help="write what this end receives, decoded, to this WAV file (mono, at the decoder's rate)")
    ap.add_argument("--json", action="store_true")
    args = ap.parse_args()
    host, port = args.join.split(":")
    to = (host, int(port))
    blackouts = [tuple(float(x) for x in b.split(":")) for b in args.blackout]

    enc = av.CodecContext.create("libopus", "w")
    enc.sample_rate, enc.layout, enc.format, enc.bit_rate = RATE, "mono", "s16", 24000
    enc.options = {"frame_duration": "20", "application": "voip", "vbr": "off"}
    dec = av.CodecContext.create("libopus", "r")
    dec.sample_rate, dec.layout = RATE, "mono"
    if args.wav:
        src = av.open(args.wav)
        res = av.AudioResampler(format="s16", layout="mono", rate=RATE)
        chunks = [f2.to_ndarray().ravel() for f in src.decode(audio=0) for f2 in res.resample(f)]
        voice = np.concatenate(chunks).astype(np.float64)
        voice = voice / max(1.0, np.abs(voice).max())
    else:
        voice = np.sin(2 * np.pi * 440 * np.arange(RATE * 2) / RATE)
    tone = (voice * 32767 * max(0.0, min(1.0, args.gain))).astype(np.int16)
    tone = tone[: len(tone) // FRAME * FRAME]
    received_pcm = []
    save_rate = RATE

    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.settimeout(0.002)
    rng = random.Random(1)
    t0 = time.perf_counter()
    connected_at = None
    sent = thrown = received = 0
    seqs, levels, held = [], [], []
    ended = "time was up"
    next_hello, due, seq, position = 0.0, None, 0, 0
    last_heard = t0
    last_keepalive = 0.0

    while True:
        now = time.perf_counter()
        t = now - t0
        if t > args.seconds:
            break
        if connected_at is None and now >= next_hello:
            sock.sendto(packet(HELLO), to)
            next_hello = now + 0.3
            if t > 8:
                ended = "the Showcase never answered"
                break
        silent = any(a <= t < a + n for a, n in blackouts) or (args.vanish is not None and t >= args.vanish)
        if args.listen_only and connected_at is not None:
            # a far end that says nothing: no voice, only "still here" once a second
            if now - last_keepalive >= 1.0 and not silent:
                sock.sendto(packet(KEEPALIVE), to)
                last_keepalive = now
            due = None
        while held and held[0][0] <= now:
            sock.sendto(held.pop(0)[1], to)
        while connected_at is not None and due is not None and now >= due:
            frame = av.AudioFrame.from_ndarray(tone[position:position + FRAME].reshape(1, -1), format="s16", layout="mono")
            frame.sample_rate, frame.pts = RATE, seq * FRAME
            position = (position + FRAME) % len(tone)
            for p in enc.encode(frame):
                data = packet(AUDIO, seq, bytes(p))
                if silent:
                    pass
                elif rng.random() * 100 < args.loss:
                    thrown += 1
                elif args.jitter:
                    held.append((now + rng.random() * args.jitter / 1000, data))
                    held.sort()
                    sent += 1
                else:
                    sock.sendto(data, to)
                    sent += 1
                seq += 1
            due += 0.020
        try:
            data, _ = sock.recvfrom(2000)
        except socket.timeout:
            if connected_at is not None and now - last_heard > 6:
                ended = "the Showcase went silent"
                break
            continue
        except OSError:
            continue
        if len(data) < 8 or data[:4] != MAGIC:
            continue
        last_heard = now
        kind = data[4]
        if kind in (HELLO_ACK, HELLO, AUDIO, KEEPALIVE) and connected_at is None:
            connected_at = t
            due = now
            if kind == HELLO:
                sock.sendto(packet(HELLO_ACK), to)
        if kind == AUDIO:
            received += 1
            seqs.append(struct.unpack_from("<H", data, 6)[0])
            try:
                for f in dec.decode(av.Packet(data[8:])):
                    pcm = f.to_ndarray().astype(np.float64).ravel()
                    levels.append(float(np.sqrt(np.mean(pcm ** 2))))
                    if args.save:
                        received_pcm.append(f.to_ndarray().ravel().astype(np.int16))
                        save_rate = f.sample_rate                   # the decoder may give 48 kHz whatever was asked
            except av.error.FFmpegError:
                pass
        elif kind == BYE:
            ended = "the Showcase hung up"
            break
    if args.vanish is None and ended in ("time was up",):
        for _ in range(3):
            sock.sendto(packet(BYE), to)
        ended = "this end hung up"
    missing = 0
    for a, b in zip(seqs, seqs[1:]):
        step = (b - a) & 0xFFFF
        if 1 < step < 0x8000:
            missing += step - 1
    out = {"connected_after_s": None if connected_at is None else round(connected_at, 2), "ended": ended,
           "seconds": round(time.perf_counter() - t0, 1), "sent": sent, "thrown_away_on_purpose": thrown,
           "received": received, "missing_by_sequence": missing,
           "received_per_second": round(received / max(0.1, time.perf_counter() - t0 - (connected_at or 0)), 1),
           "decoded_rms_median": round(float(np.median(levels)), 1) if levels else None,
           "decoded_rms_max": round(float(np.max(levels)), 1) if levels else None}
    if args.save and received_pcm:
        import wave
        with wave.open(args.save, "wb") as w:
            w.setnchannels(1); w.setsampwidth(2); w.setframerate(save_rate)
            w.writeframes(np.concatenate(received_pcm).tobytes())
        out["saved_seconds"] = round(sum(len(x) for x in received_pcm) / save_rate, 1)
    print(json.dumps(out) if args.json else "\n".join(f"{k}: {v}" for k, v in out.items()))


if __name__ == "__main__":
    main()
