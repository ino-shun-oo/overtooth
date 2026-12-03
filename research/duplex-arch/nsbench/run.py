"""Run the speexdsp trial (nsbench/speex_bench) on an Android emulator and score it like ns_feasibility.py.

    python nsbench/run.py --serial emulator-5584 --voice <16 kHz mono speech .wav> --start <s> --seconds <s>

Noise suppression: the same speech, noises and SNRs as ns_feasibility.py; speexdsp at suppression -15, -25 and -35 dB
next to the numpy Wiener of ns_feasibility.py. Echo cancellation: a made-up echo (the far end's speech through a
short room response, delayed 120 ms or 250 ms, -6 dB; also with the earbud's clock 100 or -150 ppm off) on top of the near end's speech and light noise. 24 s: the far
end talks throughout, the near end only in the last 6 s. Scored by
    erle_*_db       echo reduction while only the far end talks, 1-3 s (converging) and 8-18 s (higher is better)
    near_lsd_db     log-spectral distance of the near voice from its clean version while both talk (lower is better)
Only emulator serials are accepted. Test signals and results go to private/duplex/sw-nsbench/ (made from a voice
recording, never published). SIMULATION: made-up noise and echo, no listening test.
"""
from __future__ import annotations

import argparse, json, os, re, subprocess, sys
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
import ns_feasibility as nf  # noqa: E402

PRIVATE = HERE.parents[2] / "private" / "duplex" / "sw-nsbench"
ADB = str(Path(os.environ.get("ANDROID_HOME") or Path(os.environ["LOCALAPPDATA"]) / "Android" / "Sdk") / "platform-tools" / "adb.exe")
REMOTE = "/data/local/tmp/nsbench"


def adb(serial, *args, timeout=300):
    return subprocess.run([ADB, "-s", serial, *args], capture_output=True, text=True, timeout=timeout).stdout


def to_raw(x: np.ndarray, path: Path):
    path.write_bytes((np.clip(x, -1, 1) * 32767).astype("<i2").tobytes())


def from_raw(path: Path) -> np.ndarray:
    return np.frombuffer(path.read_bytes(), "<i2").astype(np.float64) / 32768


def align(ref: np.ndarray, out: np.ndarray, max_lag: int = 800) -> tuple[np.ndarray, int]:
    """Shift out back by its processing delay (the lag that best matches ref, 0..max_lag samples)."""
    n = min(len(ref), len(out)) - max_lag
    best = max(range(0, max_lag + 1, 1), key=lambda k: float(np.dot(ref[:n], out[k:k + n])))
    return out[best:], best


