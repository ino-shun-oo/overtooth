"""Operate the Phase 4 prototype from the Raspberry Pi account."""

import argparse
import datetime
import json
import os
from pathlib import Path
import re
import shutil
import signal
import subprocess
import sys
import tempfile
import time

from aac_build import FDK_LIBDIR, LIBRARY as AAC_LIBRARY, VERSIONS as AAC_VERSIONS, installed_pipewire_version
from route import alsa_index, find_route, normalized, properties, stop

HERE = Path(__file__).resolve().parent
STATE = Path.home() / ".local" / "state" / "overtooth-p4"
PROFILE = STATE / "peer.local.json"
ADAPTER_SNAPSHOT = STATE / "adapter.local.json"
SUSPENDED = STATE / "wireplumber.local.json"
BINARY = STATE / "bin" / "otd-pi-rfcomm"
MICROPHONE = "plughw:CARD=WEBCAM,DEV=0"
OUTPUT = "Headphones"
MEDIA_UNIT = "overtooth-p4-media.service"
MIC_UNIT = "overtooth-p4-uplink.service"
UNITS = (MEDIA_UNIT, MIC_UNIT)
PIPEWIRE_PREFIX = "otd-p4-"
PIPEWIRE_SOCKET = "pipewire-0"
PACKAGES = (
    "build-essential", "pkg-config", "libglib2.0-dev", "libbluetooth-dev",
    "libasound2-dev", "libopus-dev", "bluez", "alsa-utils", "pipewire",
    "pipewire-bin", "wireplumber", "libspa-0.2-bluetooth",
)
ADAPTER_RE = re.compile(r"/org/bluez/hci\d+")
PEER_RE = re.compile(r"/org/bluez/hci\d+/dev_(?:[0-9A-F]{2}_){5}[0-9A-F]{2}")
ADDRESS_RE = re.compile(r"(?i)(?:[0-9a-f]{2}[:_-]){5}[0-9a-f]{2}")


def command(args, **kwargs):
    return subprocess.run(args, check=True, **kwargs)


def output(args):
    return command(args, text=True, capture_output=True, timeout=8).stdout.strip()


def systemctl(*args, check=True):
    return subprocess.run(["systemctl", "--user", *args], check=check, capture_output=True, text=True)


def unit_active(unit):
    return systemctl("is-active", unit, check=False).returncode == 0


def bluez(*args):
    return ["busctl", "--system", *args]


def get_property(path, interface, name):
    reply = output(bluez("--json=short", "get-property", "org.bluez", path, interface, name))
    return json.loads(reply)["data"]


def adapter_set(path, name, kind, value):
    command(bluez("set-property", "org.bluez", path, "org.bluez.Adapter1", name, kind, str(value)))


def bluez_paths():
    return output(bluez("--list", "tree", "org.bluez")).splitlines()


def save_local(path, content):
    path.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", dir=path.parent, delete=False) as temp:
        json.dump(content, temp)
        name = temp.name
    os.replace(name, path)


def enrolled():
    if not PROFILE.is_file():
        raise RuntimeError("Enroll the Android host with the pair command first.")
    peer = json.loads(PROFILE.read_text(encoding="utf-8"))["device"]
    if not PEER_RE.fullmatch(peer) or not get_property(peer, "org.bluez.Device1", "Paired"):
        raise RuntimeError("The enrolled host is no longer paired. Run the pair command.")
    return peer


def choose_peer(adapter):
    choices = []
    for path in bluez_paths():
        if PEER_RE.fullmatch(path) and path.startswith(adapter + "/"):
            if get_property(path, "org.bluez.Device1", "Paired"):
                label = get_property(path, "org.bluez.Device1", "Alias")
                choices.append((path, label))
    if not choices:
        raise RuntimeError("No paired hosts are present on this adapter.")
    for index, (_, alias) in enumerate(choices, start=1):
        print(f"  {index}. {alias}")
    index = int(input("Select the Android test host number (0 cancels): "))
    if index < 1 or index > len(choices):
        raise RuntimeError("No host selected.")
    save_local(PROFILE, {"device": choices[index - 1][0]})
    print("Saved the allowed paired host locally.")


