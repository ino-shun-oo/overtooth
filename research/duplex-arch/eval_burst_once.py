"""EXPERIMENT: does counting a held-back burst once (otd_playout.burst_once) give a better balance of delay and
sound than the SDK's rule, on real arrival records with real stalls? Simulation on measured link timings.

    python eval_burst_once.py otd-*.json [--save out.json]

For every record both rules play the same arrivals. Reported per frame length, summed over records: delay P50 and
P99 (median over records), share of time with delay more than 20 ms above the record's own P50, concealed and
silent shares. The SDK's rule is unchanged by this file.
"""
from __future__ import annotations

import argparse, json, sys
from pathlib import Path

import numpy as np

from otd_playout import run
from sim_playout import link_delays

PHONE = Path(__file__).resolve().parents[1].parent / "private" / "duplex" / "phone"


def measure(arrivals, frame_ms, **kw):
    p = run(arrivals, lambda q: q * frame_ms, frame_ms, rule="resample", pct=0.99, **kw)
    d = np.array(p.delays)[:, 1]
    slots = len(d)
    s = p.stats
    return {"p50": float(np.percentile(d, 50)), "p99": float(np.percentile(d, 99)), "max": float(d.max()),
            "high_share": float(np.mean(d > np.percentile(d, 50) + 20)), "slots": slots,
            "plc": s["plc"], "silence": s["silence"], "inserted": s["inserted"], "dropped": s["dropped"]}


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("records", nargs="+")
    ap.add_argument("--save")
    args = ap.parse_args()
    rows = []
    for name in args.records:
        path = Path(name) if Path(name).exists() else PHONE / name
        try:
            delays, frame_ms = link_delays(str(path))
        except Exception as e:                                   # empty or old records
            continue
        if len(delays) < 3000 or np.isnan(delays).all():
            continue
        arrivals = np.arange(len(delays)) * frame_ms + frame_ms + delays
        stalls = int((np.diff(arrivals[~np.isnan(arrivals)]) > 70).sum())
        a = measure(arrivals, frame_ms)
        b = measure(arrivals, frame_ms, burst_once=True)
        rows.append({"record": path.name, "frame_ms": frame_ms, "minutes": round(len(delays) * frame_ms / 60000, 2), "stalls": stalls, "sdk": a, "burst_once": b})
    by = {}
    for r in rows:
        by.setdefault(r["frame_ms"], []).append(r)
    print("SIMULATED on measured arrivals. Per frame length; medians over records unless summed.")
    for f in sorted(by):
        v = by[f]
        mins = sum(r["minutes"] for r in v)
        for rule in ("sdk", "burst_once"):
            slots = sum(r[rule]["slots"] for r in v)
            print(f"{f:>3} ms  {rule:10} records {len(v):3} ({mins:6.1f} min, stalls {sum(r['stalls'] for r in v):4}) | "
                  f"P50 {np.median([r[rule]['p50'] for r in v]):6.1f}  P99 {np.median([r[rule]['p99'] for r in v]):6.1f}  "
                  f"time >P50+20ms {100 * np.median([r[rule]['high_share'] for r in v]):5.2f} % | "
                  f"concealed {100 * sum(r[rule]['plc'] for r in v) / slots:6.3f} %  silent {100 * sum(r[rule]['silence'] for r in v) / slots:6.4f} %  "
                  f"edits {sum(r[rule]['inserted'] + r[rule]['dropped'] for r in v)}")
        with_stalls = [r for r in v if r["stalls"]]
        if with_stalls:
            dd = [r["burst_once"]["p50"] - r["sdk"]["p50"] for r in with_stalls]
            print(f"         records with stalls: {len(with_stalls)}; P50 change with burst_once: median {np.median(dd):+.1f} ms, range {min(dd):+.1f} .. {max(dd):+.1f}")
    if args.save:
        Path(args.save).write_text(json.dumps(rows, indent=1), encoding="utf-8")


if __name__ == "__main__":
    main()
