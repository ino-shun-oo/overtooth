"""Read what the phone app recorded (otd-*.json + otd-*.bin) and say how good the uplink was.

    python analyze_uplink.py path/to/otd-1234567890.json

Answers three questions:
  1. Did every frame arrive, in order?                       (sequence numbers)
  2. How late were they, and how much buffering would hide it? (arrival time against the earbud's sample clock)
  3. Is it the audio that was sent?                          (decode the Opus frames, compare with the known source)
"""
from __future__ import annotations

import json, struct, sys
from pathlib import Path

import numpy as np

import overtooth_duplex as otd
from sim_duplex import match, voice_pcm


def main(path: str, voice: str | None = None):
    meta = json.loads(Path(path).read_text(encoding="utf-8"))
    raw = Path(path).with_suffix(".bin").read_bytes()
    frames, pos = [], 0
    while pos + 2 <= len(raw):
        (n,) = struct.unpack_from("<H", raw, pos)
        frames.append(raw[pos + 2:pos + 2 + n])
        pos += 2 + n
    series = np.array(meta["series_seq_sample_arrivalms"], dtype=float)
    codec_cfg = meta["codec"]
    frame_ms, rate = codec_cfg["frame_ms"], codec_cfg["rate"]
    seq, sample, arrival = series[:, 0].astype(int), series[:, 1], series[:, 2]
    print(f"first audio packet {arrival[0]:.0f} ms after START was sent")
    print(f"{meta['device']}: {len(frames)} frames of {frame_ms} ms over {(arrival[-1] - arrival[0]) / 1000:.1f} s, "
          f"{meta['wire_kbit_s']:.1f} kbit/s on the wire, channel opened in {meta['connect_ms']:.0f} ms")

    steps = np.diff(seq) % 65536
    missing = int(np.sum(steps[(steps > 1) & (steps < 32768)] - 1))
    print(f"1. missing by sequence number: {missing} ({100 * missing / (len(seq) + missing):.2f}%), "
          f"out of order: {int(np.sum((steps == 0) | (steps >= 32768)))}")

    lateness = arrival - sample * 1000 / rate
    lateness -= lateness.min()
    gaps = np.diff(arrival)
    print(f"2. gap between packets: median {np.median(gaps):.1f} ms, 95% {np.percentile(gaps, 95):.1f}, max {gaps.max():.1f}")
    print(f"   lateness against the earbud's clock: median {np.median(lateness):.1f} ms, 95% {np.percentile(lateness, 95):.1f}, "
          f"99% {np.percentile(lateness, 99):.1f}, max {lateness.max():.1f}")
    print("   if the phone holds audio back by ...   frames arriving too late to play")
    table = []
    for hold in (20, 40, 60, 80, 120, 160, 240):
        late = float(np.mean(lateness > hold) * 100)
        table.append((hold, late))
        print(f"       {hold:3} ms                          {late:6.2f}%")

    codec = otd.OpusUplink(rate, frame_ms, codec_cfg.get("bitrate", 24000))
    out, expect = [], int(seq[0])
    for s, frame in zip(seq, frames):
        while expect != s and (s - expect) % 65536 < 32768:      # conceal what never came
            out.append(codec.decode(None))
            expect = (expect + 1) % 65536
        out.append(codec.decode(frame)[:codec.frame_samples])
        expect = (s + 1) % 65536
    got = np.concatenate(out)
    if voice:
        from pc_earbud import load_voice
        source = load_voice(voice, rate)
    else:
        source = voice_pcm(rate, 30.0, seed=meta.get("seed", 7))
    n = codec.frame_samples
    start = int(sample[0]) % (len(source) - n)                  # the earbud loops its 30 s voice by this rule
    idx = (start + np.arange(len(got))) % (len(source) - n)
    # compare the first stretch that does not cross the loop point
    span = min(len(got), len(source) - n - start, rate * 20)
    alike = match(source[start:start + span + rate], got[:span], rate) if span > rate else {"contour_r": None}
    print(f"3. decoded {len(got) / rate:.1f} s; loudness contour against the source over {span / rate:.1f} s: r = {alike['contour_r']}")
    if len(sys.argv) > 3:                                       # keep the decoded audio for listening
        import wave
        with wave.open(sys.argv[3], "wb") as w:
            w.setnchannels(1), w.setsampwidth(2), w.setframerate(rate)
            w.writeframes(got.astype(np.int16).tobytes())
    return {"frames": len(frames), "first_packet_ms": float(arrival[0]), "missing": missing, "lateness_ms": {q: round(float(np.percentile(lateness, q)), 1) for q in (50, 95, 99, 100)},
            "late_percent_by_hold_ms": dict(table), "contour_r": alike["contour_r"]}


if __name__ == "__main__":
    print(json.dumps(main(*sys.argv[1:3])))
