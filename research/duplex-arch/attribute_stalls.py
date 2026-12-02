"""Say where each link stall happened, by putting the earbud role's own timing next to the phone's.

    python attribute_stalls.py <phone otd-XXXX.json> <earbud XXXX_pc-trace.json> [--session K] [--save out.json]
    python attribute_stalls.py --self-test

A stall is a gap of more than 70 ms between two microphone packets arriving at the phone. For each one the earbud
role's trace (pc_earbud.py, 2026-12-01 and later) answers two questions about the same moment:

    did this program send late?        its send tick ran late, or frames sat in its own send queue
    did the controller stop sending?   no "packets completed" event from the Bluetooth controller during the gap

and the stall is put into one of five classes:

    sender        the program was late handing frames over (its tick ran more than 30 ms late)
    peer-flow     the program was on time, but its own send queue filled up while the controller completed nothing:
                  the channel was not allowed to send (the phone withheld RFCOMM credits, or L2CAP was held back)
    radio         the program was on time and its send queue stayed empty (the frames had gone down to the
                  controller), yet the controller completed none of them for most of the gap: they waited for air time
    receiver      the controller kept completing packets on time: they were on the air, and the delay is inside the
                  phone (its Bluetooth stack or the app's receive thread)
    unclear       the evidence does not fit one of the above

The two clocks are lined up through the audio itself: every frame carries its sample position, the earbud role logs
when it handed over the frame with that position, and the phone logs when the frame with that position arrived. No
wall-clock time is needed. Only valid for the PC earbud role; the Raspberry Pi prototype has its own logs.

First run on a real pair on 2026-12-02 (phone otd-1796116759 with the PC trace 1201-182051, session 0): one stall,
classed "radio". See results/2026-12-02-phase8.md.
"""
from __future__ import annotations

import argparse, json, sys
from pathlib import Path

import numpy as np


def attribute(phone: dict, trace: dict, session: int = -1) -> dict:
    frame_ms = phone["codec"]["frame_ms"]
    s = np.array(phone["series_seq_sample_arrivalms"], float)
    if s.shape[1] > 3:
        s = s[s[:, 3] == s[0, 3]]
    sessions = trace["sessions"]
    if session >= 0:
        k = session
    else:
        # sample positions start again at 0 in every session, so the wrong session can still share positions with the
        # phone's record and give a false alignment: only a session with the phone's frame size can match
        fitting = [i for i, x in enumerate(sessions) if x.get("config", {}).get("frame_ms", frame_ms) == frame_ms]
        if len(fitting) != 1:
            raise SystemExit(f"{len(fitting)} sessions of the earbud trace have {frame_ms} ms frames: choose one with --session")
        k = fitting[0]
    if sessions[k].get("config", {}).get("frame_ms", frame_ms) != frame_ms:
        raise SystemExit(f"session {k} of the earbud trace has {sessions[k]['config']['frame_ms']} ms frames, the phone {frame_ms} ms")
    first = sessions[k]["first_frame_index"]
    last = sessions[k + 1]["first_frame_index"] if k + 1 < len(sessions) else len(trace["frames"])
    f = np.array(trace["frames"][first:last], float)            # seq, pos, time s, tick lateness ms, backlog bytes
    if len(f) == 0:
        raise SystemExit("the earbud trace has no frames for that session")
    sent_at = dict(zip(f[:, 1].astype(np.int64), f[:, 2]))      # sample position -> PC time the frame was handed over
    completed = np.array([c[0] for c in trace.get("completed", [])], float)

    arrival, pos = s[:, 2], s[:, 1].astype(np.int64)
    gaps = np.diff(arrival)
    stalls = []
    # how long a frame normally takes from hand-over to arrival, to tell late hand-over from late delivery
    known = [(arrival[i] - sent_at[p] * 1000) for i, p in enumerate(pos) if p in sent_at]
    if len(known) < 50:
        raise SystemExit("the two files do not describe the same stream (no common sample positions)")
    offset = float(np.percentile(known, 5))                     # phone clock minus PC clock, plus the quickest transit
    for i in np.where(gaps > 70)[0]:
        p_before, p_after = pos[i], pos[i + 1]
        if p_before not in sent_at or p_after not in sent_at:
            stalls.append({"at_s": round(float((arrival[i] - arrival[0]) / 1000), 2), "gap_ms": round(float(gaps[i])), "class": "unclear", "why": "frame not in the earbud trace"})
            continue
        t0, t1 = sent_at[p_before], sent_at[p_after]            # PC time of the two hand-overs around the gap
        in_gap = f[(f[:, 2] >= t0) & (f[:, 2] <= t1 + gaps[i] / 1000)]
        late_tick = float(in_gap[:, 3].max()) if len(in_gap) else 0.0
        backlog = float(in_gap[:, 4].max()) if len(in_gap) else 0.0
        # the stretch of PC time during which the phone received nothing
        quiet_from = (arrival[i] - offset) / 1000
        quiet_to = (arrival[i + 1] - offset) / 1000
        done = completed[(completed >= quiet_from) & (completed <= quiet_to)]
        longest_without = float(np.max(np.diff(np.concatenate(([quiet_from], done, [quiet_to]))))) * 1000 if len(completed) else float("nan")
        transit = (arrival[i + 1] - offset) - sent_at[p_after] * 1000      # how long the frame after the gap took
        if late_tick > 30:
            cls, why = "sender", f"send tick ran {late_tick:.0f} ms late"
        elif not np.isnan(longest_without) and longest_without > 0.6 * gaps[i]:
            # one frame with its headers is about 45 bytes: more than two of them waiting means the channel was closed to us
            cls = "peer-flow" if backlog > 100 else "radio"
            why = f"controller completed nothing for {longest_without:.0f} ms; send queue reached {backlog:.0f} bytes"
        elif not np.isnan(longest_without) and longest_without < 0.3 * gaps[i] and transit > 0.5 * gaps[i]:
            cls, why = "receiver", f"controller kept completing (longest pause {longest_without:.0f} ms) but the frame took {transit:.0f} ms to arrive"
        else:
            cls, why = "unclear", f"tick late {late_tick:.0f} ms, longest pause in completions {longest_without:.0f} ms, transit {transit:.0f} ms"
        stalls.append({"at_s": round(float((arrival[i] - arrival[0]) / 1000), 2), "gap_ms": round(float(gaps[i])), "class": cls, "why": why})
    counts = {c: sum(1 for x in stalls if x["class"] == c) for c in ("sender", "peer-flow", "radio", "receiver", "unclear")}
    return {"frame_ms": frame_ms, "minutes": round(float((arrival[-1] - arrival[0]) / 60000), 1), "stalls": len(stalls), "by_class": counts,
            "recorder_errors": trace.get("record_errors", 0), "mode_changes": len(trace.get("mode", [])), "list": stalls}


