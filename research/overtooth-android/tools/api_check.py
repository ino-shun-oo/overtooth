"""Keep the SDK's public API under version control: dump it from the built AAR and compare with the committed file.

    python tools/api_check.py            # compare; exit 1 and print the difference if the API changed
    python tools/api_check.py --update   # accept the current API (do this together with a version bump and a CHANGELOG entry)

The public API is everything public in package dev.overtooth.sdk (not dev.overtooth.sdk.internal), plus the two
types from dev.overtooth.core that its signatures use: OvertoothError and OvertoothException. The rest of
dev.overtooth.core is the engine: public to Java, but outside the compatibility promise (see docs/VERSIONING.md).

Needs: a JDK (javap) and sdk/build/outputs/aar/sdk-release.aar (./gradlew --offline :sdk:assembleRelease).
"""
import argparse, difflib, os, subprocess, sys, tempfile, zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent.parent
AAR = HERE / "sdk" / "build" / "outputs" / "aar" / "sdk-release.aar"
API = HERE / "api" / "overtooth-sdk.api"
EXTRA = {"dev/overtooth/core/OvertoothError.class", "dev/overtooth/core/OvertoothException.class"}


def javap() -> str:
    home = os.environ.get("JAVA_HOME")
    return str(Path(home) / "bin" / "javap") if home else "javap"


def dump() -> str:
    if not AAR.exists():
        sys.exit(f"missing {AAR}: build it first (./gradlew --offline :sdk:assembleRelease)")
    with tempfile.TemporaryDirectory() as tmp:
        with zipfile.ZipFile(AAR) as aar:
            aar.extract("classes.jar", tmp)
        jar = Path(tmp) / "classes.jar"
        with zipfile.ZipFile(jar) as z:
            names = sorted(n for n in z.namelist() if n.endswith(".class") and (
                (n.startswith("dev/overtooth/sdk/") and "/internal/" not in n and n.count("/") == 3) or n in EXTRA))
        names = [n for n in names if not any(part.isdigit() for part in n[:-6].split("$")[1:])]   # no anonymous classes
        classes = [n[:-6].replace("/", ".") for n in names]
        out = subprocess.run([javap(), "-cp", str(jar), "-public", *classes], capture_output=True, text=True)
        if out.returncode:
            sys.exit(out.stderr)
    lines = [line.rstrip() for line in out.stdout.splitlines() if not line.startswith("Compiled from")]
    # BuildConfig is generated and R is empty: neither is API
    text, skip = [], False
    for line in lines:
        if line and not line.startswith(" ") and not line.startswith("}"):
            skip = ".BuildConfig " in line or ".R " in line or ".R$" in line
        if not skip:
            text.append(line)
    return "\n".join(text) + "\n"


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--update", action="store_true")
    args = ap.parse_args()
    current = dump()
    if args.update:
        API.parent.mkdir(exist_ok=True)
        API.write_text(current, encoding="utf-8", newline="\n")
        print(f"wrote {API.relative_to(HERE)} ({current.count(chr(10))} lines)")
        return
    if not API.exists():
        sys.exit(f"missing {API}: run with --update once")
    recorded = API.read_text(encoding="utf-8")
    if recorded == current:
        print(f"public API unchanged ({current.count(chr(10))} lines)")
        return
    sys.stdout.writelines(difflib.unified_diff(recorded.splitlines(True), current.splitlines(True), "recorded", "built"))
    removed = sum(1 for d in difflib.ndiff(recorded.splitlines(), current.splitlines()) if d.startswith("- "))
    print(f"\nThe public API changed ({removed} line(s) removed or altered). Removed or altered lines break apps: that is a "
          "major version (or, before 1.0, a minor one). Added lines are a minor version. Update the version in "
          "gradle.properties, add a CHANGELOG entry, then run this with --update.")
    sys.exit(1)


if __name__ == "__main__":
    main()
