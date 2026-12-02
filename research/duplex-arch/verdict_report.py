"""Turn measurement results into one report: statistics per run, where things went wrong, and SBC against AAC.

    python verdict_report.py results/phase5-verdict-aac-*.json results/phase5-verdict-sbc-*.json --out results/x
    python verdict_report.py otd-1796126695.json otd-1796127404.json --music sbc --peer pi --out results/x
    python verdict_report.py --self-test

Inputs are the files run_verdict.py saves (every run, valid or not, with its conditions) or raw phone result files
(private/duplex/phone/otd-*.json; their music codec and peer are not in the file, so give --music / --peer). With
--trace <XXXX_pc-trace.json> (the PC earbud role's timing trace of the same time), every stall is also put into a
class by attribute_stalls.py: sender, peer-flow, radio, receiver or unclear.

For each run it reports, from the run itself and nothing else:
    delay        P50 / P95 / P99 / max of capture-to-loudspeaker, whole run and after the first 15 s
    loss         packets that never arrived (by sequence number), as a share of all packets sent
    silence      slots played as silence, and slots that were not the original sound (concealed, rebuilt, inserted)
    stalls       gaps of more than 70 ms between arriving packets: how many, the longest, and where (time into the run)
    link         link losses (the session reopened) and when the sound came back
    validity     the reasons run_verdict.py gave, and "screening" for runs shorter than 10 minutes
    conditions   what the run was: phone, app engine, frame, music codec, peer, settings, commit

The comparison table pairs SBC and AAC runs with the same frame length, engine and peer, valid runs only. A missing
partner is shown as missing, never filled in. Writes <out>.md and <out>.json.
"""
from __future__ import annotations

import argparse, json, sys
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
PHONE = HERE.parents[1] / "private" / "duplex" / "phone"
STALL_MS = 70.0
VERDICT_MINUTES = 10.0


def phone_file(name: str) -> Path | None:
    for p in (Path(name), PHONE / name):
        if p.exists():
            return p
    return None


def stalls_of(raw: dict, frame_ms: float) -> list[dict]:
    """Gaps of more than STALL_MS between packets arriving at the phone, with their place in the run."""
    s = np.array(raw.get("series_seq_sample_arrivalms") or [], float)
    if len(s) < 2:
        return []
    if s.shape[1] > 3:
        s = s[s[:, 3] == s[0, 3]]
    arrival = s[:, 2]
    gaps = np.diff(arrival)
    out = []
    for i in np.where(gaps > STALL_MS)[0]:
        out.append({"at_s": round(float((arrival[i] - arrival[0]) / 1000), 2), "ms": round(float(gaps[i])),
                    "frames_late": int(round(gaps[i] / frame_ms)) - 1})
    return out


def pick_session(trace: dict, frame_ms: float, packets: int, recorded: int | None = None) -> int | str:
    """The trace session of this run: the one run_verdict.py recorded, if any (checked against the frame length);
    otherwise the only session with the phone's frame length and about the same number of frames (within 2 %).
    Returns a reason instead of guessing when that is not unique: sample positions alone can match the wrong one."""
    sessions = trace.get("sessions", [])
    if recorded is not None:
        if recorded >= len(sessions):
            return f"the recorded session {recorded} is not in the trace ({len(sessions)} sessions)"
        if sessions[recorded].get("config", {}).get("frame_ms") != frame_ms:
            return f"the recorded session {recorded} has another frame length"
        return recorded
    fitting = []
    for k, x in enumerate(sessions):
        if x.get("config", {}).get("frame_ms") != frame_ms:
            continue
        last = sessions[k + 1]["first_frame_index"] if k + 1 < len(sessions) else len(trace["frames"])
        n = last - x["first_frame_index"]
        if abs(n - packets) / max(packets, 1) <= 0.02:
            fitting.append(k)
    if len(fitting) == 1:
        return fitting[0]
    return "ambiguous: several sessions of the trace fit this run" if fitting else "no session of the trace fits this run"


