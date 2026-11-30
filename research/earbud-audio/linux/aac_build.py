"""Build a private AAC plugin for the Debian 13 arm64 PipeWire 1.4.2 baseline."""

import hashlib
import os
from pathlib import Path
import platform
import shutil
import subprocess
import sys
import tarfile
import tempfile
import urllib.request

DEBIAN = "https://deb.debian.org/debian/"
ARTIFACTS = {
    "pool/main/p/pipewire/pipewire_1.4.2.orig.tar.bz2":
        "aa9098001e1bc2f7742140727e19bcd57812b686840923afda2be6c227b88bf0",
    "pool/non-free/f/fdk-aac/libfdk-aac-dev_2.0.3-1_arm64.deb":
        "aa3811523b85f3862f58119e0cc424b3a548d75bbe55b5957c23c88d7162cf5d",
    "pool/non-free/f/fdk-aac/libfdk-aac2t64_2.0.3-1_arm64.deb":
        "00c5e5fbc209a7e859765ae0751117c01ace9b809e1bd559cfcbd3d31373d3e5",
}


def checked_archive(directory, route, digest):
    filename = directory / Path(route).name
    with urllib.request.urlopen(DEBIAN + route, timeout=45) as source:
        content = source.read()
    if hashlib.sha256(content).hexdigest() != digest:
        raise RuntimeError(f"Downloaded {filename.name} failed the pinned SHA-256 check.")
    filename.write_bytes(content)
    return filename


def main():
    target = Path(sys.argv[1]).resolve()
    version = subprocess.check_output(
        ["dpkg-query", "-W", "-f=${source:Version}", "libspa-0.2-bluetooth"], text=True,
    ).strip()
    if platform.machine() != "aarch64" or version != "1.4.2-1":
        raise SystemExit("This pinned AAC build needs Debian arm64 with PipeWire source version 1.4.2-1.")
    subprocess.run(["sudo", "apt-get", "install", "--no-install-recommends", "meson", "ninja-build",
                    "libsbc-dev", "libdbus-1-dev"], check=True)
    target.mkdir(parents=True, exist_ok=True, mode=0o700)
    (target / "ready").unlink(missing_ok=True)
    fdk = target / "fdk"
    with tempfile.TemporaryDirectory(dir=target) as unnamed:
        workspace = Path(unnamed)
        for url, digest in ARTIFACTS.items():
            artifact = checked_archive(workspace, url, digest)
            if artifact.suffix == ".deb":
                subprocess.run(["dpkg-deb", "-x", str(artifact), str(fdk)], check=True)
            else:
                with tarfile.open(artifact) as packed:
                    packed.extractall(workspace, filter="data")
        pc = fdk / "usr/lib/aarch64-linux-gnu/pkgconfig/fdk-aac.pc"
        updated = pc.read_text().replace("prefix=/usr", f"prefix={fdk}/usr")
        pc.write_text(updated)
        stage = workspace / "build"
        source, = workspace.glob("pipewire-1.4.2")
        env = os.environ.copy()
        env["PKG_CONFIG_PATH"] = str(pc.parent)
        subprocess.run(["meson", "setup", str(stage), str(source), "--buildtype=release",
                        "-Dauto_features=disabled", "-Dbluez5=enabled", "-Dbluez5-codec-aac=enabled"],
                       env=env, check=True)
        subprocess.run(["meson", "compile", "-C", str(stage), "spa-codec-bluez5-aac"], env=env, check=True)
        library = "libspa-codec-bluez5-aac.so"
        plugin_path = target / "spa" / "bluez5"
        plugin_path.mkdir(parents=True, exist_ok=True)
        shutil.copy2(stage / "spa/plugins/bluez5" / library, plugin_path / library)
    (target / "ready").write_text(version + "\n", encoding="ascii")
    print("Installed the private AAC plugin for the Phase 4 media service.")
    print("Debian system audio files and source lists were left in place.")


if __name__ == "__main__":
    main()
