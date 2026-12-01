"""Drive the phone app from the PC for a list of settings and print one line per run.

    python run_phone.py "codec=1 seconds=60" "codec=0 adaptive=false hold=40 seconds=60" ...

Settings (all optional): codec (0 = 20 ms, 1 = 10 ms, 2 = 40 ms frames), seconds, play, adaptive, hold (ms),
queue (ms the output queue may hold), usage (Android audio usage number), gain.
Each run starts the app, waits for it to finish, pulls its result file into private/duplex/phone/ and
prints the headline numbers. The PC earbud (../pc_earbud.py) must already be running.
"""
import json, subprocess, sys, time
from pathlib import Path

ADB = r"C:\platform-tools\adb.exe"
OUT = Path(__file__).resolve().parents[3] / "private" / "duplex" / "phone"
REMOTE = "/sdcard/Android/data/dev.overtooth.otdhost/files"


def adb(*args, timeout=60):
    try:
        return subprocess.run([ADB, *args], capture_output=True, timeout=timeout).stdout.decode("utf-8", "replace")
    except subprocess.TimeoutExpired:
        return ""


def headline(r: dict) -> str:
    out = (f"frames {r['packets']:6} missing {r['missing_by_sequence']:3} sessions {r.get('sessions', 1)} "
           f"| lateness p50 {r['lateness_ms_p50']:.0f} p99 {r['lateness_ms_p99']:.0f} max {r['lateness_ms_max']:.0f} "
           f"| ping min {r.get('ping_rtt_ms_min', 0):.1f} med {r.get('ping_rtt_ms_p50', 0):.1f} "
           f"| cpu {r.get('app_cpu_percent_of_one_core', 0):.1f}%")
    if r.get("player"):
        keys = ("played", "concealed", "stall_slots", "late_dropped", "skipped", "trimmed", "grown", "shrunk", "plc", "fec", "underruns")
        for p in r["player"]:
            for k in keys:
                p.setdefault(k, 0)
        tot = {k: sum(p[k] for p in r["player"]) for k in keys}
        pend = sorted(r.get("output_pending_ms") or [0])
        out += (f" | played {tot['played']} concealed {tot['concealed']} stall {tot['stall_slots']} late {tot['late_dropped']} "
                f"skip {tot['skipped']} trim {tot['trimmed']} grow {tot['grown']} shrink {tot['shrunk']} "
                f"| plc {tot['plc']} fec {tot['fec']} silent {tot['concealed']} underruns {tot['underruns']} "
                f"| out queue {pend[len(pend) // 2]:.0f} ms "
                f"| capture->speaker p50 {r.get('capture_to_speaker_ms_p50', 0):.0f} p95 {r.get('capture_to_speaker_ms_p95', 0):.0f} "
                f"p99 {r.get('capture_to_speaker_ms_p99', 0):.0f} max {r.get('capture_to_speaker_ms_max', 0):.0f}")
        tt = [round(t) for p in r["player"] for t in p.get("trim_times_s", [])]
        if tt:
            out += f" | trims at s {tt[:12]}"
    return out


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    for spec in sys.argv[1:]:
        o = {"codec": "0", "seconds": "20", "gain": "0.2", "play": "true", "adaptive": "true", "queue": "10", "usage": "1", "pct": "995", "aaudio": "false", "aadev": "true", "engine": "2", "plc": "true", "detail": "true", "name": "Overtooth", "resample": "true", "cap": "60", "qtarget": "4", "pcm": "false", "battery": "false"}
        o.update(kv.split("=") for kv in spec.split())
        o["name"] = o["name"].replace("_", " ")           # settings are split on spaces: write a space in a name as _
        before = set(adb("shell", "ls", REMOTE).split())
        adb("shell", "am", "force-stop", "dev.overtooth.otdhost")
        cmd = ["shell", "am", "start", "-n", "dev.overtooth.otdhost/.Main", "--ez", "auto", "true", "--ei", "seconds", o["seconds"],
               "--ei", "codec", o["codec"], "--ez", "play", o["play"], "--ez", "adaptive", o["adaptive"], "--ei", "usage", o["usage"],
               "--ef", "gain", o["gain"], "--ei", "queue", o["queue"], "--ei", "pct", o["pct"], "--ez", "aaudio", o["aaudio"], "--ez", "aadev", o["aadev"], "--ei", "engine", o["engine"],
               "--ez", "plc", o["plc"], "--ez", "detail", o["detail"], "--es", "name", o["name"], "--ez", "resample", o["resample"], "--ei", "cap", o["cap"], "--ei", "qtarget", o["qtarget"], "--ez", "pcm", o["pcm"], "--ez", "battery", o["battery"]]
        if "hold" in o:
            cmd += ["--ei", "hold", o["hold"]]
        adb(*cmd)
        time.sleep(int(o["seconds"]) + 8)
        new = [f for f in adb("shell", "ls", REMOTE).split() if f not in before and f.endswith(".json")]
        if not new:
            print(spec, "-> no result file (connection failed?)", flush=True)
            continue
        stem = new[0].replace(".json", "")
        pcm = [f for f in adb("shell", "ls", REMOTE).split() if f.startswith(stem) and f.endswith(".pcm")]
        for f in new + [new[0].replace(".json", ".bin")] + pcm:
            adb("pull", f"{REMOTE}/{f}", str(OUT / f), timeout=180)
        r = json.loads((OUT / new[0]).read_text(encoding="utf-8"))
        print(f"{spec:40} | {new[0]} | {headline(r)}", flush=True)


if __name__ == "__main__":
    main()
