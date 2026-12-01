"""Replay a link that was really measured, with a clock difference added, through each playout rule. Simulation.

The packet timings come from a real run (a phone result file: when each frame was captured and when it arrived).
What is added artificially is the clock difference between earbud and phone, because the two real devices at hand
differ by only about 30 parts per million and a test should also cover worse crystals.

    python sim_playout.py private/duplex/phone/otd-XXXX.json --hours 2

Everything this prints is SIMULATED playout on MEASURED link timings. No audio is decoded.
"""
from __future__ import annotations

import argparse, json, sys
from pathlib import Path

import numpy as np

from otd_playout import run, summarise


def link_delays(path: str) -> tuple[np.ndarray, float]:
    """Per-frame link delay (ms, relative to the quickest), with the real clock drift taken out. nan = never arrived."""
    r = json.loads(Path(path).read_text(encoding="utf-8"))
    frame_ms, rate = r["codec"]["frame_ms"], r["codec"]["rate"]
    s = np.array(r["series_seq_sample_arrivalms"], float)
    s = s[s[:, 3] == s[0, 3]] if s.shape[1] > 3 else s
    q = np.round(s[:, 1] * 1000 / rate / frame_ms).astype(int)
    q -= q[0]
    lat = s[:, 2] - s[:, 1] * 1000 / rate
    block = int(20000 / frame_ms)
    base = np.array([lat[max(0, i - block):i + block].min() for i in range(0, len(lat), block)])
    lat = lat - np.repeat(base, block)[:len(lat)]
    out = np.full(q[-1] + 1, np.nan)
    out[q] = lat
    return out, frame_ms


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("trace")
    ap.add_argument("--hours", type=float, default=2.0)
    ap.add_argument("--save")
    args = ap.parse_args()
    delays, frame_ms = link_delays(args.trace)
    frames = int(args.hours * 3600 * 1000 / frame_ms)
    delays = np.resize(delays, frames)                       # the measured stretch, repeated
    print(f"link: {len(delays)} frames of {frame_ms} ms ({args.hours} h, a measured {len(link_delays(args.trace)[0]) * frame_ms / 60000:.0f} min repeated); "
          f"delay over the quickest: median {np.nanmedian(delays):.1f} ms, 99% {np.nanpercentile(delays, 99):.1f}, max {np.nanmax(delays):.1f}")
    rows = []
    head = f"{'clock diff':>10} {'rule':9} {'pct':>5} | {'p50':>6} {'p95':>6} {'p99':>6} {'max':>6} | {'growth/h':>8} | {'whole-frame edits':>17} {'plc':>5} {'silence%':>9} | ratio ppm"
    print(head)
    for ppm in (0, 30, -30, 100, -100, 300):
        for rule, pct in (("fixed", 0.99), ("frames", 0.99), ("resample", 0.99), ("resample", 0.97)):
            if rule == "fixed" and ppm not in (0, 30, 100):
                continue
            capture = lambda q, k=1 + ppm * 1e-6: q * frame_ms * k          # the earbud's frame clock, in true time
            arrivals = np.arange(frames) * frame_ms * (1 + ppm * 1e-6) + frame_ms + delays
            p = run(arrivals, capture, frame_ms, rule=rule, pct=pct)
            s = summarise(p)
            rows.append({"ppm": ppm, "rule": rule, "pct": pct, **s})
            print(f"{ppm:>7} ppm {rule:9} {pct:>5} | {s['delay_p50']:>6} {s['delay_p95']:>6} {s['delay_p99']:>6} {s['delay_max']:>6} | "
                  f"{s['delay_growth_ms_per_hour']:>8} | {s['whole_frame_edits']:>17} {s['plc']:>5} {s['silence_percent']:>9} | "
                  f"{s['ratio_ppm_mean']:>5} (max {s['ratio_ppm_max']})", flush=True)
    if args.save:
        Path(args.save).write_text(json.dumps(rows, indent=1), encoding="utf-8")


if __name__ == "__main__":
    main()
