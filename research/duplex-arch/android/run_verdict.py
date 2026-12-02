"""Run the verdict measurements exactly as fixed in results/2026-12-01-phase5.md, and judge each run's validity.

    python run_verdict.py aac            # 4 runs of 10 min: 10 ms and 5 ms, each with engine 2 and with the SDK engine
    python run_verdict.py sbc            # the same with the music stream forced to SBC
    python run_verdict.py long --codec 1 --engine 3     # the one-hour run, with the configuration the rule selected
    python run_verdict.py aac --dry-run  # print what would be done, touch nothing
    python run_verdict.py sbc --peer pi --name "<part of the Pi's Bluetooth name>"     # the Raspberry Pi prototype as the earbud

It needs: the phone on USB with the measurement app installed, music playing on the phone to "Overtooth Dev Earbud".
It starts (and at the end stops) the PC earbud role itself, by PID, never by process name.
With --peer pi the earbud is the Raspberry Pi prototype: this script then starts nothing on the PC, and cannot see
whether music kept flowing (that is in the Pi's own logs); such runs are marked "music continuity not checked here".

What it does for each run: a 10 s throwaway after every restart of the earbud role, then the run; afterwards it checks
the validity rules (one session, at least 99 % of the expected packets, music flowing for the whole run according to
the earbud role's log) and prints the whole-run statistics. An invalid run is kept, marked, and repeated once.
Nothing is tuned here: the settings are the ones written down before measuring.

The phone's loudspeaker plays a quiet voice (gain 0.2) for the whole time. Say so before starting.
"""
from __future__ import annotations

import argparse, json, subprocess, sys, time
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
PRIVATE = ROOT / "private" / "duplex"
sys.path.insert(0, str(HERE.parent))
sys.path.insert(0, str(HERE))

ADB = r"C:\platform-tools\adb.exe"
FIXED = "pct=990 cap=60 qtarget=4 detail=true"
PLANS = {
    # (label, phone settings). Engines are interleaved so that a drifting link treats both alike.
    "short": [("10 ms, engine 2", "codec=1 engine=2"), ("10 ms, SDK engine", "codec=1 engine=3"),
              ("5 ms low delay, engine 2", "codec=5 engine=2"), ("5 ms low delay, SDK engine", "codec=5 engine=3")],
    # The Raspberry Pi prototype offers the three required configurations only (20, 10, 40 ms): no 5 ms mode.
    "pi": [("10 ms, engine 2", "codec=1 engine=2"), ("10 ms, SDK engine", "codec=1 engine=3"),
           ("20 ms, engine 2", "codec=0 engine=2"), ("20 ms, SDK engine", "codec=0 engine=3")],
}


def sh(*cmd, timeout=120) -> str:
    try:
        return subprocess.run(list(cmd), capture_output=True, timeout=timeout).stdout.decode("utf-8", "replace")
    except subprocess.TimeoutExpired:
        return ""


def earbud_log() -> str:
    path = PRIVATE / "earbud_stdout.txt"
    return path.read_text(encoding="utf-8", errors="replace") if path.exists() else ""