def row_from(summary: dict, raw: dict | None, meta: dict, trace: dict | None) -> dict:
    frame = summary["codec"]["frame_ms"]
    frames, missing = summary["frames"], summary.get("missing_by_sequence", 0)
    stalls = stalls_of(raw, frame) if raw else []
    row = {
        "label": meta.get("label") or summary.get("file") or summary.get("result_file"),
        "file": summary.get("result_file") or summary.get("file"),
        "music": meta.get("music", "unknown"), "peer": meta.get("peer", "unknown"),
        "frame_ms": frame, "engine": summary.get("engine"), "minutes": summary.get("minutes"),
        "valid": meta.get("valid"), "why_not": meta.get("why_not", []),
        # planned length when known (a valid 600 s run delivers a little less than 600 s of packets)
        "screening": (meta["planned_seconds"] < VERDICT_MINUTES * 60) if meta.get("planned_seconds")
                     else (summary.get("minutes") or 0) < VERDICT_MINUTES * 0.95,
        "delay_whole_ms": summary.get("delay_whole_ms"), "delay_steady_ms": summary.get("delay_steady_ms"),
        "delay_slope_ms_per_hour": summary.get("delay_slope_ms_per_hour"),
        "loss_percent": round(100 * missing / max(frames + missing, 1), 4),
        "silent_percent": summary.get("silent_percent"), "not_original_percent": summary.get("not_original_percent"),
        "whole_frame_edits_per_hour": summary.get("whole_frame_edits_per_hour"),
        "cpu_percent_of_one_core": summary.get("app_cpu_percent_of_one_core"),
        "stalls": len(stalls), "stall_longest_ms": max((x["ms"] for x in stalls), default=0),
        "stall_list": sorted(stalls, key=lambda x: -x["ms"])[:20],
        "link_losses": (raw or {}).get("link_losses", []),
        "conditions": meta.get("conditions") or conditions_of(raw, summary, meta),
    }
    if trace is not None and raw is not None:
        import attribute_stalls
        k = pick_session(trace, frame, frames, meta.get("earbud_session"))
        if isinstance(k, str):
            row["attribution"] = "not attributed: " + k
        else:
            try:
                a = attribute_stalls.attribute(raw, trace, k)
                row["attribution"] = {"session": k, "by_class": a["by_class"]}
                at = {x["at_s"]: x for x in a["list"]}
                for x in row["stall_list"]:
                    if x["at_s"] in at:
                        x["class"], x["why"] = at[x["at_s"]]["class"], at[x["at_s"]]["why"]
            except SystemExit as e:
                row["attribution"] = f"not attributed: {e}"
    return row


def conditions_of(raw: dict | None, summary: dict, meta: dict) -> dict:
    raw = raw or {}
    return {"phone": raw.get("device"), "engine": summary.get("engine"), "codec": summary.get("codec"),
            "music": meta.get("music", "unknown"), "peer": meta.get("peer", "unknown"), "output": summary.get("output"),
            "settings": {k: raw.get(k) for k in ("pct_permille", "hold_ms", "queue_ms", "adaptive", "seconds") if k in raw}}


def load(inputs: list[str], music: str, peer: str, trace_path: str | None) -> list[dict]:
    import analyze_phase4
    trace = json.loads(Path(trace_path).read_text(encoding="utf-8")) if trace_path else None
    rows = []
    for name in inputs:
        data = json.loads(Path(name).read_text(encoding="utf-8")) if Path(name).exists() else None
        if isinstance(data, list):                                  # a run_verdict.py result: a list of runs
            for run in data:
                if "codec" not in run:                              # a run that produced no result file
                    rows.append({"label": run.get("label"), "valid": False, "why_not": run.get("why_not", []), "missing_result": True})
                    continue
                f = phone_file(run.get("result_file", ""))
                raw = json.loads(f.read_text(encoding="utf-8")) if f else None
                meta = {"label": run.get("label"), "music": run.get("music", music), "peer": run.get("peer", peer),
                        "valid": run.get("valid"), "why_not": run.get("why_not", []), "conditions": run.get("conditions"),
                        "planned_seconds": run.get("planned_seconds") or (run.get("conditions") or {}).get("seconds"),
                        "earbud_session": run.get("earbud_session")}
                rows.append(row_from(run, raw, meta, trace))
        else:                                                       # a raw phone result file
            f = phone_file(name)
            if f is None:
                sys.exit(f"{name}: not found")
            raw = json.loads(f.read_text(encoding="utf-8"))
            if not raw.get("packets"):
                rows.append({"label": f.name, "valid": False, "why_not": ["no packets in the file"], "missing_result": True})
                continue
            summary = analyze_phase4.summarise(f, settle=15)
            rows.append(row_from(summary, raw, {"music": music, "peer": peer, "valid": None}, trace))
    return rows


