"""Run the SDK's life-cycle and endurance checks (sdk/src/androidTest/.../LifecycleCheck.java) on an emulator.

    python tools/run_lifecycle_check.py --serial emulator-5584 --start-emulator <AVD> \
        --suites cycles:1000 rapid:300 cancel recover nopermission leaks:300 --out ../duplex-arch/results/sw-lifecycle-x

It never touches a phone: the serial must be an emulator's ("emulator-NNNN"), every adb command names it, and the
adb server is never restarted. With --start-emulator it starts that AVD read-only, without audio and without a
window on the serial's port, and stops exactly that emulator at the end.

Before running it builds nothing: build first with
    ./gradlew --offline :sdk:assembleDebugAndroidTest
The report names the build that was tested (the SDK logs "<version>+<commit>[.dirty].<build>" when it starts).
Exit status 0 only if every suite passed.
"""
from __future__ import annotations

import argparse, json, os, re, subprocess, sys, time
from pathlib import Path

HERE = Path(__file__).resolve().parent.parent
APK = HERE / "sdk" / "build" / "outputs" / "apk" / "androidTest" / "debug" / "sdk-debug-androidTest.apk"
PACKAGE = "dev.overtooth.sdk.test"
RUNNER = f"{PACKAGE}/dev.overtooth.sdk.check.LifecycleCheck"


def sdk_root() -> Path:
    for key in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        if os.environ.get(key):
            return Path(os.environ[key])
    return Path(os.environ.get("LOCALAPPDATA", str(Path.home()))) / "Android" / "Sdk"