def pair(isolate):
    adapters = [path for path in bluez_paths() if ADAPTER_RE.fullmatch(path)]
    if len(adapters) != 1:
        raise RuntimeError("The setup expects one Bluetooth controller.")
    adapter = adapters[0]
    before = {
        key: get_property(adapter, "org.bluez.Adapter1", key) for key in ("Alias", "Discoverable", "Pairable")
    }
    if not ADAPTER_SNAPSHOT.exists():
        save_local(ADAPTER_SNAPSHOT, {"adapter": adapter, "alias": before["Alias"]})
    start_media("sbc", isolate)
    adapter_set(adapter, "Alias", "s", "Overtooth Pi 4")
    try:
        adapter_set(adapter, "Pairable", "b", "true")
        adapter_set(adapter, "Discoverable", "b", "true")
        print("On Android, choose Overtooth Pi 4. In bluetoothctl enter default-agent if needed.")
        print("Approve the host's pairing request. Enter quit once paired.")
        command(["bluetoothctl", "--agent", "DisplayYesNo"])
    finally:
        for item in ("Discoverable", "Pairable"):
            adapter_set(adapter, item, "b", str(before[item]).lower())
    choose_peer(adapter)


def restore():
    stop_units()
    if ADAPTER_SNAPSHOT.exists():
        props = json.loads(ADAPTER_SNAPSHOT.read_text(encoding="utf-8"))
        if not ADAPTER_RE.fullmatch(props["adapter"]):
            raise RuntimeError("Invalid saved adapter path.")
        # Preserve a subsequent alias change made outside the trial.
        current = get_property(props["adapter"], "org.bluez.Adapter1", "Alias")
        if current == "Overtooth Pi 4":
            adapter_set(props["adapter"], "Alias", "s", props["alias"])
        ADAPTER_SNAPSHOT.unlink()
    print("Overtooth units stopped and the trial alias restored when owned by this setup.")


def diagnose():
    print("== Phase 4 preflight ==")
    print(f"architecture={os.uname().machine} kernel={os.uname().release}")
    try:
        os_info = dict(line.split("=", 1) for line in Path("/etc/os-release").read_text().splitlines() if "=" in line)
        print("os=" + os_info.get("PRETTY_NAME", "unknown").strip('"'))
    except OSError:
        pass
    for package in PACKAGES:
        proc = subprocess.run(["dpkg-query", "-W", "-f=${db:Status-Abbrev} ${Version}", package],
                              capture_output=True, text=True)
        value = proc.stdout.strip()
        print(f"package {package} {value if value.startswith('ii') else 'missing'}")
    print(f"systemd_user={'available' if systemctl('show-environment', check=False).returncode == 0 else 'unavailable'}")
    print(f"bluetooth={'active' if subprocess.run(['systemctl', 'is-active', '--quiet', 'bluetooth.service']).returncode == 0 else 'inactive'}")
    for key in ("Headphones", "WEBCAM"):
        print(f"alsa_{key}={'present' if (Path('/proc/asound') / key).exists() else 'missing'}")
    for name in ("wireplumber", "pulseaudio", "bluealsa"):
        result = subprocess.run(["pgrep", "-x", name], capture_output=True)
        print(f"running_{name}={'yes' if result.returncode == 0 else 'no'}")
    codec = next(Path("/usr/lib").glob("*/spa-0.2/bluez5/libspa-codec-bluez5-aac.so"), None)
    print(f"stock_aac_plugin={'present' if codec else 'absent'}")
    print("uplink_binary=" + ("ready" if BINARY.is_file() else "missing"))


def install():
    command(["sudo", "apt-get", "update"])
    command(["sudo", "apt-get", "install", "--no-install-recommends", *PACKAGES])


def build():
    command(["make", "-C", str(HERE)])


def deploy():
    build()
    BINARY.parent.mkdir(parents=True, mode=0o700, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=BINARY.parent, delete=False) as temp:
        temp_name = Path(temp.name)
    shutil.copyfile(HERE / "build" / BINARY.name, temp_name)
    temp_name.chmod(0o700)
    temp_name.replace(BINARY)
    command([str(BINARY), "--help"], stdout=subprocess.DEVNULL)
    print("Installed the user-local uplink binary.")


