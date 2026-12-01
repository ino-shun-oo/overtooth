"""Was the audio the phone received exactly what the earbud side encoded, and how good is that audio?

    python check_integrity.py otd-XXXX.json voice.wav [music_started_at_seconds]

1. Integrity: encode the same recording locally with the same settings and compare the bytes of every
   frame the phone stored. Equal bytes mean the radio link and both programs changed nothing.
2. Codec quality: decode, line it up with the original, and report how much of the original's
   waveform survives (this is a property of Opus at this bitrate, not of the link).
3. Optional: split the timing figures at the moment the music started.
"""
from __future__ import annotations

import json, struct, sys
from pathlib import Path

import numpy as np

import overtooth_duplex as otd
from pc_earbud import load_voice


def main(path, voice_path, music_at=None):
    meta = json.loads(Path(path).read_text(encoding="utf-8"))
    raw, frames, pos = Path(path).with_suffix(".bin").read_bytes(), [], 0
    while pos + 2 <= len(raw):
        (n,) = struct.unpack_from("<H", raw, pos)
        frames.append(raw[pos + 2:pos + 2 + n])
        pos += 2 + n
    series = np.array(meta["series_seq_sample_arrivalms"], dtype=float)
    seq, sample, arrival = series[:, 0].astype(int), series[:, 1], series[:, 2]
    cfg = meta["codec"]
    voice = load_voice(voice_path, cfg["rate"])
    enc = otd.OpusUplink(cfg["rate"], cfg["frame_ms"], cfg["bitrate"])
    n = enc.frame_samples

    # the earbud side numbers frames from 0 and reads the recording at (frame * n) modulo its length
    local = {}
    for k in range(int(seq.max()) + 1):
        index = (k * n) % (len(voice) - n)
        out = enc.encode(voice[index:index + n])
        if out:
            local[k] = out[0]
    same = sum(1 for s, f in zip(seq, frames) if local.get(int(s)) == f)
    print(f"1. frames identical to a local encode of the same recording: {same} of {len(frames)}")

    dec = otd.OpusUplink(cfg["rate"], cfg["frame_ms"], cfg["bitrate"])
    take = min(len(frames), int(20000 / cfg["frame_ms"]))
    if all(int(seq[i]) == int(seq[0]) + i for i in range(take)):
        got = np.concatenate([dec.decode(f)[:n] for f in frames[:take]]).astype(np.float64)
        start = (int(seq[0]) * n) % (len(voice) - n)
        ref = voice[start:start + len(got)].astype(np.float64)
        best = max(((float(np.corrcoef(ref[:len(ref) - lag], got[lag:])[0, 1]), lag) for lag in range(0, 400, 2)))
        lag = best[1]
        a, b = ref[:len(ref) - lag], got[lag:]
        gain = float(np.dot(a, b) / np.dot(b, b))
        snr = 10 * np.log10(np.sum(a ** 2) / np.sum((a - gain * b) ** 2))
        spec = lambda x: np.log10(np.abs(np.fft.rfft(x[:len(x) // 512 * 512].reshape(-1, 512) * np.hanning(512), axis=1)) + 30.0)
        sa, sb = spec(a), spec(b)
        print(f"2. first {len(got) / cfg['rate']:.0f} s decoded against the original: waveform correlation {best[0]:.3f} "
              f"at {lag / cfg['rate'] * 1000:.1f} ms codec delay, waveform SNR {snr:.1f} dB, "
              f"spectrum correlation {float(np.corrcoef(sa.ravel(), sb.ravel())[0, 1]):.3f}")
    else:
        print("2. skipped: frames missing inside the first 20 s")

    late = arrival - sample * 1000 / cfg["rate"]
    late -= late.min()
    parts = [("whole run", np.ones(len(late), bool))]
    if music_at is not None:
        t = (arrival - arrival[0]) / 1000
        parts = [("before music", t < music_at - 1), ("with music", t > music_at + 1)]
    for name, m in parts:
        if m.sum() > 10:
            steps = np.diff(seq[m]) % 65536
            miss = int(np.sum(steps[(steps > 1) & (steps < 32768)] - 1))
            print(f"3. {name:12}: {int(m.sum())} frames, {miss} missing, lateness ms median {np.median(late[m]):.1f} "
                  f"95% {np.percentile(late[m], 95):.1f} 99% {np.percentile(late[m], 99):.1f} max {late[m].max():.1f}; "
                  f"late for a 60 ms buffer {100 * np.mean(late[m] > 60):.2f}%, 100 ms {100 * np.mean(late[m] > 100):.2f}%")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2], float(sys.argv[3]) if len(sys.argv) > 3 else None)
