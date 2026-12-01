"""Create the Phase 4 Pi source bundle on Windows or Linux."""

import argparse
import gzip
import hashlib
import io
from pathlib import Path
import tarfile

HERE = Path(__file__).resolve().parent
AUDIO = HERE.parent
FILES = (
    "audio_router.c", "audio_router.h", "mic_filters.h", "trial_audio.py",
    "duplex/otd_uplink.c", "duplex/otd_uplink.h", "duplex/otd_opus.c", "duplex/otd_opus.h",
    "linux/Makefile", "linux/README.md", "linux/pi_pcm.c", "linux/pi_pcm.h",
    "linux/pi_rfcomm.c", "linux/pi_ctl.py", "linux/route.py", "linux/radio.py",
    "linux/metrics.py", "linux/aac_build.py", "linux/media_diag.py", "linux/test_media_diag.py",
    "linux/test_route.py", "linux/test_metrics.py", "linux/test_pi_ctl.py",
    "linux/stereo_probe.py", "linux/test_stereo_probe.py",
)


def add(archive, name, data):
    member = tarfile.TarInfo("overtooth-phase4/" + name)
    member.size = len(data)
    member.mode = 0o644
    archive.addfile(member, io.BytesIO(data))


def bundle(destination):
    destination.parent.mkdir(parents=True, exist_ok=True)
    with destination.open("wb") as handle, gzip.GzipFile(fileobj=handle, filename="", mode="wb", mtime=0) as packed:
        with tarfile.open(fileobj=packed, mode="w") as archive:
            for name in sorted(FILES):
                data = (AUDIO / name).read_bytes().replace(b"\r\n", b"\n")
                add(archive, name, data)
            add(archive, "LICENSE", (AUDIO.parents[1] / "LICENSE").read_bytes())
    return hashlib.sha256(destination.read_bytes()).hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive", type=Path)
    args = parser.parse_args()
    print(f"{bundle(args.archive)}  {args.archive}")


if __name__ == "__main__":
    main()