def start_unit(unit, *args):
    if unit_active(unit):
        print(f"{unit} already active")
        return None
    path = unit_log(unit)
    path.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    os.close(os.open(path, os.O_WRONLY | os.O_CREAT | os.O_APPEND, 0o600))
    offset = log_offset(unit)
    command(["systemd-run", "--user", f"--unit={unit}", "--collect", "--property=Type=exec",
             "--property=CPUAccounting=yes", "--property=MemoryAccounting=yes",
             f"--property=StandardOutput=append:{path}", "--property=StandardError=inherit",
             f"--working-directory={HERE}", sys.executable, str(Path(__file__).resolve()), *args])
    return offset


def wait_mic_ready(offset):
    deadline = time.monotonic() + 12
    while True:
        records = read_unit_log(MIC_UNIT, offset).splitlines()
        marker = next((line for line in reversed(records)
                       if line.startswith(("OTD_READY ", "OTD_REGISTER_FAILED "))), "")
        if marker.startswith("OTD_REGISTER_FAILED "):
            raise RuntimeError(marker)
        if not unit_active(MIC_UNIT):
            raise RuntimeError("The mic service exited before it was ready. Run pi_ctl.py logs mic.")
        if marker:
            print(marker)
            return
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            raise RuntimeError("The mic service is active, but BlueZ profile readiness is pending. Run pi_ctl.py logs mic.")
        time.sleep(min(0.25, remaining))


def stop_units(resume_existing=True):
    for unit in reversed(UNITS):
        if unit_active(unit):
            systemctl("stop", unit)
    if resume_existing and SUSPENDED.exists():
        systemctl("start", "wireplumber.service")
        SUSPENDED.unlink()


def start_media(codec, isolate):
    if unit_active(MEDIA_UNIT):
        return
    paused = False
    try:
        if isolate and unit_active("wireplumber.service"):
            save_local(SUSPENDED, {"paused": True})
            paused = True
            systemctl("stop", "wireplumber.service")
        for program in ("wireplumber", "pulseaudio", "bluealsa"):
            check = subprocess.run(["pgrep", "-x", program], capture_output=True)
            if check.returncode == 0:
                raise RuntimeError(f"Existing {program} is active. Share the preflight report.")
        start_unit(MEDIA_UNIT, "_media", "--codec", codec)
    except (OSError, RuntimeError, subprocess.SubprocessError):
        if paused:
            systemctl("start", "wireplumber.service")
            SUSPENDED.unlink()
        raise


def start(mode, codec, trace, isolate):
    enrolled()
    if mode in ("mic", "duplex") and not BINARY.is_file():
        raise RuntimeError("Run deploy before starting the mic service.")
    if mode in ("a2dp", "duplex"):
        start_media(codec, isolate)
    if mode in ("mic", "duplex"):
        offset = start_unit(MIC_UNIT, "_uplink", *(("--trace",) if trace else ()))
        if offset is not None:
            wait_mic_ready(offset)


def stock_aac():
    return next(Path("/usr/lib").glob(f"*/spa-0.2/bluez5/{AAC_LIBRARY}"), None)


def require_aac(local):
    ready = local / "ready"
    if ready.is_file() and (local / "spa" / "bluez5" / AAC_LIBRARY).is_file():
        version = installed_pipewire_version()
        if version in AAC_VERSIONS and ready.read_text(encoding="ascii").strip() == version:
            return
    raise RuntimeError("AAC plugin missing or built for a different PipeWire version. Run aac-build.")


def wireplumber_config(codec):
    # The incoming A2DP factory defaults to a playback stream. pw-loopback needs a source.
    choices = "sbc aac" if codec == "aac" else "sbc"
    return (
        "wireplumber.profiles = { main = { monitor.bluez.seat-monitoring = disabled } }\n"
        f"monitor.bluez.properties = {{ bluez5.roles = [ a2dp_sink ] bluez5.codecs = [ {choices} ] }}\n"
        "wireplumber.settings = { bluetooth.autoswitch-to-headset-profile = false }\n"
        "monitor.bluez.rules = [ {\n"
        '  matches = [ { factory.name = "api.bluez5.a2dp.source" api.bluez5.profile = "a2dp-source" } ]\n'
        '  actions = { update-props = { bluez5.media-source-role = "input" node.autoconnect = false } }\n'
        "} ]\n"
    )