def compare(rows: list[dict]) -> list[dict]:
    """SBC against AAC for the same frame length, engine and peer: judged-valid verdict runs only (not raw files that
    were never judged, not screening runs)."""
    groups: dict = {}
    for r in rows:
        if r.get("missing_result") or r.get("valid") is not True or r.get("screening"):
            continue
        groups.setdefault((r["frame_ms"], r["engine"], r["peer"]), {}).setdefault(r["music"], []).append(r)
    out = []
    for (frame, engine, peer), by in sorted(groups.items(), key=lambda kv: str(kv[0])):
        entry = {"frame_ms": frame, "engine": engine, "peer": peer}
        for music in ("aac", "sbc"):
            runs = by.get(music, [])
            entry[music] = None if not runs else {
                "runs": len(runs),
                "p50": float(np.median([x["delay_whole_ms"]["p50"] for x in runs])),
                "p99": float(np.median([x["delay_whole_ms"]["p99"] for x in runs])),
                "max": float(max(x["delay_whole_ms"]["max"] for x in runs)),
                "silent_percent": float(np.median([x["silent_percent"] for x in runs])),
                "loss_percent": float(np.median([x["loss_percent"] for x in runs])),
                "stalls_per_10min": float(np.median([x["stalls"] * 10 / max(x["minutes"], 1e-9) for x in runs])),
            }
        out.append(entry)
    return out


def fmt(v, unit=""):
    return "–" if v is None else (f"{v:g}{unit}" if isinstance(v, (int, float)) else str(v))


def markdown(rows: list[dict], comparison: list[dict], title: str) -> str:
    L = [f"# {title}", "", f"Generated by `verdict_report.py`. A stall is a gap of more than {STALL_MS:.0f} ms between arriving packets. "
         f"Runs shorter than {VERDICT_MINUTES:.0f} min are screening, not verdicts.", ""]
    L += ["## Runs", "", "| run | music | peer | frame | engine | min | valid | delay P50 / P95 / P99 / max ms | loss % | silent % | not original % | stalls (longest) | link losses | CPU % |",
          "|---|---|---|---|---|---|---|---|---|---|---|---|---|---|"]
    for r in rows:
        if r.get("missing_result"):
            L.append(f"| {r['label']} | | | | | | no result: {'; '.join(r['why_not'])} | | | | | | | |")
            continue
        d = r["delay_whole_ms"] or {}
        valid = "screening" if r["screening"] else ("yes" if r["valid"] else ("no: " + "; ".join(r["why_not"]) if r["valid"] is False else "not judged"))
        L.append(f"| {r['label']} | {r['music']} | {r['peer']} | {r['frame_ms']} ms | {r['engine']} | {r['minutes']} | {valid} | "
                 f"{fmt(d.get('p50'))} / {fmt(d.get('p95'))} / {fmt(d.get('p99'))} / {fmt(d.get('max'))} | {fmt(r['loss_percent'])} | "
                 f"{fmt(r['silent_percent'])} | {fmt(r['not_original_percent'])} | {r['stalls']} ({r['stall_longest_ms']} ms) | "
                 f"{len(r['link_losses'])} | {fmt(r['cpu_percent_of_one_core'])} |")
    L += ["", "## SBC against AAC (valid runs, medians)", ""]
    if not comparison:
        L.append("No valid runs to compare.")
    else:
        L += ["| frame | engine | peer | AAC P50 / P99 / max | SBC P50 / P99 / max | AAC silent % | SBC silent % | AAC stalls / 10 min | SBC stalls / 10 min |",
              "|---|---|---|---|---|---|---|---|---|"]
        for c in comparison:
            a, s = c["aac"], c["sbc"]
            cell = lambda x, k: "missing" if x is None else fmt(round(x[k], 4))
            trio = lambda x: "missing" if x is None else f"{x['p50']:g} / {x['p99']:g} / {x['max']:g}"
            L.append(f"| {c['frame_ms']} ms | {c['engine']} | {c['peer']} | {trio(a)} | {trio(s)} | {cell(a, 'silent_percent')} | "
                     f"{cell(s, 'silent_percent')} | {cell(a, 'stalls_per_10min')} | {cell(s, 'stalls_per_10min')} |")
    L += ["", "## Where things went wrong", ""]
    any_issue = False
    for r in rows:
        if r.get("missing_result") or (not r["stall_list"] and not r["link_losses"]):
            continue
        any_issue = True
        L.append(f"**{r['label']}** ({r['file']})")
        if isinstance(r.get("attribution"), dict):
            L.append(f"- stall classes (earbud trace, session {r['attribution']['session']}): {r['attribution']['by_class']}")
        elif r.get("attribution"):
            L.append(f"- {r['attribution']}")
        for x in r["stall_list"][:10]:
            L.append(f"- {x['at_s']} s: {x['ms']} ms without packets" + (f" — {x['class']}: {x['why']}" if "class" in x else ""))
        for x in r["link_losses"]:
            L.append(f"- link lost at {round(x.get('at_s', 0), 2)} s, sound back after {round(x.get('audio_back_after_ms', 0))} ms")
        L.append("")
    if not any_issue:
        L.append("No stall over the threshold and no link loss in these runs.")
    L += ["", "## Conditions", ""]
    for r in rows:
        if not r.get("missing_result"):
            L.append(f"- {r['label']}: `{json.dumps(r['conditions'], ensure_ascii=False, default=str)}`")
    return "\n".join(L) + "\n"


