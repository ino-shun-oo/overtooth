"""Builds the SDK's native library, libovertooth.so, for every Android ABI the SDK ships.

    python tools/build_native.py                      # all ABIs: arm64-v8a, armeabi-v7a, x86_64
    python tools/build_native.py --abi arm64-v8a      # one ABI

For each ABI it builds libopus (Opus 1.6.1, BSD 3-clause) from source with the NDK's CMake toolchain, then compiles
the JNI layer (sdk/src/main/cpp/overtooth_jni.c) and links the two into sdk/src/main/jniLibs/<abi>/libovertooth.so.
The shipped library exports only its seven JNI functions (libopus stays internal), drops unused code and is stripped;
the same library with its symbols and debug information is kept in build/native/symbols/<abi>/ for reading crash
stack traces (ndk-stack). Build products go under build/native/ and none of them are kept in Git.

Runs on Windows, Linux and macOS. Needs the Android SDK with an NDK and the SDK's CMake (which brings Ninja).

Environment (all optional):
    ANDROID_HOME / ANDROID_SDK_ROOT   the Android SDK (default: %LOCALAPPDATA%/Android/Sdk or ~/Android/Sdk)
    OVERTOOTH_NDK_VERSION             use this NDK (a folder name under <sdk>/ndk, e.g. 28.2.13676358); default: the newest
    OVERTOOTH_CMAKE_VERSION           use this CMake (a folder name under <sdk>/cmake, e.g. 3.22.1); default: the newest
    OPUS_SRC                          an unpacked opus-1.6.1 source tree
    OPUS_TARBALL                      or the release tarball (opus-1.6.1.tar.gz), unpacked into build/native/
    OPUS_SHA256                       checked against the tarball when given
"""
from __future__ import annotations

import argparse, hashlib, os, platform, shutil, subprocess, sys, tarfile
from pathlib import Path

HERE = Path(__file__).resolve().parent.parent
WORK = HERE / "build" / "native"
ABIS = ["arm64-v8a", "armeabi-v7a", "x86_64"]
TRIPLES = {"arm64-v8a": "aarch64-linux-android", "armeabi-v7a": "armv7a-linux-androideabi", "x86_64": "x86_64-linux-android"}
MIN_API = 26


def sdk_root() -> Path:
    for key in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        if os.environ.get(key):
            return Path(os.environ[key])
    if os.name == "nt":
        return Path(os.environ["LOCALAPPDATA"]) / "Android" / "Sdk"
    home = Path.home()
    return home / ("Library/Android/sdk" if sys.platform == "darwin" else "Android/Sdk")


def newest(folder: Path) -> Path:
    found = sorted((p for p in folder.iterdir() if p.is_dir()), key=lambda p: [int(x) if x.isdigit() else x for x in p.name.replace("-", ".").split(".")])
    if not found:
        sys.exit(f"nothing in {folder}")
    return found[-1]


def pick(folder: Path, env: str) -> Path:
    """The version named in the environment variable, else the newest one installed."""
    want = os.environ.get(env)
    if not want:
        return newest(folder)
    chosen = folder / want
    if not chosen.is_dir():
        sys.exit(f"{env}={want}, but {chosen} is not installed")
    return chosen


def host_tag() -> str:
    if os.name == "nt":
        return "windows-x86_64"
    return "darwin-x86_64" if sys.platform == "darwin" else "linux-x86_64"


def exe(name: str) -> str:
    return name + (".exe" if os.name == "nt" else "")


def run(cmd: list, cwd: Path | None = None, env: dict | None = None):
    done = subprocess.run([str(c) for c in cmd], cwd=cwd, capture_output=True, text=True, env=env)
    if done.returncode:
        sys.exit(f"failed: {' '.join(str(c) for c in cmd)[:300]}\n{done.stdout[-3000:]}\n{done.stderr[-3000:]}")
    return done


def opus_source() -> Path:
    if os.environ.get("OPUS_SRC"):
        return Path(os.environ["OPUS_SRC"])
    tarball = os.environ.get("OPUS_TARBALL")
    if tarball:
        data = Path(tarball).read_bytes()
        want = os.environ.get("OPUS_SHA256")
        got = hashlib.sha256(data).hexdigest()
        if want and want.lower() != got:
            sys.exit(f"{tarball}: SHA-256 {got} does not match OPUS_SHA256")
        WORK.mkdir(parents=True, exist_ok=True)
        with tarfile.open(tarball) as t:
            t.extractall(WORK, filter="data")
        return WORK / "opus-1.6.1"
    default = Path(os.environ.get("LOCALAPPDATA", str(Path.home()))) / "Temp" / "overtooth-opus-1.6.1" / "opus-1.6.1"
    if default.exists():
        return default
    sys.exit("no Opus source: set OPUS_SRC to an unpacked opus-1.6.1, or OPUS_TARBALL to the release tarball")


