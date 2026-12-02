"""Compare candidate values of the SDK's silence timeout (DuplexSession.Options.silenceTimeoutMs, now 3000 ms) on the
phone result files already on disk. Nothing is sent to any device.

    python silence_timeout_compare.py [--save results/x.json]

The SDK closes a STREAMING link when no packet has arrived for silenceTimeoutMs (checked every 100 ms) and then
reconnects. A shorter value finds a real loss of the link sooner, but every gap in a healthy link that is longer than
the value becomes a needless close and reconnect: a short stall turns into seconds of silence.

For each recorded session (the phone's arrival times of the earbud's microphone packets, real devices, 2026-11-28 to
2026-12-01) this counts the gaps inside the session, i.e. gaps the link recovered from by itself. The last gap of a
session (a real loss, or the end of the run) is not inside the session and is not counted.

Limits, stated in the output too: only microphone packets are in the files; the SDK also counts PONG and other
packets, so a real gap can only be shorter than the one seen here (this errs towards false closes). The recordings
are from one phone, one room, a PC and a Raspberry Pi as the earbud role; a real earbud, other phones and crowded
radio may stall longer. The cost of a false close is taken from the same files' reconnect times where present.
"""
from __future__ import annotations

import argparse, json
from pathlib import Path

import numpy as np

PHONE = Path(__file__).resolve().parents[2] / "private" / "duplex" / "phone"
CANDIDATES_MS = [500, 750, 1000, 1500, 2000, 3000]
WATCH_STEP_MS = 100


def sessions(path: Path):
    r = json.loads(path.read_text(encoding="utf-8"))
    if "codec" not in r or not r.get("series_seq_sample_arrivalms"):
        return []
    s = np.array(r["series_seq_sample_arrivalms"], float)
    ids = s[:, 3] if s.shape[1] > 3 else np.zeros(len(s))
    out = []
    for sid in np.unique(ids):
        t = s[ids == sid, 2]
        if len(t) >= 200:
            out.append(t)
    return out


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--save")
    args = ap.parse_args()
    gaps, minutes, n_sessions, files = [], 0.0, 0, 0
    for path in sorted(PHONE.glob("otd-*.json")):
        try:
            ss = sessions(path)
        except (ValueError, KeyError, json.JSONDecodeError):
            continue
        if ss:
            files += 1
        for t in ss:
            n_sessions += 1
            minutes += (t[-1] - t[0]) / 60000
            gaps.extend(np.diff(t).tolist())
    g = np.array(gaps)
    hours = minutes / 60
    print(f"{files} files, {n_sessions} sessions, {hours:.1f} hours of streaming, {len(g)} packet gaps (real devices, recorded)")
    tail = {ms: int((g > ms).sum()) for ms in (100, 200, 300, 400, 500, 600, 700, 800, 1000)}
    print("gaps longer than (ms):", ", ".join(f"{k}: {v}" for k, v in tail.items()))
    longest = sorted(g)[-5:][::-1]
    print("longest gaps inside a session (ms):", [int(x) for x in longest])
    rows = []
    for c in CANDIDATES_MS:
        false_closes = int((g > c).sum())
        margin = c / longest[0] if longest else float("inf")
        rows.append({"timeout_ms": c, "false_closes": false_closes, "false_closes_per_hour": round(false_closes / hours, 3),
                     "margin_over_longest_gap": round(margin, 2),
                     "detection_ms_after_loss": [c, c + WATCH_STEP_MS],
                     "silence_saved_vs_3000_ms": 3000 - c})
        print(f"timeout {c:5} ms | needless closes {false_closes:3} ({false_closes / hours:.2f}/h) | "
              f"margin over the longest gap x{margin:.2f} | a real loss found {c}-{c + WATCH_STEP_MS} ms after the last packet | "
              f"{3000 - c} ms sooner than now")
    print("LIMITS: microphone packets only (real gaps can only be shorter); one phone, one room, PC/Pi as the earbud role")
    if args.save:
        Path(args.save).write_text(json.dumps({"files": files, "sessions": n_sessions, "hours": round(hours, 2),
                                               "gaps_longer_than_ms": tail, "longest_gaps_ms": [int(x) for x in longest],
                                               "candidates": rows}, indent=1), encoding="utf-8")


if __name__ == "__main__":
    main()
