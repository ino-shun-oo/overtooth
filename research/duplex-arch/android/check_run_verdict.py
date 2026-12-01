"""Run run_verdict.py end to end without a phone, an earbud role or adb, to check its own wiring.

    python android/check_run_verdict.py

run_verdict.py will be used once, on the day the devices are free, for runs that take hours. This replaces the three
things it touches (the phone run, the earbud role, the adb check) with stand-ins and runs its main() on made-up
results, so that the plumbing is known to work beforehand: the order of runs, the validity rules, the single retry of
an invalid run, the music check from the earbud trace, and the file it saves.

It proves nothing about measurements. Nothing here is a result.
"""
import json, sys, tempfile, time
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
sys.path.insert(0, str(HERE.parent))
import run_verdict as v                 # noqa: E402


def main():
    tmp = Path(tempfile.mkdtemp(prefix="overtooth-check-"))
    (tmp / "phone").mkdir()
    v.PRIVATE = tmp
    calls = []
    t_session = [100.0]                                        # start of each earbud session, on the earbud's clock

    def fake_run(spec: str):
        calls.append(spec)
        o = dict(kv.split("=") for kv in spec.split())
        seconds, engine, codec = int(o["seconds"]), int(o.get("engine", 2)), int(o["codec"])
        frame_ms = 5 if codec == 5 else 20 if codec == 0 else 10
        nth = len(calls)
        t_session.append(t_session[-1] + seconds + 20)
        # made-up outcome: the third measured run reconnects once (invalid), its retry is fine
        sessions = 2 if nth == 4 else 1
        return {"codec": {"frame_ms": frame_ms}, "engine": engine, "sessions": sessions, "frames": int(seconds * 1000 / frame_ms),
                "music_seen": True, "earbud_events": [], "result_file": f"otd-fake-{nth}.json",
                "output": "AudioTrack; libopus in the app" + ("; SDK core engine" if engine == 3 else ""),
                "delay_whole_ms": {"p50": 85.0, "p95": 95.0, "p99": 99.0, "max": 110.0}, "silent_percent": 0.0, "concealed_plc": 10,
                "inserted_frames": 0, "dropped_frames": 1, "app_cpu_percent_of_one_core": 9.0}

    def fake_stop():
        # the earbud role's trace: music all the way through, except a 3 s hole inside the last session
        sessions = [{"t": t, "first_frame_index": 0} for t in t_session[:-1]]
        music, t = [], 90.0
        hole = t_session[-2] + 30
        while t < t_session[-1]:
            if not (hole < t < hole + 3):
                music.append(round(t, 3))
            t += 0.023
        (tmp / "0000_pc-trace.json").write_text(json.dumps({"sessions": sessions, "music": music, "record_errors": 0}), encoding="utf-8")

    v.one_run = fake_run
    v.restart_earbud = lambda extra: 12345
    v.stop_earbud = fake_stop
    v.earbud_log = lambda: "music_first_packet"
    v.sh = lambda *a, **k: "List of devices attached\nFAKE\tdevice\n"
    saved = {}
    real_write = Path.write_text

    def capture(self, text, *a, **k):
        if self.name.startswith("phase5-verdict-"):
            saved["name"], saved["rows"] = self.name, json.loads(text)
            return len(text)
        return real_write(self, text, *a, **k)
    Path.write_text = capture
    sys.argv = ["run_verdict.py", "aac", "--seconds", "60"]
    try:
        v.main()
    finally:
        Path.write_text = real_write

    rows = saved["rows"]
    labels = [(r["label"], r["attempt"], r["valid"], "; ".join(r["why_not"])[:60]) for r in rows]
    for row in labels:
        print("  ", row)
    checks = {
        "a warm-up run came first": calls[0].startswith("codec=1 pct=990 seconds=15"),
        "four configurations were measured, engines interleaved": [c.split()[1] for c in calls[1:3]] == ["engine=2", "engine=3"],
        "the run with two sessions was marked invalid and repeated once": [r["attempt"] for r in rows if r["label"].startswith("5 ms low delay, engine 2")] == [1, 2],
        "its retry is valid": rows[3]["valid"] is True,
        "the run with a 3 s hole in the music was marked invalid afterwards": rows[-1]["valid"] is False and "music stopped" in "; ".join(rows[-1]["why_not"]),
        "every run is in the saved file, valid or not": len(rows) == 5 and any(not r["valid"] for r in rows),
        "the fixed settings were passed": all("pct=990 cap=60 qtarget=4" in c for c in calls[1:]),
    }
    for name, ok in checks.items():
        print(("OK   " if ok else "FAIL ") + name)
    sys.exit(0 if all(checks.values()) else 1)


if __name__ == "__main__":
    main()
