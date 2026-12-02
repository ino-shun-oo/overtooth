"""Is noise suppression worth doing on the phone for the earbud microphone? A first measurement, numpy only.

    python ns_feasibility.py <16 kHz mono .wav> --start <s> --seconds <s> [--save out.json]

The stretch from --start must be speech only (2026-12-02: a first run on a mixed recording - silence, clicks, a
little speech - was meaningless and discarded).

Two classic single-channel suppressors, in the frame the SDK uses (10 ms hop, 20 ms window: 10 ms added delay):
    subtract   spectral subtraction (over-subtraction 2, floor -20 dB)
    wiener     decision-directed Wiener gain (Ephraim-Malah a priori SNR, smoothing 0.98, floor -20 dB)
Both estimate the noise by minimum statistics (no voice detector needed).

The voice is a real recording; the noises are made here: white, pink, a fan with mains hum, and babble (other parts
of the same recording, reversed and mixed). Each at 0, 5, 10 and 20 dB SNR over the voice's active frames.
Reported, against the clean voice:
    seg_snr_gain    segmental SNR on speech frames, after minus before (dB, higher is better)
    noise_drop      level drop in speech pauses (dB, higher is better)
    lsd_speech      log-spectral distance from the clean voice on speech frames (dB, lower is better): how much the
                    voice itself is damaged; compare with the noisy input's own distance
This is a SIMULATION with made-up noise and no listening test. It says whether the idea is worth a real trial, not
how it will sound.
"""
from __future__ import annotations

import argparse, json, time, wave
from pathlib import Path

import numpy as np

RATE, HOP, WIN = 16000, 160, 320


def read_wav(path: str, start: float, seconds: float) -> np.ndarray:
    with wave.open(path) as w:
        assert w.getframerate() == RATE and w.getnchannels() == 1 and w.getsampwidth() == 2, "16 kHz mono 16-bit expected"
        w.setpos(int(start * RATE))
        x = np.frombuffer(w.readframes(int(seconds * RATE)), np.int16).astype(np.float64) / 32768
    return x


def noises(n: int, voice_rest: np.ndarray, rng) -> dict:
    white = rng.standard_normal(n)
    f = np.fft.rfftfreq(n, 1 / RATE)
    pink = np.fft.irfft(np.fft.rfft(rng.standard_normal(n)) / np.sqrt(np.maximum(f, 20)), n)
    t = np.arange(n) / RATE
    fan_broad = np.fft.irfft(np.fft.rfft(rng.standard_normal(n)) * (f < 1500), n)
    fan = fan_broad + sum(0.6 / k * np.sin(2 * np.pi * 50 * k * t + k) for k in range(1, 8))
    babble = np.zeros(n)
    for k in range(4):                                       # four "talkers": the speech reversed and shifted
        babble += np.roll(voice_rest[::-1], (k + 1) * 9973)[:n]
    return {"white": white, "pink": pink, "fan+hum": fan, "babble": babble}


def frames(x: np.ndarray) -> np.ndarray:
    win = np.sqrt(np.hanning(WIN + 1)[:WIN])                  # sqrt-Hann, 50 % overlap: analysis and synthesis
    n = (len(x) - WIN) // HOP + 1
    return np.stack([x[i * HOP:i * HOP + WIN] * win for i in range(n)]), win


def overlap_add(spec: np.ndarray, win: np.ndarray, length: int) -> np.ndarray:
    out = np.zeros(length)
    blocks = np.fft.irfft(spec, WIN, axis=1) * win
    for i, b in enumerate(blocks):
        out[i * HOP:i * HOP + WIN] += b
    return out


def min_stats(power: np.ndarray, span: int = 150) -> np.ndarray:
    """Noise power per frame and bin: minimum of the smoothed power over the last `span` frames (1.5 s), x1.5."""
    smooth = np.empty_like(power)
    acc = power[0]
    for i, p in enumerate(power):
        acc = 0.9 * acc + 0.1 * p
        smooth[i] = acc
    noise = np.empty_like(power)
    for i in range(len(power)):
        noise[i] = smooth[max(0, i - span + 1):i + 1].min(axis=0) * 1.5
    return noise