def self_test() -> int:
    """Two made-up raw runs (AAC and SBC, 10 ms): the stall, the loss and the comparison must come out as built."""
    rng = np.random.default_rng(3)
    import tempfile
    tmp = Path(tempfile.mkdtemp())
    names = []
    for music, stall_at, missing in (("aac", 3000, 0), ("sbc", 5000, 12)):
        n = 60000                                                   # 10 minutes of 10 ms frames
        arrive = np.arange(n) * 10.0 + rng.uniform(0, 4, n)
        arrive[stall_at:] += 150                                    # one 150 ms stall
        raw = {"codec": {"frame_ms": 10}, "engine": 3, "packets": n - missing, "missing_by_sequence": missing, "sessions": 1,
               "device": "test", "link_losses": [], "lateness_ms_p50": 2, "lateness_ms_p99": 4, "lateness_ms_max": 150,
               "series_seq_sample_arrivalms": [[q & 0xFFFF, q * 160, float(arrive[q]), 0] for q in range(n)],
               "capture_to_speaker_s_ms": [[t, 60 + (40 if music == "sbc" else 0)] for t in range(0, 600, 1)],
               "player": [{"played": n, "plc": 30, "concealed": 3}]}
        f = tmp / f"otd-{music}.json"
        f.write_text(json.dumps(raw), encoding="utf-8")
        names.append((str(f), music))
    # the same two runs as run_verdict.py saves them: judged, with the planned length, plus a 3-minute screening run
    import analyze_phase4
    verdict = []
    for f, music in names:
        s = analyze_phase4.summarise(Path(f), settle=15)
        s.update(label=f"10 ms {music}", music=music, peer="pc", valid=True, why_not=[], planned_seconds=600,
                 result_file=f, conditions={"seconds": 600}, earbud_session=None)
        verdict.append(s)
    s = dict(verdict[0], label="screening", planned_seconds=180, conditions={"seconds": 180})
    verdict.append(s)
    vfile = tmp / "verdict.json"
    vfile.write_text(json.dumps(verdict, default=str), encoding="utf-8")
    rows = load([str(vfile)], "unknown", "unknown", None)
    comp = compare(rows)
    raw_rows = load([names[0][0]], "aac", "pc", None)                  # a raw file: never judged, not compared
    trace = {"sessions": [{"config": {"frame_ms": 10}, "first_frame_index": 0}, {"config": {"frame_ms": 10}, "first_frame_index": 60000}],
             "frames": [[0, 0, 0, 0, 0]] * 120000}
    ok = (rows[0]["stalls"] == 1 and rows[0]["stall_longest_ms"] >= 145 and rows[0]["stall_list"][0]["at_s"] > 29
          and rows[1]["loss_percent"] == round(100 * 12 / 60000, 4) and not rows[0]["screening"] and rows[2]["screening"]
          and len(comp) == 1 and comp[0]["aac"]["runs"] == 1 and comp[0]["aac"]["p50"] == 60 and comp[0]["sbc"]["p50"] == 100
          and compare(raw_rows) == []
          and pick_session(trace, 10, 59990).startswith("ambiguous") and pick_session(trace, 10, 59990, 1) == 1
          and pick_session(trace, 5, 59990, 1).startswith("the recorded session"))
    print(markdown(rows, comp, "self-test")[:400])
    print("OK: stall, loss and comparison as built" if ok else f"FAILED: {[(r['stalls'], r['stall_longest_ms'], r['loss_percent']) for r in rows]} {comp}")
    return 0 if ok else 1


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("inputs", nargs="*")
    ap.add_argument("--music", default="unknown", help="music codec of raw phone files (aac / sbc)")
    ap.add_argument("--peer", default="unknown", help="earbud of raw phone files (pc / pi)")
    ap.add_argument("--trace", help="the PC earbud role's trace of the same time, to classify stalls")
    ap.add_argument("--title", default="Measurement report")
    ap.add_argument("--out", help="write <out>.md and <out>.json")
    ap.add_argument("--self-test", action="store_true")
    args = ap.parse_args()
    if args.self_test:
        sys.exit(self_test())
    if not args.inputs:
        ap.error("give result files, or --self-test")
    rows = load(args.inputs, args.music, args.peer, args.trace)
    comparison = compare(rows)
    md = markdown(rows, comparison, args.title)
    if args.out:
        Path(args.out + ".md").write_text(md, encoding="utf-8")
        Path(args.out + ".json").write_text(json.dumps({"runs": rows, "comparison": comparison}, indent=1, default=str), encoding="utf-8")
        print("wrote", args.out + ".md", "and", args.out + ".json")
    else:
        print(md)


if __name__ == "__main__":
    main()