ADB = str(sdk_root() / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb"))
EMULATOR = str(sdk_root() / "emulator" / ("emulator.exe" if os.name == "nt" else "emulator"))


def adb(serial: str, *args: str, timeout: int = 120) -> str:
    done = subprocess.run([ADB, "-s", serial, *args], capture_output=True, text=True, timeout=timeout, encoding="utf-8", errors="replace")
    return done.stdout + done.stderr


def wait_boot(serial: str, seconds: int = 300):
    end = time.time() + seconds
    while time.time() < end:
        if adb(serial, "shell", "getprop", "sys.boot_completed", timeout=20).strip() == "1":
            return
        time.sleep(5)
    sys.exit(f"{serial} did not finish booting in {seconds} s")


def run_suite(serial: str, suite: str, count: int | None, timeout: int) -> dict:
    if suite == "nopermission":
        adb(serial, "shell", "pm", "revoke", PACKAGE, "android.permission.RECORD_AUDIO")
    else:
        adb(serial, "shell", "pm", "grant", PACKAGE, "android.permission.RECORD_AUDIO")
    adb(serial, "logcat", "-c")
    args = ["shell", "am", "instrument", "-w", "-e", "suite", suite] + (["-e", "count", str(count)] if count else []) + [RUNNER]
    started = time.time()
    out = adb(serial, *args, timeout=timeout)
    took = round(time.time() - started, 1)
    if suite == "nopermission":
        adb(serial, "shell", "pm", "grant", PACKAGE, "android.permission.RECORD_AUDIO")
    summary = re.search(r"INSTRUMENTATION_RESULT: summary=(.*)", out)
    passed = re.search(r"INSTRUMENTATION_RESULT: passed=(\w+)", out)
    log = adb(serial, "logcat", "-d", "-s", "OvertoothCheck:I", "Overtooth:I", "AndroidRuntime:E")
    build = re.search(r"Overtooth SDK (\S+), protocol", log)
    return {"suite": suite, "count": count, "seconds": took, "passed": bool(passed and passed.group(1) == "true"),
            "summary": summary.group(1).strip() if summary else out.strip()[-500:], "sdk_build": build.group(1) if build else None,
            "warnings": [l for l in log.splitlines() if " W " in l or " E " in l][:20]}


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--serial", required=True, help="an emulator, e.g. emulator-5584 (anything else is refused)")
    ap.add_argument("--start-emulator", metavar="AVD", help="start this AVD on the serial's port first, and stop it at the end")
    ap.add_argument("--suites", nargs="+", default=["cycles:100", "rapid:100", "cancel", "recover", "nopermission", "leaks:100"],
                    help="suite[:count] ...")
    ap.add_argument("--out", help="write <out>.json and <out>.md")
    ap.add_argument("--load", type=int, default=0, help="run this many busy loops inside the emulator meanwhile")
    ap.add_argument("--settle", type=int, default=60, help="seconds to wait after a fresh boot (with --start-emulator); the emulator audio service refused recorders for over 2 s even 30-60 s after boot")
    args = ap.parse_args()
    m = re.fullmatch(r"emulator-(\d+)", args.serial)
    if not m:
        sys.exit("refused: only an emulator serial (emulator-NNNN) is accepted; phones are managed by QA")
    if not APK.exists():
        sys.exit(f"missing {APK}: run ./gradlew --offline :sdk:assembleDebugAndroidTest first")
    emulator = None
    load_pids = []                                                  # the busy loops this run started, inside the emulator
    if args.start_emulator:
        emulator = subprocess.Popen([EMULATOR, "-avd", args.start_emulator, "-read-only", "-no-snapshot", "-no-audio", "-no-window",
                                     "-no-boot-anim", "-port", m.group(1)], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        time.sleep(10)
    try:
        wait_boot(args.serial)
        if emulator is not None:
            # just after boot the audio service refuses recorders for a few seconds (2026-12-02: AudioRecord came back
            # uninitialized; the SDK retries for 2 s and then reports FALLBACK_FAILED). Measure the SDK, not the boot.
            time.sleep(args.settle)
        info = {"serial": args.serial, "abi": adb(args.serial, "shell", "getprop", "ro.product.cpu.abi").strip(),
                "android": adb(args.serial, "shell", "getprop", "ro.build.version.release").strip(),
                "date": time.strftime("%Y-%m-%d %H:%M:%S"),
                "commit": subprocess.run(["git", "-C", str(HERE), "rev-parse", "--short=7", "HEAD"], capture_output=True, text=True).stdout.strip()}
        if args.load:
            # busy loops inside the emulator, to run the suites with the CPU loaded (QA-002 was seen under load)
            # Each loop runs detached inside the emulator and its process id is kept, so that this run stops exactly the
            # loops it started (before 2026-12-03 they were left running: 10 more with every run, found by QA).
            for _ in range(args.load):
                out = adb(args.serial, "shell", "nohup sh -c 'while :; do :; done' >/dev/null 2>&1 & echo $!").strip()
                if not out.isdigit():
                    sys.exit(f"could not start a busy loop: {out!r}")
                load_pids.append(out)
            time.sleep(5)
            running = [pid for pid in load_pids if adb(args.serial, "shell", f"test -d /proc/{pid} && echo alive").strip() == "alive"]
            if len(running) != len(load_pids):
                sys.exit(f"only {len(running)} of {len(load_pids)} busy loops are running")
            info["load_processes"] = len(running)
            info["loadavg_at_start"] = adb(args.serial, "shell", "cat", "/proc/loadavg").strip()
        print("installing", APK.name, "->", adb(args.serial, "install", "-r", "-t", str(APK), timeout=300).strip().splitlines()[-1])
        results = []
        for spec in args.suites:
            suite, _, n = spec.partition(":")
            count = int(n) if n else None
            r = run_suite(args.serial, suite, count, timeout=7200)
            results.append(r)
            print(f"{'PASS' if r['passed'] else 'FAIL'} {suite}{':' + n if n else ''} ({r['seconds']} s) {r['summary']}", flush=True)
        if args.load:
            info["loadavg_at_end"] = adb(args.serial, "shell", "cat", "/proc/loadavg").strip()
        report = {"environment": info, "sdk_build": next((r["sdk_build"] for r in results if r["sdk_build"]), None), "results": results,
                  "all_passed": all(r["passed"] for r in results)}
        if args.out:
            Path(args.out + ".json").write_text(json.dumps(report, indent=1), encoding="utf-8")
            lines = [f"# SDK life-cycle check — {info['date']}", "",
                     f"- build tested: `{report['sdk_build']}` (commit of the checkout running the check: `{info['commit']}`)",
                     f"- device: {args.serial} (emulator, Android {info['android']}, {info['abi']}); microphone silent", "",
                     "| suite | result | time | summary |", "|---|---|---|---|"]
            for r in results:
                lines.append(f"| {r['suite']}{':' + str(r['count']) if r['count'] else ''} | {'PASS' if r['passed'] else '**FAIL**'} | {r['seconds']} s | {r['summary']} |")
            warn = [w for r in results for w in r["warnings"]]
            if warn:
                lines += ["", "Warnings and errors logged:", ""] + [f"- `{w}`" for w in warn[:30]]
            Path(args.out + ".md").write_text("\n".join(lines) + "\n", encoding="utf-8")
            print("wrote", args.out + ".json and .md")
        sys.exit(0 if report["all_passed"] else 1)
    finally:
        if load_pids:
            adb(args.serial, "shell", "kill " + " ".join(load_pids))
            time.sleep(1)
            alive = [pid for pid in load_pids if adb(args.serial, "shell", f"test -d /proc/{pid} && echo alive").strip() == "alive"]
            if alive:
                adb(args.serial, "shell", "kill -9 " + " ".join(alive))
            print(f"busy loops stopped: {len(load_pids)}" + (f" ({len(alive)} needed kill -9)" if alive else ""), flush=True)
        if emulator is not None:
            adb(args.serial, "emu", "kill")
            try:
                emulator.wait(30)
            except subprocess.TimeoutExpired:
                emulator.kill()                                     # our own child process only


if __name__ == "__main__":
    main()
