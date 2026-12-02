"""How the SDK's playout rule copes with what a real link can do: extreme and changing clock drift, link outages,
lost stretches. Simulation on a measured link.

    python sim_robustness.py private/duplex/phone/otd-1796126695.json [--minutes 20] [--save out.json]

The packet timings are a real run (its per-frame delay with the measured drift taken out), repeated to the length
asked for. What is added artificially is written in each scenario's name. The rule is the SDK's: speed correction
within 0.5 %, 99 % coverage, hold capped 60 ms over the quickest packets, 10 s window, concealment up to 60 ms then
silence (otd_playout.py, checked against the Java engine by sdk-core's PlayoutReferenceTest).

Outages are modelled as RFCOMM behaves: nothing is lost, the packets of the outage wait and then arrive together
when the link moves again. "Lost" stretches (the link dropped and was reopened) never arrive.

For each scenario: delay P50 / P99 / max, silence and not-original shares, whole-frame edits, and for an outage the
time until the delay is back within 5 ms of where it was before (recovery). Everything printed is SIMULATED.
"""
from __future__ import annotations

import argparse, json, math
from pathlib import Path

import numpy as np

from otd_playout import run, summarise
from sim_playout import link_delays


def scenario(delays: np.ndarray, frame_ms: float, minutes: float, ppm_of=None, outage=None, lost=None) -> dict:
    n = int(minutes * 60000 / frame_ms)
    d = np.resize(delays, n).astype(float)
    q = np.arange(n)
    if ppm_of is None:
        clock = q * frame_ms
    else:                                                       # the earbud's clock: rate changes with time
        rate = 1 + np.array([ppm_of(i * frame_ms / 60000) for i in q]) * 1e-6
        clock = np.concatenate(([0.0], np.cumsum(rate[:-1] * frame_ms)))
    arrivals = clock + frame_ms + d
    if outage is not None:                                      # (start s, length s): the link holds everything
        a0, length = outage
        release = a0 * 1000 + length * 1000
        held = (arrivals >= a0 * 1000) & (arrivals < release)
        arrivals[held] = release + np.arange(held.sum()) * 0.25    # then delivers the queue in a burst
    if lost is not None:                                        # (start s, length s): never arrives
        a0, length = lost
        arrivals[(clock >= a0 * 1000) & (clock < (a0 + length) * 1000)] = math.nan
    p = run(arrivals, lambda k: clock[k] if k < len(clock) else k * frame_ms, frame_ms, rule="resample", pct=0.99)
    s = summarise(p)
    out = {k: s[k] for k in ("delay_p50", "delay_p99", "delay_max", "silence_percent", "not_original_percent", "whole_frame_edits",
                             "delay_growth_ms_per_hour", "ratio_ppm_mean", "ratio_ppm_max")}
    if outage is not None or lost is not None:
        a0, length = outage or lost
        dd = np.array(p.delays)
        before = dd[(dd[:, 0] > (a0 - 30) * 1000) & (dd[:, 0] < a0 * 1000), 1]
        base = float(np.median(before)) if len(before) else float("nan")
        after = dd[dd[:, 0] > (a0 + length) * 1000]
        settled = None
        for i in range(len(after)):                             # first moment from which 1 s stays within 5 ms
            window = after[i:i + int(1000 / frame_ms)]
            if len(window) and np.all(np.abs(window[:, 1] - base) < 5):
                settled = (after[i, 0] - (a0 + length) * 1000) / 1000
                break
        out["delay_before_ms"] = round(base, 1)
        out["peak_after_ms"] = round(float(after[:int(5000 / frame_ms), 1].max()), 1) if len(after) else None
        out["recovery_s"] = None if settled is None else round(settled, 2)
    return out


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("trace")
    ap.add_argument("--minutes", type=float, default=20)
    ap.add_argument("--save")
    args = ap.parse_args()
    delays, frame_ms = link_delays(args.trace)
    m = args.minutes
    cases = {
        "drift 0 ppm (reference)": dict(),
        "drift +1000 ppm": dict(ppm_of=lambda t: 1000),
        "drift -1000 ppm": dict(ppm_of=lambda t: -1000),
        "drift +4000 ppm (inside the 0.5 % range)": dict(ppm_of=lambda t: 4000),
        "drift +6000 ppm (outside the range)": dict(ppm_of=lambda t: 6000),
        f"drift ramp -200 -> +200 ppm over {m:g} min": dict(ppm_of=lambda t: -200 + 400 * t / m),
        "drift swinging +-150 ppm, period 5 min": dict(ppm_of=lambda t: 150 * math.sin(2 * math.pi * t / 5)),
        "outage 0.2 s at 5 min (held, then a burst)": dict(outage=(300, 0.2)),
        "outage 0.5 s at 5 min": dict(outage=(300, 0.5)),
        "outage 2 s at 5 min": dict(outage=(300, 2.0)),
        "outage 5 s at 5 min": dict(outage=(300, 5.0)),
        "lost 2 s at 5 min (never arrives)": dict(lost=(300, 2.0)),
        "outage 2 s at 5 min with +150 ppm": dict(outage=(300, 2.0), ppm_of=lambda t: 150),
    }
    rows = {}
    print(f"link: {args.trace} ({frame_ms} ms frames), {m:g} min per scenario. SIMULATED.")
    for name, kw in cases.items():
        r = scenario(delays, frame_ms, m, **kw)
        rows[name] = r
        extra = f" | before {r['delay_before_ms']} peak {r['peak_after_ms']} recovery {r['recovery_s']} s" if "recovery_s" in r else ""
        print(f"{name:46} p50 {r['delay_p50']:6} p99 {r['delay_p99']:6} max {r['delay_max']:7} | silent {r['silence_percent']:7}% "
              f"not orig {r['not_original_percent']:7}% edits {r['whole_frame_edits']:4} | growth {r['delay_growth_ms_per_hour']:7} ms/h "
              f"ratio {r['ratio_ppm_mean']:6} ppm{extra}", flush=True)
    if args.save:
        Path(args.save).write_text(json.dumps(rows, indent=1), encoding="utf-8")


if __name__ == "__main__":
    main()
