"""Summarise a long phone run (otd-*.json from the Phase 3 app): stability over time, not just averages.

    python analyze_long.py path/to/otd-XXXX.json

Prints: totals; every kind of hole in the played audio; how the delay and the jitter-buffer hold moved over the
run (first, middle and last part, to show drift); the worst stretches of the link; and what delay each amount of
buffering would have needed on this link ("delay against holes").
"""
from __future__ import annotations

import json, sys
from pathlib import Path

import numpy as np


def main(path: str) -> dict:
    r = json.loads(Path(path).read_text(encoding="utf-8"))
    frame_ms, rate = r["codec"]["frame_ms"], r["codec"]["rate"]
    s = np.array(r["series_seq_sample_arrivalms"], float)
    seq, sample, arrival = s[:, 0], s[:, 1], s[:, 2]
    minutes = (arrival[-1] - arrival[0]) / 60000
    print(f"{r['device']}: {len(s)} frames of {frame_ms} ms in {minutes:.1f} min, {r['sessions']} session(s), "
          f"{r['wire_kbit_s']:.1f} kbit/s, app CPU {r.get('app_cpu_percent_of_one_core', 0):.1f}% of one core")
    print(f"missing by sequence number: {r['missing_by_sequence']}   link losses: {r.get('link_losses')}")

    out = {"minutes": round(minutes, 1), "frames": len(s), "missing": r["missing_by_sequence"]}
    if r.get("player"):
        keys = ("played", "concealed", "late_dropped", "skipped", "trimmed", "grown", "shrunk")
        tot = {k: sum(p[k] for p in r["player"]) for k in keys}
        slots = tot["played"] + tot["concealed"] + tot["skipped"] + tot["grown"]
        holes = tot["concealed"] + tot["skipped"] + tot["trimmed"] + tot["grown"] + tot["shrunk"]
        print(f"played {tot['played']} frames. Holes or jumps in what was heard: {holes} ({100 * holes / slots:.3f}% of frames)")
        print(f"   frame not there in time (silence) {tot['concealed']}, playback thread late (frame dropped) {tot['skipped']}, "
              f"output queue too long (block dropped) {tot['trimmed']},")
        print(f"   buffer made longer (silence inserted) {tot['grown']}, buffer made shorter (frame dropped) {tot['shrunk']}")
        print(f"   output: {r['player'][-1].get('output')}")
        out.update(holes=holes, hole_percent=round(100 * holes / slots, 3), **tot)

    lat = arrival - sample * 1000 / rate
    # the earbud's clock and the phone's clock drift apart slowly: take the lateness against a running best-case line
    block = max(1, int(30000 / frame_ms))
    base = np.array([lat[max(0, i - block):i + block].min() for i in range(0, len(lat), block)])
    rel = lat - np.repeat(base, block)[:len(lat)]
    drift = (base[-1] - base[0]) / max(minutes, 1e-9)
    print(f"clock drift between the two ends: {drift:+.2f} ms per minute ({drift / 60:+.1f} parts per thousand... "
          f"{drift / 60 * 1000:+.0f} ppm)")
    print("lateness of packets (ms): median %.1f, 95%% %.1f, 99%% %.1f, 99.9%% %.1f, max %.1f"
          % tuple(np.percentile(rel, q) for q in (50, 95, 99, 99.9, 100)))
    out["lateness_ms"] = {str(q): round(float(np.percentile(rel, q)), 1) for q in (50, 95, 99, 99.9, 100)}
    out["drift_ppm"] = round(drift / 60 * 1000)

    t = (arrival - arrival[0]) / 1000
    worst = np.argsort(rel)[-8:][::-1]
    print("worst moments (s into the run, ms late):", [(round(float(t[i])), round(float(rel[i]))) for i in sorted(worst, key=lambda i: t[i])])
    stalls = np.where(np.diff(arrival) > 100)[0]
    print(f"gaps over 100 ms between packets: {len(stalls)}", [(round(float(t[i])), round(float(arrival[i + 1] - arrival[i]))) for i in stalls[:12]])
    out["gaps_over_100ms"] = len(stalls)

    print("if the phone held audio back by a fixed amount, share of frames that would have missed their turn:")
    curve = {}
    for hold in (10, 20, 30, 40, 50, 60, 80, 100, 150):
        curve[hold] = round(float(100 * np.mean(rel > hold)), 3)
        print(f"   {hold:3} ms -> {curve[hold]:.3f}%")
    out["late_percent_by_hold_ms"] = curve

    ages = np.array(r.get("capture_to_speaker_s_ms") or np.zeros((0, 2)))
    if len(ages):
        # the Phase 3 app numbered frames with 16 bits when labelling sound, so its figure jumps by one full turn
        # of the counter every 65536 frames. Take that back out.
        turn = 65536 * frame_ms
        ages[:, 1] = (ages[:, 1] + turn / 2) % turn - turn / 2
        third = len(ages) // 3
        parts = [ages[:third, 1], ages[third:2 * third, 1], ages[2 * third:, 1]]
        print("capture -> loudspeaker delay (ms): whole run median %.1f, 95%% %.1f, max %.1f; first/middle/last third medians %s"
              % (np.median(ages[:, 1]), np.percentile(ages[:, 1], 95), ages[:, 1].max(), [round(float(np.median(p)), 1) for p in parts]))
        print("   share of the time under 100 ms: %.1f%%" % (100 * np.mean(ages[:, 1] < 100)))
        out["delay_ms"] = {"p50": round(float(np.median(ages[:, 1])), 1), "p95": round(float(np.percentile(ages[:, 1], 95)), 1),
                           "max": round(float(ages[:, 1].max()), 1), "thirds": [round(float(np.median(p)), 1) for p in parts],
                           "under_100_percent": round(float(100 * np.mean(ages[:, 1] < 100)), 1)}
    hold = np.array(r.get("hold_trace_s_hold_target") or np.zeros((0, 3)))
    if len(hold):
        third = len(hold) // 3
        print("jitter-buffer hold (ms): median %.0f (target %.0f); first/middle/last third %s; largest %.0f"
              % (np.median(hold[:, 1]), np.median(hold[:, 2]),
                 [round(float(np.median(hold[i * third:(i + 1) * third, 1]))) for i in range(3)], hold[:, 1].max()))
        out["hold_ms"] = {"median": float(np.median(hold[:, 1])), "target": float(np.median(hold[:, 2])), "max": float(hold[:, 1].max())}
    pend = r.get("output_pending_ms")
    if pend:
        print("audio waiting in the phone's output: median %.0f ms" % np.median(pend))
        out["output_ms"] = round(float(np.median(pend)), 1)
    return out


if __name__ == "__main__":
    print(json.dumps(main(sys.argv[1])))
