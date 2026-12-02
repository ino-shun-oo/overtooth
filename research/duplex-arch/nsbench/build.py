"""Build the speexdsp trial program (speex_bench.c) for Android with the NDK, and report sizes.

    python nsbench/build.py <unpacked speexdsp-1.2.1>

speexdsp 1.2.1 (BSD-3-Clause, https://speex.org) is downloaded separately (its SHA-256 checked against Xiph's
SHA256SUMS.txt) and never kept in Git. Only its C sources are compiled here, with the flags below; none of its build
scripts are run. Output: nsbench/out/<abi>/speex_bench (an executable for adb shell) and the size of the library code.
"""
from __future__ import annotations

import os, subprocess, sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
TRIPLES = {"x86_64": "x86_64-linux-android", "arm64-v8a": "aarch64-linux-android"}
SOURCES = ["preprocess.c", "filterbank.c", "fftwrap.c", "kiss_fft.c", "kiss_fftr.c", "mdf.c"]
CONFIG = """#ifndef SPEEXDSP_CONFIG_TYPES_H
#define SPEEXDSP_CONFIG_TYPES_H
#include <stdint.h>
typedef int16_t spx_int16_t;
typedef uint16_t spx_uint16_t;
typedef int32_t spx_int32_t;
typedef uint32_t spx_uint32_t;
#endif
"""


def main():
    src = Path(sys.argv[1])
    lib = src / "libspeexdsp"
    sdk = Path(os.environ.get("ANDROID_HOME") or Path(os.environ["LOCALAPPDATA"]) / "Android" / "Sdk")
    ndk = sorted((sdk / "ndk").iterdir())[-1]
    host = "windows-x86_64" if os.name == "nt" else ("darwin-x86_64" if sys.platform == "darwin" else "linux-x86_64")
    clang = ndk / "toolchains" / "llvm" / "prebuilt" / host / "bin" / ("clang.exe" if os.name == "nt" else "clang")
    gen = HERE / "out" / "include" / "speex"
    gen.mkdir(parents=True, exist_ok=True)
    (gen / "speexdsp_config_types.h").write_text(CONFIG, encoding="utf-8")
    for abi, triple in TRIPLES.items():
        out = HERE / "out" / abi
        out.mkdir(parents=True, exist_ok=True)
        flags = [f"--target={triple}26", "-O2", "-DFLOATING_POINT", "-DUSE_KISS_FFT", "-DEXPORT=",
                 "-I", str(gen), "-I", str(HERE / "out" / "include"), "-I", str(src / "include"), "-I", str(lib)]
        objs = []
        for name in SOURCES:
            obj = out / (name + ".o")
            subprocess.run([str(clang), *flags, "-c", str(lib / name), "-o", str(obj)], check=True)
            objs.append(obj)
        subprocess.run([str(clang), *flags, str(HERE / "speex_bench.c"), *map(str, objs), "-lm", "-o", str(out / "speex_bench")], check=True)
        lib_bytes = sum(o.stat().st_size for o in objs)
        print(f"{abi}: speex_bench {(out / 'speex_bench').stat().st_size} bytes; speexdsp objects (preprocess + echo) {lib_bytes} bytes")


if __name__ == "__main__":
    main()