def suppress(x: np.ndarray, method: str) -> tuple[np.ndarray, float]:
    fr, win = frames(x)
    spec = np.fft.rfft(fr, axis=1)
    power = np.abs(spec) ** 2
    t0 = time.perf_counter()
    noise = min_stats(power)
    floor = 0.1                                              # -20 dB
    if method == "subtract":
        gain = np.sqrt(np.maximum(1 - 2.0 * noise / np.maximum(power, 1e-12), floor ** 2))
    else:
        gain = np.empty_like(power)
        prev = np.ones(power.shape[1])
        prev_gamma = np.ones(power.shape[1])
        for i in range(len(power)):
            gamma = power[i] / np.maximum(noise[i], 1e-12)
            xi = 0.98 * prev ** 2 * prev_gamma + 0.02 * np.maximum(gamma - 1, 0)
            g = np.maximum(xi / (1 + xi), floor)
            gain[i], prev, prev_gamma = g, g, gamma
    per_frame_us = (time.perf_counter() - t0) / len(power) * 1e6
    return overlap_add(spec * gain, win, len(x)), per_frame_us


def measures(clean: np.ndarray, test: np.ndarray, speech: np.ndarray) -> dict:
    n = min(len(clean), len(test))
    c, t = clean[:n], test[:n]
    fc, _ = frames(c)
    ft, _ = frames(t)
    k = min(len(fc), len(speech))
    fc, ft, sp = fc[:k], ft[:k], speech[:k]
    err = ft - fc
    seg = 10 * np.log10(np.maximum((fc ** 2).sum(1), 1e-12) / np.maximum((err ** 2).sum(1), 1e-12))
    seg = np.clip(seg, -10, 35)
    lc = 10 * np.log10(np.abs(np.fft.rfft(fc, axis=1)) ** 2 + 1e-10)
    lt = 10 * np.log10(np.abs(np.fft.rfft(ft, axis=1)) ** 2 + 1e-10)
    lsd = np.sqrt(((lc - lt) ** 2).mean(1))
    pause_level = 10 * np.log10((ft[~sp] ** 2).mean() + 1e-12) if (~sp).any() else float("nan")
    return {"seg_snr": float(seg[sp].mean()), "lsd_speech": float(lsd[sp].mean()), "pause_db": float(pause_level)}


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("voice")
    ap.add_argument("--start", type=float, required=True)
    ap.add_argument("--seconds", type=float, required=True)
    ap.add_argument("--save")
    args = ap.parse_args()
    rng = np.random.default_rng(5)
    clean = read_wav(args.voice, args.start, args.seconds)
    rest = clean
    fc, _ = frames(clean)
    energy = 10 * np.log10((fc ** 2).mean(1) + 1e-12)
    speech = energy > energy.max() - 35                         # speech frames: within 35 dB of the loudest
    print(f"voice {len(clean) / RATE:.0f} s, speech frames {speech.mean() * 100:.0f} %. SIMULATION (made-up noise, no listening)")
    rows = []
    for name, noise in noises(len(clean), rest, rng).items():
        sp_power = (fc[speech] ** 2).mean()
        fn, _ = frames(noise)
        n_power = (fn[speech] ** 2).mean()
        for snr in (0, 5, 10, 20):
            noisy = clean + noise * np.sqrt(sp_power / n_power / 10 ** (snr / 10))
            base = measures(clean, noisy, speech)
            for method in ("subtract", "wiener"):
                out, us = suppress(noisy, method)
                m = measures(clean, out, speech)
                row = {"noise": name, "snr_db": snr, "method": method, "seg_snr_gain": round(m["seg_snr"] - base["seg_snr"], 1),
                       "noise_drop": round(base["pause_db"] - m["pause_db"], 1), "lsd_speech": round(m["lsd_speech"], 1),
                       "lsd_noisy_input": round(base["lsd_speech"], 1), "numpy_us_per_frame": round(us, 1)}
                rows.append(row)
                print(f"{name:8} {snr:>2} dB {method:8} | seg SNR {row['seg_snr_gain']:+5.1f} dB | pauses -{row['noise_drop']:5.1f} dB | "
                      f"voice distortion {row['lsd_speech']:5.1f} dB (noisy input {row['lsd_noisy_input']:5.1f})")
    if args.save:
        Path(args.save).write_text(json.dumps(rows, indent=1), encoding="utf-8")


if __name__ == "__main__":
    main()