def self_test():
    """Four made-up stalls, one of each kind, must be told apart."""
    rng = np.random.default_rng(1)
    n, frame = 6000, 10
    pc_time = 5.0 + np.arange(n) * frame / 1000                 # when the PC hands over frame q
    tick_late = np.zeros(n)
    arrive = (pc_time + 0.004) * 1000 + 123456.0 + rng.uniform(0, 3, n)     # phone clock: arbitrary offset
    completed = list(pc_time + 0.003)
    # A: the sender stalls 120 ms at frame 1000 (ticks run late, then catch up)
    for q in range(1000, 1012):
        late = max(0.0, 120 - (q - 1000) * frame)
        pc_time[q] += late / 1000
        tick_late[q] = late
        arrive[q] = (pc_time[q] + 0.004) * 1000 + 123456.0
    completed = [c for c in completed if not (pc_time[999] + 0.004 < c < pc_time[1000])] + list(pc_time[1000:1012] + 0.003)
    # B: the radio holds frames 3000..3011 for 150 ms: handed over on time, completed late, arrive together
    release = pc_time[3000] + 0.150
    arrive[3000:3012] = (release + 0.004) * 1000 + 123456.0 + np.arange(12) * 0.3
    completed = [c for c in completed if not (pc_time[3000] <= c < release)] + [release + 0.001 * k for k in range(12)]
    # C: the phone delivers frames 5000..5011 late although they were completed on time
    arrive[5000:5012] = (pc_time[5000] + 0.140) * 1000 + 123456.0 + np.arange(12) * 0.3
    # D: the phone stops granting credits at frame 4000 for 150 ms: frames pile up in the PC's send queue
    queue = np.zeros(n)
    release2 = pc_time[4000] + 0.150
    for q in range(4000, 4015):
        queue[q] = (q - 3999) * 45.0
    arrive[4000:4015] = (release2 + 0.004) * 1000 + 123456.0 + np.arange(15) * 0.3
    completed = [c for c in completed if not (pc_time[4000] <= c < release2)] + [release2 + 0.001 * k for k in range(15)]
    phone = {"codec": {"frame_ms": frame}, "series_seq_sample_arrivalms": [[q & 0xFFFF, q * 160, float(arrive[q]), 0] for q in range(n)]}
    trace = {"sessions": [{"t": 5.0, "first_frame_index": 0}], "completed": [[float(c), 1] for c in sorted(completed)],
             "frames": [[q & 0xFFFF, q * 160, float(pc_time[q]), float(tick_late[q]), float(queue[q])] for q in range(n)], "mode": []}
    out = attribute(phone, trace)
    got = [x["class"] for x in out["list"]]
    print("stalls found:", [(x["at_s"], x["gap_ms"], x["class"]) for x in out["list"]])
    ok = got == ["sender", "radio", "peer-flow", "receiver"]
    print("OK: the four kinds are told apart" if ok else "FAILED: expected sender, radio, peer-flow, receiver")
    return 0 if ok else 1


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("phone", nargs="?")
    ap.add_argument("trace", nargs="?")
    ap.add_argument("--session", type=int, default=-1, help="which microphone session of the earbud trace (default: the only one with the phone's frame size)")
    ap.add_argument("--save")
    ap.add_argument("--self-test", action="store_true")
    args = ap.parse_args()
    if args.self_test:
        sys.exit(self_test())
    if not args.phone or not args.trace:
        ap.error("give the phone result file and the earbud trace, or --self-test")
    out = attribute(json.loads(Path(args.phone).read_text(encoding="utf-8")), json.loads(Path(args.trace).read_text(encoding="utf-8")), args.session)
    print(f"{out['minutes']} min, {out['stalls']} stalls: {out['by_class']}   (recorder errors {out['recorder_errors']}, mode changes {out['mode_changes']})")
    for x in out["list"][:40]:
        print(f"  {x['at_s']:8.2f} s  {x['gap_ms']:4} ms  {x['class']:11} {x['why']}")
    if args.save:
        Path(args.save).write_text(json.dumps(out, indent=1), encoding="utf-8")


if __name__ == "__main__":
    main()
