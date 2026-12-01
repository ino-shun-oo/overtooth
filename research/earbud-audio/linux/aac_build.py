"""Build a private AAC plugin for the supported arm64 PipeWire packages."""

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
RASPBERRY_PI = "https://archive.raspberrypi.com/debian/"
PIPEWIRE_POOL = "pool/main/p/pipewire/"
ORIG = "pipewire_1.4.2.orig.tar.bz2"
ORIG_SHA256 = "aa9098001e1bc2f7742140727e19bcd57812b686840923afda2be6c227b88bf0"
RPI_VERSION = "1.4.2-1+rpt5"
VERSIONS = ("1.4.2-1", RPI_VERSION)
LIBRARY = "libspa-codec-bluez5-aac.so"
FDK_LIBDIR = Path("usr/lib/aarch64-linux-gnu")
FDK_ARTIFACTS = {
    "pool/non-free/f/fdk-aac/libfdk-aac-dev_2.0.3-1_arm64.deb":
        "aa3811523b85f3862f58119e0cc424b3a548d75bbe55b5957c23c88d7162cf5d",
    "pool/non-free/f/fdk-aac/libfdk-aac2t64_2.0.3-1_arm64.deb":
        "00c5e5fbc209a7e859765ae0751117c01ace9b809e1bd559cfcbd3d31373d3e5",
}


def checked_archive(directory, route, digest, base=DEBIAN):
    filename = directory / Path(route).name
    with urllib.request.urlopen(base + route, timeout=45) as source:
        content = source.read()
    if hashlib.sha256(content).hexdigest() != digest:
        raise RuntimeError(f"Downloaded {filename.name} failed the pinned SHA-256 check.")
    filename.write_bytes(content)
    return filename


def installed_pipewire_version():
    return subprocess.check_output(
        ["dpkg-query", "-W", "-f=${source:Version}", "libspa-0.2-bluetooth"], text=True,
    ).strip()


def unpack_pipewire(workspace, version):
    source = workspace / "pipewire-1.4.2"
    if version == RPI_VERSION:
        checked_archive(workspace, PIPEWIRE_POOL + ORIG, ORIG_SHA256, RASPBERRY_PI)
        dsc = checked_archive(workspace, PIPEWIRE_POOL + f"pipewire_{RPI_VERSION}.dsc",
                              "616a108f0031d7d1506f37fe21cd2cde791b29717ec6f36078ec1dbd78087a42",
                              RASPBERRY_PI)
        checked_archive(workspace, PIPEWIRE_POOL + f"pipewire_{RPI_VERSION}.debian.tar.xz",
                        "30ae62885750f99ce095128ec39ef290d1e39517bca56524f5bdac43c17ac0e7",
                        RASPBERRY_PI)
        subprocess.run(["dpkg-source", "-x", str(dsc), str(source)], check=True)
    else:
        artifact = checked_archive(workspace, PIPEWIRE_POOL + ORIG, ORIG_SHA256)
        with tarfile.open(artifact) as packed:
            packed.extractall(workspace, filter="data")
    return source


def main():
    target = Path(sys.argv[1]).resolve()
    version = installed_pipewire_version()
    if platform.machine() != "aarch64" or version not in VERSIONS:
        raise SystemExit(f"This AAC build needs arm64 and PipeWire source version {' or '.join(VERSIONS)}.")
    subprocess.run(["sudo", "apt-get", "install", "--no-install-recommends", "meson", "ninja-build",
                    "libsbc-dev", "libdbus-1-dev"], check=True)
    target.mkdir(parents=True, exist_ok=True, mode=0o700)
    (target / "ready").unlink(missing_ok=True)
    fdk = target / "fdk"
    with tempfile.TemporaryDirectory(dir=target) as unnamed:
        workspace = Path(unnamed)
        source = unpack_pipewire(workspace, version)
        for url, digest in FDK_ARTIFACTS.items():
            artifact = checked_archive(workspace, url, digest)
            subprocess.run(["dpkg-deb", "-x", str(artifact), str(fdk)], check=True)
        pc = fdk / FDK_LIBDIR / "pkgconfig" / "fdk-aac.pc"
        updated = pc.read_text().replace("prefix=/usr", f"prefix={fdk}/usr")
        pc.write_text(updated)
        stage = workspace / "build"
        env = os.environ.copy()
        env["PKG_CONFIG_PATH"] = str(pc.parent)
        subprocess.run(["meson", "setup", str(stage), str(source), "--buildtype=release",
                        "--wrap-mode=nodownload", "-Dsession-managers=[]",
                        "-Dauto_features=disabled", "-Dbluez5=enabled", "-Dbluez5-codec-aac=enabled"],
                       env=env, check=True)
        subprocess.run(["meson", "compile", "-C", str(stage), "spa-codec-bluez5-aac"], env=env, check=True)
        library = stage / "spa/plugins/bluez5" / LIBRARY
        env["LD_LIBRARY_PATH"] = str(fdk / FDK_LIBDIR)
        subprocess.run([sys.executable, "-c",
                        "import ctypes, sys; ctypes.CDLL(sys.argv[1]).spa_handle_factory_enum",
                        str(library)], env=env, check=True)
        plugin_path = target / "spa" / "bluez5"
        plugin_path.mkdir(parents=True, exist_ok=True)
        shutil.copy2(library, plugin_path / LIBRARY)
    (target / "ready").write_text(version + "\n", encoding="ascii")
    print("Installed the private AAC plugin for the Phase 4 media service.")
    print("Debian system audio files and source lists were left in place.")


if __name__ == "__main__":
    main()