def media(codec):
    children = []
    active = True

    def terminate(_sig, _frame):
        nonlocal active
        active = False

    signal.signal(signal.SIGTERM, terminate)
    signal.signal(signal.SIGINT, terminate)
    with tempfile.TemporaryDirectory(prefix=PIPEWIRE_PREFIX, dir=os.environ["XDG_RUNTIME_DIR"]) as scratch:
        runtime = Path(scratch)
        config = runtime / "config"
        pieces = config / "wireplumber" / "wireplumber.conf.d"
        pieces.mkdir(parents=True)
        (pieces / "99-overtooth.conf").write_text(wireplumber_config(codec), encoding="utf-8")
        env = dict(os.environ, PIPEWIRE_RUNTIME_DIR=str(runtime), PIPEWIRE_REMOTE=PIPEWIRE_SOCKET,
                   XDG_CONFIG_HOME=str(config), XDG_STATE_HOME=str(runtime / "state"))
        if codec == "aac" and not stock_aac():
            local = STATE / "aac"
            system = next(Path("/usr/lib").glob("*/spa-0.2/bluez5/libspa-bluez5.so"))
            env["SPA_PLUGIN_DIR"] = f"{local / 'spa'}:{system.parent.parent}"
            env["LD_LIBRARY_PATH"] = str(local / "fdk" / FDK_LIBDIR)
        try:
            children.append(subprocess.Popen(["pipewire"], env=env))
            for _ in range(60):
                if (runtime / PIPEWIRE_SOCKET).exists():
                    break
                if not active or children[0].poll() is not None:
                    raise RuntimeError("PipeWire failed to start.")
                time.sleep(0.1)
            else:
                raise RuntimeError("PipeWire socket did not appear.")
            children.append(subprocess.Popen(["wireplumber"], env=env))
            route_started = False
            while active and all(child.poll() is None for child in children):
                if not route_started and PROFILE.is_file():
                    peer = enrolled().rsplit("/dev_", 1)[1].replace("_", "")
                    children.append(subprocess.Popen([sys.executable, str(HERE / "route.py"), "--peer", peer,
                                                      "--card", OUTPUT], env=env))
                    route_started = True
                time.sleep(0.25)
            if active:
                raise RuntimeError("A media process exited. Run pi_ctl.py logs a2dp.")
        finally:
            for child in reversed(children):
                stop(child)


def active_media_links(objects, peer):
    route = find_route(objects, peer, OUTPUT, alsa_index(OUTPUT))
    if route is None:
        return "unknown", 0, 0
    source, sink, codec = route
    nodes = {properties(obj).get("node.name"): obj["id"] for obj in objects
             if obj.get("type") == "PipeWire:Interface:Node"}
    links = [obj.get("info", {}) for obj in objects if obj.get("type") == "PipeWire:Interface:Link"]
    active = [link for link in links if link.get("state") == "active"]
    return (codec, sum(link.get("output-node-id") == nodes[source] for link in active),
            sum(link.get("input-node-id") == nodes[sink] for link in active))