def build_abi(abi: str, sdk: Path, ndk: Path, cmake_bin: Path, src: Path):
    bindir = WORK / "opus" / abi
    bindir.mkdir(parents=True, exist_ok=True)
    lib = bindir / "libopus.a"
    # Paths of this machine must not end up in the binary: the same commit then builds the same bytes anywhere
    # (a test target is named by its commit; see docs/VERSIONING.md), and no local folder (user name) is shipped.
    # CMAKE_C_FLAGS adds to the NDK toolchain's own flags (checked: -ffunction-sections etc. stay).
    reproducible = f"-ffile-prefix-map={src}=opus-1.6.1 -ffile-prefix-map={bindir}=build -ffile-prefix-map={HERE}=."
    if not lib.exists():
        run([cmake_bin / exe("cmake"), "-S", src, "-B", bindir, "-G", "Ninja",
             f"-DCMAKE_MAKE_PROGRAM={cmake_bin / exe('ninja')}",
             f"-DCMAKE_TOOLCHAIN_FILE={ndk / 'build' / 'cmake' / 'android.toolchain.cmake'}",
             f"-DANDROID_ABI={abi}", f"-DANDROID_PLATFORM=android-{MIN_API}", "-DCMAKE_BUILD_TYPE=Release",
             "-DOPUS_BUILD_PROGRAMS=OFF", "-DOPUS_BUILD_TESTING=OFF", "-DBUILD_SHARED_LIBS=OFF",
             f"-DCMAKE_C_FLAGS={reproducible}"])
        run([cmake_bin / exe("cmake"), "--build", bindir, "--target", "opus"])
    tools = ndk / "toolchains" / "llvm" / "prebuilt" / host_tag() / "bin"
    out = HERE / "sdk" / "src" / "main" / "jniLibs" / abi
    out.mkdir(parents=True, exist_ok=True)
    symbols = WORK / "symbols" / abi
    symbols.mkdir(parents=True, exist_ok=True)
    full = symbols / "libovertooth.so"
    # -fvisibility=hidden + --exclude-libs: only the JNIEXPORT functions are visible; --gc-sections drops what they
    # do not reach (the NDK toolchain builds libopus with -ffunction-sections -fdata-sections)
    run([tools / exe("clang"), f"--target={TRIPLES[abi]}{MIN_API}", "-shared", "-O2", "-g", "-fPIC", "-Wall", "-Wextra", *reproducible.split(),
         "-fvisibility=hidden", "-ffunction-sections", "-fdata-sections",
         "-Wl,--gc-sections", "-Wl,--exclude-libs,ALL", "-Wl,--build-id=sha1", "-Wl,-z,max-page-size=16384",
         "-I", src / "include", "-o", full, HERE / "sdk" / "src" / "main" / "cpp" / "overtooth_jni.c", lib, "-lm"])
    run([tools / exe("llvm-strip"), "--strip-unneeded", "-o", out / "libovertooth.so", full])
    exported = [line.split()[-1] for line in run([tools / exe("llvm-nm"), "-D", "--defined-only", out / "libovertooth.so"]).stdout.splitlines()]
    unexpected = [name for name in exported if not name.startswith("Java_")]
    if unexpected:
        sys.exit(f"{abi}: exports more than the JNI functions: {unexpected[:5]}")
    shipped = (out / "libovertooth.so").read_bytes()
    for local in {str(HERE), str(HERE).replace("\\", "/"), str(src), str(src).replace("\\", "/"), str(Path.home())}:
        if local.encode() in shipped:
            sys.exit(f"{abi}: the shipped library contains a local path ({local}); check -ffile-prefix-map")
    print(f"built {abi:12} {(out / 'libovertooth.so').stat().st_size:>9} bytes, {len(exported)} exported "
          f"(with symbols: {full.stat().st_size} bytes in {full.parent.relative_to(HERE)})")


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--abi", action="append", choices=ABIS, help="build only these (default: all)")
    args = ap.parse_args()
    sdk = sdk_root()
    ndk = pick(sdk / "ndk", "OVERTOOTH_NDK_VERSION")
    cmake_bin = pick(sdk / "cmake", "OVERTOOTH_CMAKE_VERSION") / "bin"
    src = opus_source()
    if not (src / "include" / "opus.h").exists():
        sys.exit(f"{src} is not an Opus source tree")
    print(f"NDK {ndk.name}, CMake {cmake_bin.parent.name}, Opus source {src.name}, host {host_tag()} ({platform.machine()})")
    for abi in args.abi or ABIS:
        build_abi(abi, sdk, ndk, cmake_bin, src)


if __name__ == "__main__":
    main()