def restart_earbud(extra: list[str]):
    """Stops the earbud role this script (or an earlier session) started, by its recorded PID, and starts a new one."""
    stop_earbud()
    args = ["-u", "pc_earbud.py", "--seconds", "14400", "--offer-after", "6", "--voice", r"..\..\private\teeth\teeth.wav", *extra]
    out = open(PRIVATE / "earbud_stdout.txt", "w")
    err = open(PRIVATE / "earbud_stderr.txt", "w")
    p = subprocess.Popen([sys.executable, *args], cwd=HERE.parent, stdout=out, stderr=err,
                         creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
    (PRIVATE / "earbud.pid").write_text(str(p.pid), encoding="ascii")
    time.sleep(4)
    return p.pid


def alive(pid: int) -> bool:
    out = sh("powershell", "-NoProfile", "-Command", f"if (Get-Process -Id {pid} -ErrorAction SilentlyContinue) {{ 'yes' }}")
    return "yes" in out


def stop_earbud():
    pid_file = PRIVATE / "earbud.pid"
    if not pid_file.exists():
        return
    try:
        pid = int(pid_file.read_text().strip().lstrip("\ufeff"))
    except ValueError:
        return
    if not alive(pid):
        return
    (PRIVATE / "STOP").touch()                               # the role saves its report and exits
    for _ in range(30):
        if not alive(pid):
            break
        time.sleep(1)
    (PRIVATE / "STOP").unlink(missing_ok=True)


def one_run(spec: str) -> dict | None:
    """Runs the phone app once through run_phone.py and returns the summary of the result file."""
    import analyze_phase4
    before = set(p.name for p in (PRIVATE / "phone").glob("otd-*.json"))
    log_before = len(earbud_log())
    subprocess.run([sys.executable, str(HERE / "run_phone.py"), spec], cwd=HERE.parent, timeout=int(spec.split("seconds=")[1].split()[0]) + 400)
    new = sorted(p for p in (PRIVATE / "phone").glob("otd-*.json") if p.name not in before)
    if not new:
        return None
    s = analyze_phase4.summarise(new[-1], settle=15)
    said = earbud_log()[log_before:]
    s["music_gaps_logged"] = said.count("music gap")
    s["music_seen"] = "music_first_packet" in earbud_log()
    s["earbud_events"] = [line for line in said.splitlines() if "link_down" in line or "music_stop" in line or "music_suspend" in line][:10]
    s["result_file"] = new[-1].name
    # which microphone session of the earbud role's trace this run is: the role prints "mic_started" for each one,
    # in the order the trace records them (the report needs it: sample positions alone can match the wrong session)
    s["earbud_session"] = earbud_log()[:log_before].count("mic_started")
    return s


def valid(s: dict, seconds: int, engine: int) -> list[str]:
    """The validity rules written down before measuring. Returns the reasons a run is NOT valid (empty: valid)."""
    why = []
    # The app on the phone must be the build that has the SDK engine: an older build quietly plays engine=3 with
    # another engine and still writes "engine": 3. What the player says about itself is the evidence.
    says_sdk = "SDK core" in str(s.get("output") or "")
    if engine == 3 and not says_sdk:
        why.append("engine 3 was asked for but the app did not use the SDK engine (old build on the phone?)")
    if engine != 3 and says_sdk:
        why.append("the SDK engine ran although engine " + str(engine) + " was asked for")
    expected = seconds * 1000 / s["codec"]["frame_ms"]
    if s["sessions"] != 1:
        why.append(f"{s['sessions']} sessions (the link was reopened)")
    if s["frames"] < 0.99 * expected:
        why.append(f"{s['frames']} packets of {expected:.0f} expected")
    if not s["music_seen"]:
        why.append("no music packet was seen by the earbud role")
    if s["earbud_events"]:
        why.append("music or link interrupted: " + "; ".join(e.strip()[:60] for e in s["earbud_events"][:2]))
    return why


def music_in_window(trace: dict, start: float, seconds: float) -> dict:
    """Music packets the earbud role received between start and start + seconds (its own clock): how many, and the longest silence."""
    times = [t for t in trace.get("music", []) if start <= t <= start + seconds]
    edges = [start, *times, start + seconds]
    longest = max((b - a for a, b in zip(edges, edges[1:])), default=seconds)
    return {"music_packets": len(times), "music_longest_gap_ms": round(longest * 1000)}


def check_music(results: list, seconds: int):
    """After the earbud role has stopped and saved its trace: was music flowing through every run? Finalises validity.

    The earbud role opens one microphone session per run of the phone app, in order; session 0 is the warm-up.
    Rule (fixed before measuring): music packets present, and no silence longer than 1 s inside the run.
    """
    traces = sorted(PRIVATE.glob("*_pc-trace.json"), key=lambda p: p.stat().st_mtime)
    if not traces:
        for s in results:
            s["valid"] = False
            s.setdefault("why_not", []).append("the earbud role left no trace: music continuity unknown")
        return
    trace = json.loads(traces[-1].read_text(encoding="utf-8"))
    sessions = trace.get("sessions", [])[1:]                # without the warm-up
    measured = [s for s in results if "frames" in s]
    if trace.get("record_errors"):
        print("earbud trace: recorder errors", trace["record_errors"], trace.get("last_record_error"))
    for k, s in enumerate(measured):
        if k >= len(sessions):
            s["valid"] = False
            s["why_not"].append("no matching session in the earbud trace")
            continue
        m = music_in_window(trace, sessions[k]["t"], seconds)
        s.update(m)
        if m["music_packets"] == 0:
            s["valid"] = False
            s["why_not"].append("no music during the run")
        elif m["music_longest_gap_ms"] > 1000:
            s["valid"] = False
            s["why_not"].append(f"music stopped for {m['music_longest_gap_ms']} ms during the run")
        print(f"{s['label']:28} music packets {m['music_packets']}, longest gap {m['music_longest_gap_ms']} ms -> {'VALID' if s['valid'] else 'INVALID: ' + '; '.join(s['why_not'])}")


def conditions(args, seconds: int, earbud_args: list[str]) -> dict:
    """What every run of this invocation shares, written into each result so a report can say what was measured."""
    def git(*a):
        return sh("git", "-C", str(HERE.parent), *a).strip()
    props = HERE.parents[1] / "overtooth-android" / "gradle.properties"
    sdk = next((l.split("=", 1)[1].strip() for l in props.read_text(encoding="utf-8").splitlines() if l.startswith("overtoothSdkVersion=")), None) if props.exists() else None
    return {"date": time.strftime("%Y-%m-%d %H:%M:%S"), "commit": git("rev-parse", "--short", "HEAD"),
            "uncommitted_changes": bool(git("status", "--porcelain", "--", ".")), "plan": args.plan, "seconds": seconds,
            "peer": args.peer, "peer_name_part": args.name, "music": "sbc" if args.plan == "sbc" else "aac (offered first)",
            "music_source": "Showcase demo loop" if args.showcase_music else "played by a person", "phone_settings": FIXED,
            "earbud_args": earbud_args if args.peer == "pc" else None, "sdk_version": sdk}


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("plan", choices=["aac", "sbc", "long"])
    ap.add_argument("--seconds", type=int, help="override the length (default 600; 3600 for long). Shorter runs are screening, not verdicts")
    ap.add_argument("--codec", type=int, default=1, help="long: 1 = 10 ms, 5 = 5 ms low delay")
    ap.add_argument("--engine", type=int, default=3, help="long: 2 or 3 (the SDK engine)")
    ap.add_argument("--peer", choices=["pc", "pi"], default="pc", help="what plays the earbud: the PC role (default) or the Raspberry Pi prototype")
    ap.add_argument("--name", help="part of the earbud's Bluetooth name as the phone shows it (needed with --peer pi)")
    ap.add_argument("--showcase-music", action="store_true",
                    help="play the music with the Showcase's demo loop (debug build on the phone), started by this script "
                         "whenever the earbud role has been (re)started, instead of asking a person to press play")
    ap.add_argument("--dry-run", action="store_true")
    args = ap.parse_args()

    seconds = args.seconds or (3600 if args.plan == "long" else 600)
    runs = [(f"one hour, codec {args.codec}, engine {args.engine}", f"codec={args.codec} engine={args.engine}")] if args.plan == "long" else PLANS["pi" if args.peer == "pi" else "short"]
    earbud_args = ["--codecs", "sbc"] if args.plan == "sbc" else []
    if args.peer == "pi" and not args.name:
        ap.error("--peer pi needs --name")
    global FIXED
    if args.name:
        FIXED = FIXED + " name=" + args.name.replace(" ", "_")     # run_phone.py splits on spaces
    print(f"plan {args.plan}: {len(runs)} run(s) of {seconds} s; earbud: {'Raspberry Pi prototype (nothing is started on the PC)' if args.peer == 'pi' else 'PC role, args ' + str(earbud_args or '(default: AAC offered first)')}")
    for label, spec in runs:
        print(f"   {label:28} run_phone.py \"{spec} {FIXED} seconds={seconds}\"")
    if seconds < 600:
        print("NOTE: shorter than 600 s. These are screening runs and must not be reported as verdicts.")
    if args.dry_run:
        print("conditions recorded with every run:", json.dumps(conditions(args, seconds, earbud_args), ensure_ascii=False))
        return

    if "device" not in sh(str(Path(r"C:\platform-tools\adb.exe")), "devices").replace("List of devices attached", ""):
        sys.exit("the phone is not visible to adb: connect it by USB and allow debugging")
    if args.peer == "pc":
        pid = restart_earbud(earbud_args)
        print("earbud role started, PID", pid, "- warm-up run (discarded)")
    else:
        print("earbud: the Raspberry Pi prototype. Make sure music is playing to it. Warm-up run (discarded)")
    one_run("codec=1 pct=990 seconds=15" + (" name=" + args.name.replace(" ", "_") if args.name else ""))
    if args.showcase_music:
        sh(ADB, "-d", "shell", "am start -n dev.overtooth.showcase/.MainActivity --es call hangup --ez play true")
        time.sleep(6)
    if args.peer == "pc" and "music_first_packet" not in earbud_log():
        print("NO MUSIC is reaching the earbud role. Press play on the phone (output: Overtooth Dev Earbud). Waiting up to 60 s...")
        for _ in range(60):
            if "music_first_packet" in earbud_log():
                break
            time.sleep(1)
        else:
            stop_earbud()
            sys.exit("still no music: stopped without measuring")

    shared = conditions(args, seconds, earbud_args)
    results = []
    for label, spec in runs:
        for attempt in (1, 2):
            s = one_run(f"{spec} {FIXED} seconds={seconds}")
            if s is None:
                print(label, "-> no result file")
                results.append({"label": label, "attempt": attempt, "valid": False, "why_not": ["no result file"]})
                continue
            if args.peer == "pi":
                s["music_seen"] = True                    # not visible from here: judged from the Pi's logs
                s["earbud_events"] = []
            why = valid(s, seconds, int(spec.split("engine=")[1].split()[0]))
            s.update(label=label, attempt=attempt, valid=not why, why_not=why, music=args.plan if args.plan != "long" else "aac", planned_seconds=seconds,
                     peer=args.peer, conditions={**shared, "phone_spec": spec})
            results.append(s)
            w = s["delay_whole_ms"]
            print(f"{label:28} {'VALID  ' if not why else 'INVALID'} whole run: p50 {w['p50']} p95 {w['p95']} p99 {w['p99']} max {w['max']} ms | "
                  f"silent {s['silent_percent']} % | concealed {s['concealed_plc']} | inserted {s['inserted_frames']} dropped {s['dropped_frames']} | "
                  f"cpu {s['app_cpu_percent_of_one_core']} % {'; '.join(why)}", flush=True)
            if not why:
                break                                    # music continuity is judged at the end, from the earbud role's trace
    if args.peer == "pc":
        stop_earbud()
        check_music(results, seconds)
    else:
        for s in results:
            s["music_continuity"] = "not checked here: see the Raspberry Pi's logs for the same time"
    out = HERE.parent / "results" / f"phase5-verdict-{args.plan}-{time.strftime('%m%d-%H%M')}.json"
    out.write_text(json.dumps(results, indent=1, default=str), encoding="utf-8")
    print("saved", out.name, "- every run is in it, valid or not." + (" The earbud role has been stopped." if args.peer == "pc" else ""))
    # the report: statistics, anomalies (stalls with their class when the PC trace exists), SBC/AAC comparison, conditions
    report = [sys.executable, str(HERE.parent / "verdict_report.py"), str(out), "--title", f"Verdict {args.plan} ({args.peer}) {time.strftime('%Y-%m-%d')}",
              "--out", str(out.with_suffix(""))]
    traces = sorted(PRIVATE.glob("*_pc-trace.json"), key=lambda p: p.stat().st_mtime)
    if args.peer == "pc" and traces:
        report += ["--trace", str(traces[-1])]
    subprocess.run(report, cwd=HERE.parent)


if __name__ == "__main__":
    main()