def room(delay_ms: float, rng) -> np.ndarray:
    n = int(0.06 * nf.RATE)
    h = rng.standard_normal(n) * np.exp(-np.arange(n) / (0.012 * nf.RATE))    # 12 ms decay
    h /= np.sqrt((h ** 2).sum())
    return np.concatenate([np.zeros(int(delay_ms * nf.RATE / 1000)), h * 0.5])  # -6 dB


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--serial", required=True)
    ap.add_argument("--voice", required=True)
    ap.add_argument("--start", type=float, required=True)
    ap.add_argument("--seconds", type=float, required=True)
    ap.add_argument("--abi", default="x86_64")
    ap.add_argument("--aec-only", action="store_true", help="skip the noise-suppression part")
    args = ap.parse_args()
    if not re.fullmatch(r"emulator-\d+", args.serial):
        sys.exit("refused: only an emulator serial is accepted")
    PRIVATE.mkdir(parents=True, exist_ok=True)
    rng = np.random.default_rng(5)
    clean = nf.read_wav(args.voice, args.start, args.seconds)
    fc, _ = nf.frames(clean)
    energy = 10 * np.log10((fc ** 2).mean(1) + 1e-12)
    speech = energy > energy.max() - 35
    adb(args.serial, "shell", "mkdir", "-p", REMOTE)
    adb(args.serial, "push", str(HERE / "out" / args.abi / "speex_bench"), REMOTE + "/speex_bench")
    adb(args.serial, "shell", "chmod", "755", REMOTE + "/speex_bench")
    rows, cpu, lags = [], [], set()

    def run_remote(*cmd):
        out = adb(args.serial, "shell", REMOTE + "/speex_bench", *cmd)
        m = re.search(r"us_per_frame=([\d.]+)", out)
        if not m:
            sys.exit("speex_bench failed: " + out)
        cpu.append(float(m.group(1)))
        return float(m.group(1))

    # ---- noise suppression
    for name, noise in ({} if args.aec_only else nf.noises(len(clean), clean, rng)).items():
        sp_power = (fc[speech] ** 2).mean()
        fn, _ = nf.frames(noise)
        n_power = (fn[speech] ** 2).mean()
        for snr in (0, 5, 10, 20):
            noisy = clean + noise * np.sqrt(sp_power / n_power / 10 ** (snr / 10))
            base = nf.measures(clean, noisy, speech)
            local_in = PRIVATE / f"ns_{name}_{snr}.raw"
            to_raw(noisy, local_in)
            adb(args.serial, "push", str(local_in), f"{REMOTE}/in.raw")
            results = {}
            for db in (-15, -25, -35):
                us = run_remote("ns", f"{REMOTE}/in.raw", f"{REMOTE}/out.raw", str(db))
                local_out = PRIVATE / f"ns_{name}_{snr}_speex{db}.raw"
                adb(args.serial, "pull", f"{REMOTE}/out.raw", str(local_out))
                out, lag = align(clean, from_raw(local_out))
                lags.add(lag)
                m = nf.measures(clean, out, speech)
                results[f"speex{db}"] = (m, us)
            w, _ = nf.suppress(noisy, "wiener")
            results["wiener"] = (nf.measures(clean, w, speech), None)
            for method, (m, us) in results.items():
                row = {"noise": name, "snr_db": snr, "method": method, "seg_snr_gain": round(m["seg_snr"] - base["seg_snr"], 1),
                       "noise_drop": round(base["pause_db"] - m["pause_db"], 1), "lsd_speech": round(m["lsd_speech"], 1),
                       "lsd_noisy_input": round(base["lsd_speech"], 1), "us_per_frame": us}
                rows.append(row)
                print(f"{name:8} {snr:>2} dB {method:9} | seg SNR {row['seg_snr_gain']:+5.1f} | pauses -{row['noise_drop']:5.1f} | "
                      f"voice distortion {row['lsd_speech']:5.1f} (input {row['lsd_noisy_input']:5.1f})" + (f" | {us:.1f} us/frame" if us else ""), flush=True)
    # ---- echo cancellation: 24 s; the far end talks throughout, the near end only in the last 6 s
    seg = len(clean)
    far = np.concatenate([np.roll(clean[::-1], k * 7919) for k in range(4)])     # the far end: other speech
    n = len(far)
    near = np.zeros(n)
    near[n - seg:] = clean                                                         # last 6 s: both talk
    # comp: the ppm by which the reference (the far end's sound) is re-timed before the canceller, as the SDK could do
    # with its own estimate of the earbud's clock; None = not compensated. 90 for 100: a 10 ppm error in the estimate
    for delay, ppm, comp in ((120, 0, None), (250, 0, None), (120, 100, None), (120, -150, None),
                             (120, 100, 100), (120, 100, 90), (120, -150, -150), (120, -150, -140)):
        # the earbud's clock differs from the phone's: the echo path drifts (ppm), as in a real Bluetooth link
        t = np.arange(n) * (1 + ppm * 1e-6)
        warped = np.interp(t, np.arange(n), far)
        echo = np.convolve(warped, room(delay, np.random.default_rng(delay)))[:n]
        mic = near + echo + 0.003 * rng.standard_normal(n)
        ref = far if comp is None else np.interp(np.arange(n) * (1 + comp * 1e-6), np.arange(n), far)
        to_raw(mic, PRIVATE / f"aec_mic_{delay}_{ppm}_{comp}.raw")
        tag = f"{delay}_{ppm}_{comp}"
        to_raw(ref, PRIVATE / f"aec_far_{tag}.raw")
        adb(args.serial, "push", str(PRIVATE / f"aec_mic_{tag}.raw"), f"{REMOTE}/mic.raw")
        adb(args.serial, "push", str(PRIVATE / f"aec_far_{tag}.raw"), f"{REMOTE}/far.raw")
        for tail in ((200, 500) if ppm == 0 else (500,)):
            us = run_remote("aec", f"{REMOTE}/mic.raw", f"{REMOTE}/far.raw", f"{REMOTE}/out.raw", str(tail))
            local_out = PRIVATE / f"aec_out_{tag}_{tail}.raw"
            adb(args.serial, "pull", f"{REMOTE}/out.raw", str(local_out))
            out = from_raw(local_out)
            k = min(len(out), n)

            def erle(a, b):
                a, b = int(a * nf.RATE), int(b * nf.RATE)
                return float(10 * np.log10((mic[a:b] ** 2).mean() / max((out[a:b] ** 2).mean(), 1e-12)))

            start_dt = n - seg
            sp_dt = speech[:len(nf.frames(clean)[0])]
            lag = min(lags) if lags else 160                  # the preprocessor's delay (160 samples in the NS part)
            out_al = out[lag:]
            m_dt = nf.measures(near[start_dt:k - lag], out_al[start_dt:k - lag], sp_dt)
            m_in = nf.measures(near[start_dt:k], mic[start_dt:k], sp_dt)
            row = {"case": f"aec delay {delay} ms drift {ppm} ppm " + ("" if comp is None else f"re-timed {comp} ppm ") + f"tail {tail} ms", "erle_1_3s_db": round(erle(1, 3), 1),
                   "erle_8_18s_db": round(erle(8, 18), 1), "near_lsd_db": round(m_dt["lsd_speech"], 1),
                   "near_lsd_input_db": round(m_in["lsd_speech"], 1), "us_per_frame": us}
            rows.append(row)
            print(f"{row['case']:55} | echo reduction 1-3 s {row['erle_1_3s_db']:5.1f} dB, 8-18 s {row['erle_8_18s_db']:5.1f} dB | "
                  f"near voice distortion while both talk {row['near_lsd_db']:5.1f} (input {row['near_lsd_input_db']:5.1f}) | {us:.1f} us/frame", flush=True)
    adb(args.serial, "shell", "rm", "-rf", REMOTE)
    size = (HERE / "out" / args.abi / "speex_bench").stat().st_size
    rows.append({"summary": True, "abi": args.abi, "processing_delay_samples": sorted(lags), "speex_bench_bytes": size,
                 "us_per_frame_min": min(cpu), "us_per_frame_max": max(cpu)})
    print(f"processing delay {sorted(lags)} samples; us/frame {min(cpu):.1f}..{max(cpu):.1f}; binary {size} bytes")
    (PRIVATE / ("results-aec.json" if args.aec_only else "results.json")).write_text(json.dumps(rows, indent=1), encoding="utf-8")
    print("wrote", PRIVATE / ("results-aec.json" if args.aec_only else "results.json"))


if __name__ == "__main__":
    main()