def inspect_media():
    result = systemctl("show", MEDIA_UNIT, "-p", "ActiveState", "-p", "MainPID",
                       "-p", "StandardOutput", "-p", "StandardError", check=False)
    if result.returncode:
        raise RuntimeError("Cannot query the Overtooth media unit from this user session.")
    print(result.stdout, end="")
    if "ActiveState=active" not in result.stdout.splitlines():
        raise RuntimeError("The Overtooth media unit is not active.")
    root = Path(os.environ.get("XDG_RUNTIME_DIR") or f"/run/user/{os.getuid()}")
    sockets = [path for path in root.glob(f"{PIPEWIRE_PREFIX}*/{PIPEWIRE_SOCKET}") if path.is_socket()]
    if len(sockets) != 1:
        raise RuntimeError(f"Expected one Overtooth PipeWire socket, found {len(sockets)}.")
    socket = sockets[0]
    shell_runtime = os.environ.get("PIPEWIRE_RUNTIME_DIR") or str(root)
    shell_remote = os.environ.get("PIPEWIRE_REMOTE") or PIPEWIRE_SOCKET
    print(f"shell_targets_overtooth={'yes' if Path(shell_runtime) / shell_remote == socket else 'no'}")
    env = dict(os.environ, PIPEWIRE_RUNTIME_DIR=str(socket.parent), PIPEWIRE_REMOTE=socket.name)
    result = command(["pw-dump"], env=env, capture_output=True, text=True, timeout=5)
    peer = normalized(enrolled().rsplit("/dev_", 1)[1])
    codec, incoming, outgoing = active_media_links(json.loads(result.stdout), peer)
    print("private_graph=reachable")
    print(f"codec={codec} bt_output_links={incoming} headphones_input_links={outgoing}")


def temperature():
    reading = Path("/sys/class/thermal/thermal_zone0/temp")
    try:
        value = int(reading.read_text().strip()) / 1000
    except (OSError, ValueError):
        value = None
    try:
        throttled = output(["vcgencmd", "get_throttled"]).removeprefix("throttled=")
    except (OSError, subprocess.SubprocessError):
        throttled = None
    return value, throttled


def sample_units():
    stats = {}
    for unit in UNITS:
        proc = systemctl("show", unit, "-p", "CPUUsageNSec", "-p", "MemoryCurrent", check=False)
        values = dict(line.split("=", 1) for line in proc.stdout.splitlines() if "=" in line)
        stats[unit] = {key: int(value) for key, value in values.items() if value.isdecimal()}
    return stats


def unit_log(unit):
    return STATE / "logs" / f"{unit.removesuffix('.service')}.log"


def log_offset(unit):
    try:
        return unit_log(unit).stat().st_size
    except FileNotFoundError:
        return 0


def read_unit_log(unit, offset=None):
    try:
        with unit_log(unit).open("rb") as log:
            end = log.seek(0, os.SEEK_END)
            if offset is not None:
                log.seek(offset if offset <= end else 0)
                data = log.read(end - log.tell())
            else:
                start = max(0, end - 65536)
                log.seek(start)
                lines = log.read(end - start).splitlines(keepends=True)
                data = b"".join(lines[(1 if start else 0):][-80:])
    except FileNotFoundError:
        return ""
    return data.decode("utf-8", errors="replace")


def read_journal(unit, since):
    args = ["journalctl", "-b", "-o", "cat", "--no-pager"]
    args.extend(("--since", since) if since is not None else ("-n", "80"))
    env = dict(os.environ, LC_ALL="C")
    diagnostic = ""
    for match in (["--user", f"--user-unit={unit}"],
                  [f"_UID={os.getuid()}", f"_SYSTEMD_USER_UNIT={unit}"]):
        result = subprocess.run(args + match, env=env, capture_output=True, text=True, timeout=8)
        if result.returncode == 0 and result.stdout.strip() not in ("", "-- No entries --"):
            return result.stdout, ""
        if result.stderr.strip():
            diagnostic = result.stderr.splitlines()[0]
        elif result.returncode and not diagnostic:
            diagnostic = f"journalctl exited with status {result.returncode}"
    return "", diagnostic


def collect_logs(units, since=None, offsets=None):
    records, missing = [], []
    for unit in units:
        diagnostic = ""
        messages = read_unit_log(unit, offsets[unit] if offsets is not None else None)
        if not messages.strip():
            messages, diagnostic = read_journal(unit, since)
        if messages.strip():
            records.append(messages.rstrip("\n") + "\n")
        else:
            missing.append(f"{unit}: no readable Overtooth log entries"
                           + (f" ({diagnostic})" if diagnostic else ""))
    return ADDRESS_RE.sub("[address]", "".join(records)), [
        ADDRESS_RE.sub("[address]", message) for message in missing
    ]


