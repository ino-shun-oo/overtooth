"""Build the OTD host APK with the SDK's command-line tools only (no Gradle, no network).

    python build.py            ->  build/otd-host.apk, signed with a throwaway debug key

Needs: an Android SDK with build-tools and a platform, and a JDK on PATH.
The debug keystore is created under private/ and never leaves this machine.
"""
import os, shutil, subprocess, sys, zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
SDK = Path(os.environ.get("ANDROID_HOME") or Path(os.environ["LOCALAPPDATA"]) / "Android" / "Sdk")
TOOLS = sorted((SDK / "build-tools").iterdir())[-1]
PLATFORM = SDK / "platforms" / "android-34" / "android.jar"
OUT = HERE / "build"
# libopus for Android is built separately with the SDK's CMake (see results/2026-11-30-phase4.md); it is not kept here.
OPUS_LIB = HERE.parents[2] / "private" / "duplex" / "opus-android" / "libopus.a"
OPUS_INCLUDE = Path(os.environ.get("OPUS_INCLUDE", str(Path(os.environ["LOCALAPPDATA"]) / "Temp" / "overtooth-opus-1.6.1" / "opus-1.6.1" / "include")))
KEY = HERE.parents[2] / "private" / "duplex" / "debug.keystore"


def run(*cmd):
    print(">", " ".join(str(c) for c in cmd)[:160], flush=True)
    done = subprocess.run([str(c) for c in cmd], capture_output=True, text=True, shell=str(cmd[0]).endswith(".bat"), timeout=300)
    if done.returncode:
        sys.exit(done.stdout + done.stderr)


def main():
    shutil.rmtree(OUT, ignore_errors=True)
    (OUT / "classes").mkdir(parents=True)
    run(TOOLS / "aapt2.exe", "link", "-o", OUT / "base.apk", "-I", PLATFORM, "--manifest", HERE / "AndroidManifest.xml")
    # engine=3 plays out with the SDK's own engine: its sources are compiled in from the SDK project
    core = HERE.parents[1] / "overtooth-android" / "sdk-core" / "src" / "main" / "java"
    sources = list((HERE / "src").rglob("*.java")) + list(core.rglob("*.java"))
    run("javac", "-encoding", "UTF-8", "--release", "8", "-cp", PLATFORM, "-d", OUT / "classes", *sources)
    classes = list((OUT / "classes").rglob("*.class"))
    run(TOOLS / "d8.bat", "--lib", PLATFORM, "--min-api", "26", "--output", OUT, *classes)
    ndk = sorted((SDK / "ndk").iterdir())[-1] / "toolchains" / "llvm" / "prebuilt" / "windows-x86_64" / "bin" / "clang.exe"
    native = OUT / "libotdaudio.so"
    run(ndk, "--target=aarch64-linux-android28", "-shared", "-O2", "-fPIC", "-Wall", "-Wl,-z,max-page-size=16384",
        "-I", OPUS_INCLUDE, "-o", native, HERE / "jni" / "otdaudio.c", OPUS_LIB, "-laaudio", "-lm")
    with zipfile.ZipFile(OUT / "base.apk", "a", zipfile.ZIP_DEFLATED) as apk:
        apk.write(OUT / "classes.dex", "classes.dex")
        apk.write(native, "lib/arm64-v8a/libotdaudio.so")
    run(TOOLS / "zipalign.exe", "-f", "4", OUT / "base.apk", OUT / "aligned.apk")
    if not KEY.exists():
        KEY.parent.mkdir(parents=True, exist_ok=True)
        run("keytool", "-genkeypair", "-keystore", KEY, "-storepass", "android", "-keypass", "android", "-alias", "debug",
            "-keyalg", "RSA", "-keysize", "2048", "-validity", "3650", "-dname", "CN=Overtooth debug")
    run(TOOLS / "apksigner.bat", "sign", "--ks", KEY, "--ks-pass", "pass:android", "--key-pass", "pass:android",
        "--out", OUT / "otd-host.apk", OUT / "aligned.apk")
    print("built", OUT / "otd-host.apk", (OUT / "otd-host.apk").stat().st_size, "bytes")


if __name__ == "__main__":
    main()
