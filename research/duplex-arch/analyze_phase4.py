"""Summarise phone runs of the Phase 4 playout engine (result files written by the Android app).

    python analyze_phase4.py otd-1796040846.json [more.json ...] [--settle 15] [--save out.json]

For each run: the capture -> loudspeaker delay over the whole run and after `--settle` seconds, whether it grows
(median of each third, slope), how many frame slots were not the original sound and why, how many whole-frame
corrections were made per hour, and what the speed correction did.

Everything printed here is measured on the phone. The delay is sampled about four times a second (each time Android
reports an output timestamp), so a 60 s run has about 240 samples and its "P99" is close to its maximum.
"""
from __future__ import annotations

import argparse, json
from pathlib import Path

import numpy as np

PHONE = Path(__file__).resolve().parents[2] / "private" / "duplex" / "phone"


def summarise(path: Path, settle: float) -> dict:
    r = json.loads(path.read_text(encoding="utf-8"))
    frame = r["codec"]["frame_ms"]
    players = r.get("player", [])
    tot = {k: sum(p.get(k, 0) for p in players) for k in
           ("played", "plc", "fec", "concealed", "trimmed", "grown", "shrunk", "late_dropped", "late_slots", "stall_slots", "skipped", "underruns")}
    trims = [t for p in players for t in p.get("trim_times_s", [])]
    start_trims = sum(1 for t in trims if t < 1.0)
    slots = tot["played"] + tot["plc"] + tot["fec"] + tot["concealed"] + tot["grown"]
    a = np.array(r.get("capture_to_speaker_s_ms") or [[0, 0]], float)
    steady = a[a[:, 0] > settle]
    if len(steady) < 8:
        steady = a
    t, d = steady[:, 0], steady[:, 1]
    third = max(1, len(d) // 3)
    hours = max(r["packets"] * frame / 3.6e6, 1e-9)
    c = np.array(r.get("control_s_hold_error_ratioppm") or [[0, 0, 0, 0, 0, 0]], float)
    cs = c[c[:, 0] > settle] if (c[:, 0] > settle).sum() > 4 else c
    engine1 = r.get("engine") == 1
    out = {
        "file": path.name, "codec": r["codec"], "engine": r.get("engine"), "detail_log": r.get("detail"),
        "minutes": round(r["packets"] * frame / 60000, 1), "sessions": r.get("sessions", 1),
        "frames": r["packets"], "missing_by_sequence": r["missing_by_sequence"],
        "delay_whole_ms": {k: round(float(np.percentile(a[:, 1], q)), 1) for k, q in (("p50", 50), ("p95", 95), ("p99", 99), ("max", 100))},
        "delay_steady_ms": {k: round(float(np.percentile(d, q)), 1) for k, q in (("p50", 50), ("p95", 95), ("p99", 99), ("max", 100))},
        "delay_samples_steady": int(len(d)),
        "delay_thirds_ms": [round(float(np.median(d[i * third:(i + 1) * third])), 1) for i in range(3)],
        "delay_slope_ms_per_hour": round(float(np.polyfit(t, d, 1)[0]) * 3600, 1) if len(d) > 20 else None,
        "slots": slots,
        "concealed_plc": tot["plc"], "rebuilt_fec": tot["fec"], "silent": tot["concealed"],
        "inserted_frames": tot["grown"], "dropped_frames": tot["shrunk"],
        "discarded_blocks_at_start": start_trims, "discarded_blocks_later": tot["trimmed"] - start_trims if not engine1 else tot["trimmed"],
        "output_underruns": tot["underruns"], "arrived_after_its_turn": tot["late_dropped"], "ticks_served_late": tot["late_slots"],
        "silent_percent": round(100 * tot["concealed"] / max(slots, 1), 4),
        "not_original_percent": round(100 * (tot["plc"] + tot["fec"] + tot["concealed"] + tot["grown"]) / max(slots, 1), 3),
        "whole_frame_edits_per_hour": round((tot["grown"] + tot["shrunk"] + (tot["trimmed"] - start_trims)) / hours, 1),
        "hold_over_fastest_ms_p50": round(float(np.median(cs[:, 1])), 1),
        "speed_ppm": {"mean": round(float(cs[:, 3].mean())), "sd": round(float(cs[:, 3].std())), "max_abs": round(float(np.abs(cs[:, 3]).max()))},
        "output_queue_ms": {"min_p50": round(float(np.median(cs[:, 4])), 1), "max_p50": round(float(np.median(cs[:, 5])), 1)} if cs.shape[1] > 5 else None,
        "arrival_lateness_ms": {"p50": round(r["lateness_ms_p50"], 1), "p99": round(r["lateness_ms_p99"], 1), "max": round(r["lateness_ms_max"], 1)},
        "app_cpu_percent_of_one_core": round(r.get("app_cpu_percent_of_one_core", 0), 1),
        "output": players[0].get("output") if players else None,
    }
    return out


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("files", nargs="+")
    ap.add_argument("--settle", type=float, default=15, help="seconds after the start that count as settling")
    ap.add_argument("--save")
    args = ap.parse_args()
    rows = [summarise(PHONE / f if not Path(f).exists() else Path(f), args.settle) for f in args.files]
    for s in rows:
        c = s["codec"]
        print(f"{s['file']}  {c['frame_ms']} ms {c.get('app', 'voip')}{' fec' if c.get('fec') else ''}  engine {s['engine']}  {s['minutes']} min  sessions {s['sessions']}")
        print(f"   delay whole {s['delay_whole_ms']}  steady {s['delay_steady_ms']} (n={s['delay_samples_steady']})")
        print(f"   thirds {s['delay_thirds_ms']}  slope {s['delay_slope_ms_per_hour']} ms/h  hold {s['hold_over_fastest_ms_p50']} ms  speed ppm {s['speed_ppm']}")
        print(f"   plc {s['concealed_plc']} fec {s['rebuilt_fec']} silent {s['silent']} ({s['silent_percent']} %)  not original {s['not_original_percent']} %"
              f"  inserted {s['inserted_frames']} dropped {s['dropped_frames']} discarded later {s['discarded_blocks_later']}"
              f" underruns {s['output_underruns']}  -> {s['whole_frame_edits_per_hour']} edits/h  cpu {s['app_cpu_percent_of_one_core']} %")
    if args.save:
        Path(args.save).write_text(json.dumps(rows, indent=1), encoding="utf-8")


if __name__ == "__main__":
    main()