def measure(seconds):
    if not any(unit_active(unit) for unit in UNITS):
        raise RuntimeError("Start a Phase 4 service before measuring.")
    log_path = STATE / "runs"
    log_path.mkdir(parents=True, mode=0o700, exist_ok=True)
    start_time = datetime.datetime.now().astimezone()
    offsets = {unit: log_offset(unit) for unit in UNITS}
    name = start_time.strftime("%Y%m%d-%H%M%S")
    telemetry = log_path / f"{name}.telemetry.jsonl"
    start_monotonic = time.monotonic()
    with telemetry.open("w", encoding="utf-8") as log:
        while True:
            elapsed = time.monotonic() - start_monotonic
            temp, throttled = temperature()
            record = {"seconds": elapsed, "temperature_c": temp, "throttled": throttled, "units": sample_units()}
            log.write(json.dumps(record) + "\n")
            log.flush()
            if elapsed >= seconds:
                break
            time.sleep(min(5, seconds - elapsed))
    journal = log_path / f"{name}.journal.log"
    records, missing = collect_logs(UNITS, start_time.strftime("%Y-%m-%d %H:%M:%S"), offsets)
    journal.write_text(records, encoding="utf-8")
    if not records.strip():
        print("\n".join(missing), file=sys.stderr)
    command([sys.executable, str(HERE / "metrics.py"), str(journal), "--telemetry", str(telemetry)])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    choices = ("diagnose", "install", "build", "deploy", "setup", "pair", "start", "stop", "restart",
               "inspect", "logs", "measure", "radio", "restore", "uninstall", "aac-build", "_media", "_uplink")
    parser.add_argument("action", choices=choices)
    parser.add_argument("mode", nargs="?", choices=("a2dp", "mic", "duplex"), default="duplex")
    parser.add_argument("--codec", choices=("sbc", "aac"), default="sbc")
    parser.add_argument("--trace", action="store_true")
    parser.add_argument("--isolate-wireplumber", action="store_true",
                        help="Temporarily pause the current account's WirePlumber while running A2DP")
    parser.add_argument("--seconds", type=int, default=60)
    args = parser.parse_args()
    if args.seconds <= 0:
        parser.error("--seconds must be positive")
    try:
        match args.action:
            case "diagnose":
                diagnose()
            case "install":
                install()
            case "build":
                build()
            case "deploy":
                deploy()
            case "setup":
                install()
                deploy()
                diagnose()
            case "pair":
                pair(args.isolate_wireplumber)
            case "start" | "restart":
                if args.mode != "mic" and args.codec == "aac" and not stock_aac():
                    require_aac(STATE / "aac")
                if args.action == "restart":
                    stop_units(resume_existing=False)
                start(args.mode, args.codec, args.trace, args.isolate_wireplumber)
            case "stop":
                stop_units()
            case "inspect":
                inspect_media()
            case "logs":
                units = {"a2dp": (MEDIA_UNIT,), "mic": (MIC_UNIT,), "duplex": UNITS}[args.mode]
                records, missing = collect_logs(units)
                print(records, end="")
                for message in missing:
                    print(message, file=sys.stderr)
            case "measure":
                measure(args.seconds)
            case "radio":
                command([sys.executable, str(HERE / "radio.py"), str(args.seconds)])
            case "restore":
                restore()
            case "uninstall":
                restore()
                PROFILE.unlink(missing_ok=True)
                BINARY.unlink(missing_ok=True)
                (STATE / "aac" / "ready").unlink(missing_ok=True)
                print("Removed the local executable and enrollment. The source, reports and shared packages are retained.")
            case "aac-build":
                command([sys.executable, str(HERE / "aac_build.py"), str(STATE / "aac")])
            case "_media":
                media(args.codec)
            case "_uplink":
                peer = enrolled()
                extra = ["--trace"] if args.trace else []
                os.execv(BINARY, [str(BINARY), "--peer", peer, "--mic", MICROPHONE, *extra])
    except (OSError, RuntimeError, ValueError, subprocess.SubprocessError) as error:
        # Do not print subprocess arguments because an error can include a device address.
        if isinstance(error, subprocess.CalledProcessError):
            print(f"Command failed with status {error.returncode}. See its output or the local journal.", file=sys.stderr)
        else:
            print(ADDRESS_RE.sub("[address]", str(error)), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
