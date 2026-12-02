"""What the PC earbud role's own timing trace says about a run, without the phone's side.

    python trace_census.py <XXXX_pc-trace.json> [...] [--save out.json]

The trace (pc_earbud.py, 2026-12-01 and later) holds, in the PC's clock:
    frames      for every microphone frame: when it was handed to the Bluetooth stack, how late its send tick ran,
                and how many bytes waited in this program's send queue
    completed   every "number of completed packets" event of the Bluetooth controller: packets from the PC that
                went out on the air (the microphone frames, plus a little signalling)
    music       the arrival time of every music (A2DP) packet from the phone

For each microphone session it reports:
    hand-over   the interval between frames handed over, and how late the send tick ran (median, P95, P99, max)
    completions the gaps between controller completions: a gap much longer than the frame interval means nothing the
                PC sent reached the air for that long ("radio" or "peer-flow" in attribute_stalls.py)
    music       the gaps between music packets arriving from the phone
    together    how often a long completion gap and a long music gap overlap: the two directions share one radio
                link, so if stalls of one direction come with stalls of the other, the cause is more likely the link
                (scheduling, interference, a mode change) than either end's software

It cannot say whether the phone received frames late: that needs the phone's record (attribute_stalls.py).
"""
from __future__ import annotations

import argparse, json
from pathlib import Path

import numpy as np


def stats(values) -> dict:
    v = np.asarray(values, float)
    if len(v) == 0:
        return {"n": 0}
    return {"n": int(len(v)), "p50": round(float(np.percentile(v, 50)), 1), "p95": round(float(np.percentile(v, 95)), 1),
            "p99": round(float(np.percentile(v, 99)), 1), "max": round(float(v.max()), 1)}


def spans(times: np.ndarray, threshold_ms: float) -> list[tuple[float, float]]:
    """Stretches longer than the threshold with no event, as (start s, end s)."""
    if len(times) < 2:
        return []
    gaps = np.diff(times) * 1000
    return [(float(times[i]), float(times[i + 1])) for i in np.where(gaps > threshold_ms)[0]]


def overlaps(a: list, b: list) -> int:
    """How many spans of a overlap at least one span of b."""
    n = 0
    for s0, e0 in a:
        if any(s1 < e0 and s0 < e1 for s1, e1 in b):
            n += 1
    return n


def census(trace: dict, threshold_ms: float = 70.0) -> list[dict]:
    frames = trace["frames"]
    completed = np.array([c[0] for c in trace.get("completed", [])], float)
    music = np.array(trace.get("music", []), float)
    out = []
    sessions = trace.get("sessions", [])
    for k, s in enumerate(sessions):
        first = s["first_frame_index"]
        last = sessions[k + 1]["first_frame_index"] if k + 1 < len(sessions) else len(frames)
        f = np.array(frames[first:last], float)
        if len(f) < 100:
            continue
        t0, t1 = float(f[0, 2]), float(f[-1, 2])
        frame_ms = s.get("config", {}).get("frame_ms")
        handover = np.diff(f[:, 2]) * 1000
        c = completed[(completed >= t0) & (completed <= t1)]
        m = music[(music >= t0) & (music <= t1)]
        cgaps = np.diff(c) * 1000 if len(c) > 1 else np.array([])
        mgaps = np.diff(m) * 1000 if len(m) > 1 else np.array([])
        c_long = spans(c, threshold_ms)
        m_long = spans(m, threshold_ms)
        late = f[:, 3]
        out.append({
            "session": k, "config": s.get("config"), "seconds": round(t1 - t0, 1), "frames": int(len(f)),
            "frames_per_s": round(len(f) / (t1 - t0), 2) if t1 > t0 else None,
            "handover_interval_ms": stats(handover),
            "tick_late_ms": stats(late),
            "ticks_late_over_10ms": int((late > 10).sum()), "ticks_late_over_30ms": int((late > 30).sum()),
            "send_queue_max_bytes": float(f[:, 4].max()), "frames_with_queue": int((f[:, 4] > 0).sum()),
            "completion_events": int(len(c)), "completion_gap_ms": stats(cgaps),
            "completion_gaps_over": {str(x): int((cgaps > x).sum()) for x in (30, 50, 70, 100, 150, 250)},
            "music_packets": int(len(m)), "music_gap_ms": stats(mgaps),
            "music_gaps_over": {str(x): int((mgaps > x).sum()) for x in (50, 70, 100, 150, 250)},
            f"completion_gaps_over_{threshold_ms:.0f}_with_music_gap": overlaps(c_long, m_long) if len(m) else None,
            f"music_gaps_over_{threshold_ms:.0f}_with_completion_gap": overlaps(m_long, c_long) if len(m) else None,
            "longest_completion_gaps": [{"at_s": round(a - t0, 2), "ms": round((b - a) * 1000)} for a, b in sorted(c_long, key=lambda x: x[0] - x[1])[:8]],
            "frame_ms": frame_ms,
        })
    return out


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("traces", nargs="+")
    ap.add_argument("--threshold", type=float, default=70.0, help="a gap longer than this counts as a stall (ms)")
    ap.add_argument("--save")
    args = ap.parse_args()
    result = {}
    for name in args.traces:
        trace = json.loads(Path(name).read_text(encoding="utf-8"))
        rows = census(trace, args.threshold)
        result[Path(name).name] = rows
        for r in rows:
            print(f"{Path(name).name} session {r['session']} ({r['frame_ms']} ms frames): {r['seconds']} s, {r['frames']} frames, "
                  f"{r['music_packets']} music packets")
            print(f"   hand-over ms {r['handover_interval_ms']}   tick late ms {r['tick_late_ms']}  (>30 ms: {r['ticks_late_over_30ms']})  "
                  f"queue max {r['send_queue_max_bytes']:.0f} B")
            print(f"   completion gaps ms {r['completion_gap_ms']}  over {r['completion_gaps_over']}")
            print(f"   music gaps ms {r['music_gap_ms']}  over {r['music_gaps_over']}")
            key_c = [k for k in r if k.startswith("completion_gaps_over_") and k.endswith("music_gap")][0]
            key_m = [k for k in r if k.startswith("music_gaps_over_") and k.endswith("completion_gap")][0]
            print(f"   together: {r[key_c]} completion stalls overlap a music stall; {r[key_m]} music stalls overlap a completion stall")
            print(f"   longest completion gaps {r['longest_completion_gaps']}")
    if args.save:
        Path(args.save).write_text(json.dumps(result, indent=1), encoding="utf-8")


if __name__ == "__main__":
    main()
