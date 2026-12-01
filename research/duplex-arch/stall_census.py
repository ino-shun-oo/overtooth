"""Count link stalls in the phone result files already on disk, and look at what else was happening at those moments.

    python stall_census.py [--min-minutes 0.9] [--save results/x.json]

A "stall" here is a gap of more than 70 ms between two consecutive microphone packets arriving at the phone (the
earbud sends one every 5 or 10 ms). For each stall the script also looks at the PING round trips the phone measured
around it: PING and PONG travel on the same channel, so a stall that also delays them is a stall of the channel (or
of the earbud role's event loop, which answers PING from the same loop that sends audio), not of the audio source.

What this cannot tell: whether the channel stalled in the PC's program, in the radio, or in the phone's Bluetooth
stack. The phone-side files hold arrival times only. The earbud role records its own send times since 2026-12-01
(pc_earbud.py, *_pc-trace.json); runs made before that have nothing to compare with.
"""
from __future__ import annotations

import argparse, json
from pathlib import Path

import numpy as np

PHONE = Path(__file__).resolve().parents[2] / "private" / "duplex" / "phone"


def census(path: Path):
    r = json.loads(path.read_text(encoding="utf-8"))
    if "codec" not in r or not r.get("series_seq_sample_arrivalms"):
        return None
    s = np.array(r["series_seq_sample_arrivalms"], float)
    if s.shape[1] > 3:
        s = s[s[:, 3] == s[0, 3]]                              # first session only: gaps between sessions are not stalls
    if len(s) < 500:
        return None
    frame = r["codec"]["frame_ms"]
    t = s[:, 2]
    gaps = np.diff(t)
    at = np.where(gaps > 70)[0]
    minutes = (t[-1] - t[0]) / 60000
    pings = np.array(r.get("pings_rtt_mid_pos") or np.zeros((0, 3)), float)
    slow_ping = 0
    for i in at:
        near = pings[(pings[:, 1] > t[i] - 600) & (pings[:, 1] < t[i + 1] + 600)] if len(pings) else pings
        if len(near) and near[:, 0].max() > 60:
            slow_ping += 1
    # how the stall ends: do the held-back packets arrive together (a queue emptied) or does the stream just resume?
    burst = [int((gaps[i + 1:i + 12] < 2.0).sum()) for i in at]
    return {"file": path.name, "frame_ms": frame, "minutes": round(float(minutes), 1), "stalls": int(len(at)),
            "stalls_per_hour": round(len(at) / minutes * 60, 1) if minutes > 0 else None,
            "longest_gap_ms": round(float(gaps.max()), 0),
            "gap_lengths_ms": [int(g) for g in np.sort(gaps[at])[::-1][:12]],
            "stalls_with_a_slow_ping_nearby": slow_ping, "pings": int(len(pings)),
            "packets_arriving_together_after_a_stall_median": float(np.median(burst)) if burst else None,
            "stall_times_s": [round(float((t[i] - t[0]) / 1000), 1) for i in at][:40]}


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--min-minutes", type=float, default=0.9)
    ap.add_argument("--save")
    args = ap.parse_args()
    rows = []
    for path in sorted(PHONE.glob("otd-*.json")):
        try:
            row = census(path)
        except (ValueError, KeyError, json.JSONDecodeError):
            continue
        if row and row["minutes"] >= args.min_minutes:
            rows.append(row)
    total_min = sum(r["minutes"] for r in rows)
    total = sum(r["stalls"] for r in rows)
    print(f"{len(rows)} runs, {total_min:.0f} minutes in all, {total} stalls ({total / total_min * 60:.1f} per hour)")
    slow = sum(r["stalls_with_a_slow_ping_nearby"] for r in rows)
    print(f"stalls with a PING round trip over 60 ms within 0.6 s: {slow} of {total}")
    lengths = sorted((g for r in rows for g in r["gap_lengths_ms"]), reverse=True)
    if lengths:
        print("gap lengths ms: median", int(np.median(lengths)), " 90th pct", int(np.percentile(lengths, 90)), " longest", lengths[0])
    print(f"{'file':22} {'frame':>5} {'min':>5} {'stalls':>6} {'/hour':>6} {'longest':>7}  times (s)")
    for r in rows:
        if r["minutes"] >= 2.5 or r["stalls"]:
            print(f"{r['file']:22} {r['frame_ms']:5} {r['minutes']:5} {r['stalls']:6} {r['stalls_per_hour']:6} {int(r['longest_gap_ms']):7}  {r['stall_times_s'][:10]}")
    # do stalls come in clusters? time between consecutive stalls inside a run
    between = [b - a for r in rows for a, b in zip(r["stall_times_s"], r["stall_times_s"][1:])]
    if between:
        b = np.array(between)
        print(f"time between consecutive stalls in a run: median {np.median(b):.1f} s; within 5 s of the previous: {(b < 5).mean() * 100:.0f} %")
    if args.save:
        Path(args.save).write_text(json.dumps({"runs": rows, "minutes": total_min, "stalls": total}, indent=1), encoding="utf-8")


if __name__ == "__main__":
    main()
