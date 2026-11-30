"""Run the device-free research checks. Nothing opens a hardware transport."""

import argparse
import os
from pathlib import Path
import shlex
import subprocess
import sys
import tempfile

HERE = Path(__file__).resolve().parent
TESTS = {
    "verify_audio": ("audio_router.c",),
    "verify_media": ("media_resampler.c",),
    "verify_voice": ("voice_framer.c",),
    "duplex/verify_otd": ("duplex/otd_uplink.c",),
    "verify_transport": ("audio_router.c", "media_resampler.c", "media_buffer.c", "audio_session.c"),
}


def run(arguments):
    print("+", shlex.join(str(argument) for argument in arguments), flush=True)
    subprocess.run(arguments, cwd=HERE, check=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cc", default="zig", help="Zig, Clang or GCC executable")
    parser.add_argument("--sanitize", action="store_true", help="Enable undefined behavior instrumentation")
    parser.add_argument("--virtual-classic", action="store_true",
                        help="Run in-process AVDTP/eSCO using the pinned research dependencies")
    parser.add_argument("--opus-include", type=Path, help="Directory containing opus.h")
    parser.add_argument("--opus-library", type=Path, help="Compiled libopus archive for the host")
    parser.add_argument("--duplex-host", type=Path, help="Independent draft-0 overtooth_duplex.py")
    parser.add_argument("--duplex-stress-blocks", type=int, default=0,
                        help="Run this many simulated 10 ms ticks at each frame size")
    args = parser.parse_args()
    if bool(args.opus_include) != bool(args.opus_library):
        parser.error("--opus-include and --opus-library must be provided together")
    if (args.duplex_host or args.duplex_stress_blocks) and not args.opus_library:
        parser.error("Duplex host and stress checks require a libopus build")
    if args.duplex_stress_blocks < 0 or args.duplex_stress_blocks % 4:
        parser.error("--duplex-stress-blocks must be a nonnegative multiple of 4")

    compiler = [args.cc]
    if Path(args.cc).stem.lower() == "zig":
        compiler.append("cc")
    compiler.extend(("-std=c11", "-pedantic", "-Wall", "-Wextra", "-Wconversion", "-Werror", "-O2"))
    if args.sanitize:
        compiler.append("-fsanitize=undefined")

    for generator in ("design_mic_filters.py", "design_media_filter.py"):
        run([sys.executable, generator, "--check"])
    run([sys.executable, "-m", "unittest", "test_profiles", "test_trial_audio"])
    with tempfile.TemporaryDirectory(prefix="overtooth-offline-") as directory:
        suffix = ".exe" if os.name == "nt" else ""
        math_library = [] if os.name == "nt" else ["-lm"]
        for name, sources in TESTS.items():
            exe = Path(directory) / (Path(name).name + suffix)
            run([*compiler, *sources, f"{name}.c", *math_library, "-o", str(exe)])
            run([str(exe)])
        if args.opus_library:
            exe = Path(directory) / ("exercise_duplex" + suffix)
            run([*compiler, "-isystem", str(args.opus_include.resolve()),
                 *TESTS["verify_transport"], "duplex/exercise_duplex.c", "duplex/otd_uplink.c",
                 "duplex/otd_opus.c", str(args.opus_library.resolve()), *math_library, "-o", str(exe)])
            if args.duplex_host:
                run([sys.executable, "duplex/test_host_interop.py", "--host",
                     str(args.duplex_host.resolve()), "--endpoint", str(exe)])
                if args.virtual_classic:
                    run([sys.executable, "virtual_duplex.py", "--host",
                         str(args.duplex_host.resolve()), "--endpoint", str(exe)])
            if args.duplex_stress_blocks:
                for frame_size in (10, 20, 40):
                    run([str(exe), "stress", str(frame_size), str(args.duplex_stress_blocks), "2"])
    if args.virtual_classic:
        run([sys.executable, "virtual_classic.py"])


if __name__ == "__main__":
    main()
