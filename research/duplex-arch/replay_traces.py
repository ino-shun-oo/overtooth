"""Replay measured arrival traces through the playout rule, old and new. Simulation on measured link timings.

    python replay_traces.py otd-1796043247.json otd-1796043624.json otd-1796044111.json [--save results/x.json]

For each trace (a phone result file with per-packet arrival times) it runs:
    old        the rule as measured on 2026-11-30 before the hold cap: window of 1024 packets, thresholds in frames
    old+cap    the same with the 60 ms cap (what the last runs of 2026-11-30 used)
    new        the 2026-12-01 rule: 10 s window, thresholds in ms, 60 ms cap (this is the SDK's rule)
The delay shown is the playout part only: from the moment a frame is complete in the earbud to the moment its slot is
played. Codec look-ahead, the frame itself and the output device are not in it (add about 10 + 2.5..6.5 + 30 ms).
"""
from __future__ import annotations

import argparse, json
from pathlib import Path

import numpy as np

from otd_playout import run, summarise
from sim_playout import link_delays

PHONE = Path(__file__).resolve().parents[2] / "private" / "duplex" / "phone"


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("traces", nargs="+")
    ap.add_argument("--save")
    args = ap.parse_args()
    rows = []
    for name in args.traces:
        path = Path(name) if Path(name).exists() else PHONE / name
        delays, frame_ms = link_delays(str(path))
        n = len(delays)
        arrivals = np.arange(n) * frame_ms + frame_ms + delays
        capture = lambda q: q * frame_ms
        stalls = int((np.diff(arrivals[~np.isnan(arrivals)]) > 70).sum())
        print(f"{path.name}: {frame_ms} ms frames, {n * frame_ms / 60000:.1f} min, link delay over the quickest: "
              f"p50 {np.nanmedian(delays):.1f}  p99 {np.nanpercentile(delays, 99):.1f}  max {np.nanmax(delays):.0f} ms, arrival gaps over 70 ms: {stalls}")
        for label, kw in (("old", dict(frame_scaled=True, cap_ms=1e9)), ("old+cap", dict(frame_scaled=True)), ("new", dict())):
            s = summarise(run(arrivals, capture, frame_ms, rule="resample", pct=0.99, **kw))
            rows.append({"trace": path.name, "frame_ms": frame_ms, "rule": label, **s})
            print(f"   {label:8} delay p50 {s['delay_p50']:5.1f} p95 {s['delay_p95']:5.1f} p99 {s['delay_p99']:5.1f} max {s['delay_max']:5.1f} | "
                  f"inserted {s['inserted']:3} dropped {s['dropped']:3} | concealed {s['plc']:4} silent {s['silence']:3} ({s['silence_percent']:.3f} %) | "
                  f"not original {s['not_original_percent']:.2f} %")
    if args.save:
        Path(args.save).write_text(json.dumps(rows, indent=1), encoding="utf-8")


if __name__ == "__main__":
    main()
