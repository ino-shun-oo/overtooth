"""Try other jitter-buffer settings on the arrival traces already measured. Simulation; candidates only.

    python sweep_playout.py [--save results/x.json]

Three settings of the playout rule are varied around the ones in use (coverage 0.99, cap 60 ms, window 10 s):
    coverage   share of recent packets the hold is meant to cover
    cap        how far above the quickest packets the hold may follow the link
    window     how far back the hold looks
Each combination is replayed over every trace of a group, and the group's totals are printed. The delay is the playout
part only (add about 10 ms frame + 2.5..6.5 ms look-ahead + about 30 ms output for the figure a listener gets).

This does not change any setting. The verdict measurements use the settings written down beforehand; a candidate from
this table becomes a setting only after it has been measured on the phone as a screening run.
"""
from __future__ import annotations

import argparse, json
from pathlib import Path

import numpy as np

from otd_playout import run
from sim_playout import link_delays

PHONE = Path(__file__).resolve().parents[2] / "private" / "duplex" / "phone"
GROUPS = {
    "10 ms (30 min with music 11-30, 10 min x2, 3 min x2)": ["otd-1796030588.json", "otd-1796041396.json", "otd-1796042005.json",
                                                              "otd-1796044300.json", "otd-1796042846.json"],
    "5 ms low delay (3 min x3, 1 min x2)": ["otd-1796043247.json", "otd-1796043624.json", "otd-1796044111.json",
                                            "otd-1796041126.json", "otd-1796041263.json"],
}


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--save")
    args = ap.parse_args()
    rows = []
    for group, names in GROUPS.items():
        traces = []
        for name in names:
            if (PHONE / name).exists():
                delays, frame_ms = link_delays(str(PHONE / name))
                traces.append((np.arange(len(delays)) * frame_ms + frame_ms + delays, frame_ms))
        minutes = sum(len(a) * f for a, f in traces) / 60000
        print(f"\n{group}: {len(traces)} traces, {minutes:.0f} min")
        print(f"{'coverage':>8} {'cap':>4} {'window':>6} | {'p50':>5} {'p95':>5} {'p99':>5} {'max':>5} | {'concealed%':>10} {'silent%':>8} | {'edits/h':>7}")
        for pct in (0.97, 0.99, 0.995):
            for cap in (40.0, 60.0, 100.0):
                for window in (5000.0, 10000.0, 20000.0):
                    ages, slots, plc, silent, edits = [], 0, 0, 0, 0
                    for arrivals, frame_ms in traces:
                        p = run(arrivals, lambda q, f=frame_ms: q * f, frame_ms, rule="resample", pct=pct, cap_ms=cap, window_ms=window)
                        ages.append(np.array(p.delays)[:, 1])
                        slots += len(p.delays)
                        plc += p.stats["plc"] + p.stats["inserted"]
                        silent += p.stats["silence"]
                        edits += p.stats["inserted"] + p.stats["dropped"]
                    a = np.concatenate(ages)
                    row = {"group": group, "coverage": pct, "cap_ms": cap, "window_ms": window,
                           "delay_p50": round(float(np.percentile(a, 50)), 1), "delay_p95": round(float(np.percentile(a, 95)), 1),
                           "delay_p99": round(float(np.percentile(a, 99)), 1), "delay_max": round(float(a.max()), 1),
                           "concealed_percent": round(100 * plc / slots, 3), "silent_percent": round(100 * silent / slots, 4),
                           "whole_frame_edits_per_hour": round(edits / minutes * 60, 1)}
                    rows.append(row)
                    mark = "  <- in use" if (pct, cap, window) == (0.99, 60.0, 10000.0) else ""
                    print(f"{pct:8} {cap:4.0f} {window / 1000:5.0f}s | {row['delay_p50']:5} {row['delay_p95']:5} {row['delay_p99']:5} {row['delay_max']:5} | "
                          f"{row['concealed_percent']:10} {row['silent_percent']:8} | {row['whole_frame_edits_per_hour']:7}{mark}")
    if args.save:
        Path(args.save).write_text(json.dumps(rows, indent=1), encoding="utf-8")


if __name__ == "__main__":
    main()
