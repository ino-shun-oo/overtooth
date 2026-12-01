"""Renders the Showcase's demo track on the build machine and puts it into the app, so the app never has to.

    python tools/make_demo_assets.py

1. Runs the generator (showcase/src/test/.../DemoTrack.kt, through the unit-test task) to get two WAV files and the
   level envelope: the stereo loop, and its hands-free simulation (mono, band-limited).
2. Encodes both as FLAC (lossless, so the loop point stays clean) with PyAV.
3. Copies them to showcase/src/main/res/raw/ as demo_stereo.flac, demo_handsfree.flac and demo_levels.dat.

The files in res/raw are committed. A unit test (ShowcaseLogicTest.bundledDemoMatchesTheGenerator) fails if they no
longer match what the generator produces, so they cannot drift apart unnoticed. Re-run this after changing DemoTrack.kt.

Needs: JAVA_HOME (JDK 17), PyAV (pip install av), the Gradle setup of this project (offline is fine).
"""
import os, shutil, subprocess, sys, wave
from pathlib import Path

import av
import numpy as np

HERE = Path(__file__).resolve().parent.parent
OUT = HERE / "showcase" / "build" / "demo"
RAW = HERE / "showcase" / "src" / "main" / "res" / "raw"


def flac(src: Path, dst: Path):
    with wave.open(str(src), "rb") as w:
        rate, channels = w.getframerate(), w.getnchannels()
        pcm = np.frombuffer(w.readframes(w.getnframes()), dtype="<i2").reshape(-1, channels)
    container = av.open(str(dst), "w", format="flac")
    stream = container.add_stream("flac", rate=rate)
    stream.layout = "stereo"
    stream.format = "s16"
    block = 4096
    for at in range(0, len(pcm), block):
        frame = av.AudioFrame.from_ndarray(np.ascontiguousarray(pcm[at:at + block].T.reshape(1, -1, order="F")), format="s16", layout="stereo")
        frame.sample_rate = rate
        frame.pts = at
        for packet in stream.encode(frame):
            container.mux(packet)
    for packet in stream.encode(None):
        container.mux(packet)
    container.close()
    # decode it again: lossless means identical
    back = np.concatenate([f.to_ndarray().reshape(-1, channels) if f.format.is_packed else f.to_ndarray().T
                           for f in av.open(str(dst)).decode(audio=0)])
    if back.shape != pcm.shape or not np.array_equal(back.astype(np.int16), pcm):
        sys.exit(f"{dst.name}: the FLAC does not decode to the same samples as the WAV")
    print(f"{dst.name}: {dst.stat().st_size / 1e6:.2f} MB (WAV {src.stat().st_size / 1e6:.2f} MB), {len(pcm) / rate:.0f} s, lossless check passed")


def main():
    shutil.rmtree(OUT, ignore_errors=True)
    OUT.mkdir(parents=True)
    env = dict(os.environ, OVERTOOTH_DEMO_OUT=str(OUT))
    gradle = str(HERE / ("gradlew.bat" if os.name == "nt" else "gradlew"))
    done = subprocess.run([gradle, "--offline", ":showcase:testDebugUnitTest", "--tests", "*ShowcaseLogicTest.writeDemoFilesWhenAsked", "--rerun-tasks", "-q"],
                          cwd=HERE, env=env, capture_output=True, text=True, errors="replace")
    if done.returncode or not (OUT / "demo_stereo.wav").exists():
        sys.exit("the generator did not run:\n" + done.stdout[-2000:] + done.stderr[-2000:])
    RAW.mkdir(parents=True, exist_ok=True)
    flac(OUT / "demo_stereo.wav", RAW / "demo_stereo.flac")
    flac(OUT / "demo_handsfree.wav", RAW / "demo_handsfree.flac")
    shutil.copyfile(OUT / "demo_levels.bin", RAW / "demo_levels.dat")     # .dat: the repository ignores *.bin
    print("demo_levels.dat:", (RAW / "demo_levels.dat").stat().st_size, "bytes")


if __name__ == "__main__":
    main()
