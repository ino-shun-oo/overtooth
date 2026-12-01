"""Builds the SDK's native library (libovertooth.so, arm64) with the NDK's compiler and a prebuilt libopus.

    python tools/build_native.py

libopus for Android is built separately from the Opus 1.6.1 sources with the SDK's CMake (see
research/duplex-arch/results/2026-11-30-phase4.md); this script only compiles the JNI layer and links. The result goes
to sdk/src/main/jniLibs/arm64-v8a/ and is not kept in Git.

Environment (optional): ANDROID_HOME, OPUS_LIB (path to libopus.a), OPUS_INCLUDE (directory with opus.h).
"""
import os, subprocess, sys
from pathlib import Path

HERE = Path(__file__).resolve().parent.parent
SDK = Path(os.environ.get("ANDROID_HOME") or Path(os.environ["LOCALAPPDATA"]) / "Android" / "Sdk")
OPUS_LIB = Path(os.environ.get("OPUS_LIB", str(HERE.parents[1] / "private" / "duplex" / "opus-android" / "libopus.a")))
OPUS_INCLUDE = Path(os.environ.get("OPUS_INCLUDE", str(Path(os.environ["LOCALAPPDATA"]) / "Temp" / "overtooth-opus-1.6.1" / "opus-1.6.1" / "include")))


def main():
    for needed in (OPUS_LIB, OPUS_INCLUDE / "opus.h"):
        if not needed.exists():
            sys.exit(f"missing {needed}: build libopus first, or set OPUS_LIB / OPUS_INCLUDE")
    clang = sorted((SDK / "ndk").iterdir())[-1] / "toolchains" / "llvm" / "prebuilt" / "windows-x86_64" / "bin" / "clang.exe"
    out = HERE / "sdk" / "src" / "main" / "jniLibs" / "arm64-v8a"
    out.mkdir(parents=True, exist_ok=True)
    cmd = [str(clang), "--target=aarch64-linux-android26", "-shared", "-O2", "-fPIC", "-Wall", "-Wextra", "-Wl,-z,max-page-size=16384",
           "-I", str(OPUS_INCLUDE), "-o", str(out / "libovertooth.so"), str(HERE / "sdk" / "src" / "main" / "cpp" / "overtooth_jni.c"),
           str(OPUS_LIB), "-lm"]
    done = subprocess.run(cmd, capture_output=True, text=True)
    if done.returncode:
        sys.exit(done.stdout + done.stderr)
    print("built", out / "libovertooth.so", (out / "libovertooth.so").stat().st_size, "bytes", done.stderr.strip())


if __name__ == "__main__":
    main()
