"""Read the Phase 4 BlueZ and private PipeWire state without changing either."""

import json
import os
from pathlib import Path
import re
import subprocess

import pi_ctl
from route import alsa_index, find_route, normalized, properties

BLUEZ = "org.bluez."
PROFILE_UUIDS = {
    "0000110b-0000-1000-8000-00805f9b34fb": "a2dp-sink",
    "0000110a-0000-1000-8000-00805f9b34fb": "a2dp-source",
    "0000110d-0000-1000-8000-00805f9b34fb": "a2dp-distribution",
    "00001108-0000-1000-8000-00805f9b34fb": "hsp-headset",
    "00001112-0000-1000-8000-00805f9b34fb": "hsp-gateway",
    "0000111e-0000-1000-8000-00805f9b34fb": "hfp-handsfree",
    "0000111f-0000-1000-8000-00805f9b34fb": "hfp-gateway",
}
CODECS = {0: "sbc", 1: "mpeg12", 2: "aac", 4: "atrac", 255: "vendor"}
PACKAGES = ("bluez", "pipewire", "wireplumber", "libspa-0.2-bluetooth")
CARD_NAMES = {"alsa.card_name", "api.alsa.card.name", "alsa.card_id", "api.alsa.card.id"}
CARD_NUMBERS = {"alsa.card", "api.alsa.card", "api.alsa.pcm.card"}


def safe_number(value):
    return int(value) if re.fullmatch(r"[0-9]{1,10}", str(value)) else None


def enum(value, allowed):
    return value if value in allowed else "other" if value is not None else None


def variant(values, key, default=None):
    field = values.get(key, {})
    return field.get("data", default) if isinstance(field, dict) else field


def uuid_role(uuid):
    return PROFILE_UUIDS.get(str(uuid).lower(), "other")


def bluez_report(reply, peer_path):
    data = reply["data"]
    managed = data[0] if isinstance(data, list) else data
    adapters, transports, endpoints = [], [], []
    peer = managed.get(peer_path, {}).get(BLUEZ + "Device1")
    for index, (path, interfaces) in enumerate(sorted(managed.items())):
        if BLUEZ + "Adapter1" in interfaces:
            values = interfaces[BLUEZ + "Adapter1"]
            adapters.append({"adapter": path.rsplit("/", 1)[-1] if pi_ctl.ADAPTER_RE.fullmatch(path) else "other",
                             "powered": variant(values, "Powered"),
                             "audio_roles": sorted({uuid_role(uuid) for uuid in variant(values, "UUIDs", [])})})
        if BLUEZ + "MediaEndpoint1" in interfaces:
            values = interfaces[BLUEZ + "MediaEndpoint1"]
            endpoints.append({"id": index, "role": uuid_role(variant(values, "UUID")),
                              "codec_id": safe_number(variant(values, "Codec")),
                              "under_enrolled_peer": bool(peer_path and path.startswith(peer_path + "/"))})
        if BLUEZ + "MediaTransport1" in interfaces:
            values = interfaces[BLUEZ + "MediaTransport1"]
            device = variant(values, "Device")
            codec = safe_number(variant(values, "Codec"))
            transports.append({
                "id": index,
                "enrolled_peer": bool(peer_path and (device == peer_path or
                                      (device is None and path.startswith(peer_path + "/")))),
                "state": enum(variant(values, "State"), ("idle", "pending", "broadcasting", "active")),
                "role": uuid_role(variant(values, "UUID")), "codec_id": codec,
                "codec": CODECS.get(codec), "delay_100us": safe_number(variant(values, "Delay")),
                "volume": safe_number(variant(values, "Volume")),
            })
    enrollment = {"registered": peer_path is not None, "present": peer is not None}
    if peer is not None:
        enrollment.update({key.lower(): variant(peer, key) for key in ("Paired", "Connected", "ServicesResolved")})
        enrollment["audio_roles"] = sorted({uuid_role(uuid) for uuid in variant(peer, "UUIDs", [])})
        address = variant(peer, "Address")
        enrollment["identity_matches_registration"] = (normalized(address) == normalized(peer_path.rsplit("/dev_", 1)[1])
                                                        if address else None)
    return {"adapters": adapters, "enrolled_android": enrollment, "transports": transports,
            "endpoints_visible_in_bluez": endpoints}


def graph_kind(props):
    name = props.get("node.name") or props.get("device.name") or ""
    for prefix in ("bluez_input", "bluez_output", "bluez_card", "alsa_input", "alsa_output", "alsa_card"):
        if name.startswith(prefix + "."):
            return prefix
    if name.startswith(("capture.pw-loopback", "playback.pw-loopback")):
        return "pw-loopback"
    return "other"


def profile_name(value):
    if isinstance(value, str) and re.fullmatch(
            r"(?:off|pro-audio|a2dp-(?:source|sink)(?:-(?:sbc(?:_xq)?|aac))?|"
            r"headset-(?:head-unit|audio-gateway)|(?:output|input):[a-z-]+(?:\+(?:input|output):[a-z-]+)?)", value):
        return value
    return "other" if value else None


def profiles(info, key):
    records = info.get("params", {}).get(key, []) or []
    return [{"index": safe_number(item.get("index")), "name": profile_name(item.get("name")),
             "available": enum(item.get("available"), ("yes", "no", "unknown"))} for item in records]


def routes(info, key):
    records = info.get("params", {}).get(key, []) or []
    return [{"index": safe_number(item.get("index")), "device": safe_number(item.get("device")),
             "direction": enum(item.get("direction"), ("Input", "Output", "input", "output")),
             "available": enum(item.get("available"), ("yes", "no", "unknown")),
             "mute": item.get("props", {}).get("mute")} for item in records]


def device_identity(props, parent, peer, card_number):
    addresses = [record["api.bluez5.address"] for record in (props, parent) if record.get("api.bluez5.address")]
    name = props.get("node.name") or props.get("device.name") or ""
    names = (name, parent.get("device.name", ""))
    if not addresses:
        addresses = [token for name in names for token in name.split(".")[1:]
                     if re.fullmatch(r"[0-9a-fA-F]{12}|(?:[0-9a-fA-F]{2}[:_-]){5}[0-9a-fA-F]{2}", token)]
    card_ids = {str(record.get(key)) for record in (props, parent) for key in CARD_NAMES}
    card_numbers = {safe_number(record.get(key)) for record in (props, parent) for key in CARD_NUMBERS}
    card_numbers.discard(None)
    return {"enrolled_peer": bool(peer and {normalized(value) for value in addresses} == {peer}),
            "headphones": pi_ctl.OUTPUT in card_ids or safe_number(card_number) in card_numbers,
            "alsa_card_numbers": sorted(card_numbers)}


def graph_report(objects, peer, card_number):
    result = {"devices": [], "nodes": [], "ports": [], "links": []}
    props_by_id = {obj.get("id"): properties(obj) for obj in objects}
    for obj in objects:
        info = obj.get("info", {})
        props = properties(obj)
        kind = obj.get("type", "").rsplit(":", 1)[-1]
        row = {"id": safe_number(obj.get("id"))}
        if kind in ("Device", "Node"):
            device_id = safe_number(props.get("device.id"))
            row.update(device_identity(props, props_by_id.get(device_id, {}), peer, card_number))
            row.update(kind=graph_kind(props), device_id=device_id,
                       api=enum(props.get("device.api"), ("alsa", "bluez5")),
                       bluetooth_profile=profile_name(props.get("api.bluez5.profile")),
                       codec=enum(props.get("api.bluez5.codec"), ("sbc", "sbc_xq", "aac", "msbc", "cvsd", "lc3")))
        if kind == "Device":
            row.update(current_profiles=profiles(info, "Profile"), offered_profiles=profiles(info, "EnumProfile"),
                       current_routes=routes(info, "Route"), offered_routes=routes(info, "EnumRoute"))
            result["devices"].append(row)
        elif kind == "Node":
            row.update(media_class=enum(props.get("media.class"), (
                "Audio/Source", "Audio/Source/Internal", "Audio/Sink", "Audio/Sink/Internal",
                "Stream/Output/Audio", "Stream/Input/Audio", "Video/Source",
            )), factory=enum(props.get("factory.name"), (
                "api.bluez5.a2dp.source", "api.bluez5.a2dp.sink", "api.bluez5.media.source",
                "api.bluez5.sco.source", "api.bluez5.sco.sink", "api.alsa.pcm.sink", "api.alsa.pcm.source", "support.node.driver",
            )), state=enum(info.get("state"), ("error", "creating", "suspended", "idle", "running")),
                inputs=safe_number(info.get("n-input-ports")), outputs=safe_number(info.get("n-output-ports")))
            result["nodes"].append(row)
        elif kind == "Port":
            row.update(node_id=safe_number(props.get("node.id")),
                       direction=enum(info.get("direction"), ("input", "output")),
                       channel=enum(props.get("audio.channel"), ("FL", "FR", "MONO", "FC", "LFE", "RL", "RR", "SL", "SR")))
            result["ports"].append(row)
        elif kind == "Link":
            row.update({key.replace("-", "_"): safe_number(info.get(key)) for key in (
                "input-node-id", "output-node-id", "input-port-id", "output-port-id")})
            row["state"] = enum(info.get("state"), ("error", "unlinked", "init", "negotiating", "allocating", "paused", "active"))
            result["links"].append(row)
    route = find_route(objects, peer, pi_ctl.OUTPUT, card_number) if peer else None
    result["routing"] = {"alsa_headphones_card": safe_number(card_number), "route_match": route is not None,
                         "matched_codec": route[2] if route else None,
                         "enrolled_a2dp_stream_nodes": [row["id"] for row in result["nodes"]
                             if row["enrolled_peer"] and (row["bluetooth_profile"] == "a2dp-source"
                                                        or row["factory"] == "api.bluez5.a2dp.source")
                             and row["media_class"] == "Stream/Output/Audio"],
                         "enrolled_a2dp_input_nodes": [row["id"] for row in result["nodes"]
                             if row["enrolled_peer"] and (row["bluetooth_profile"] == "a2dp-source"
                                                        or row["factory"] == "api.bluez5.a2dp.source")
                             and row["media_class"] == "Audio/Source"],
                         "headphones_sink_nodes": [row["id"] for row in result["nodes"]
                             if row["headphones"] and row["media_class"] == "Audio/Sink"]}
    return result


def run(args, **kwargs):
    return subprocess.run(args, capture_output=True, text=True, timeout=6, **kwargs)


def capture_json(args, **kwargs):
    result = run(args, **kwargs)
    if result.returncode:
        raise RuntimeError(f"command exit status {result.returncode}")
    return json.loads(result.stdout)


def enrolled_path():
    try:
        path = json.loads(pi_ctl.PROFILE.read_text(encoding="utf-8")).get("device", "")
    except (OSError, ValueError):
        return None
    return path if isinstance(path, str) and pi_ctl.PEER_RE.fullmatch(path) else None


def service_report():
    props = run(["systemctl", "--user", "show", pi_ctl.MEDIA_UNIT, "-p", "ActiveState", "-p", "MainPID", "-p", "ControlGroup"])
    values = dict(line.split("=", 1) for line in props.stdout.splitlines() if "=" in line)
    cgroup = values.get("ControlGroup", "")
    processes = {}
    for name in ("pipewire", "wireplumber", "pulseaudio", "bluealsa"):
        proc = run(["pgrep", "-x", name])
        counts = {"media_unit": 0, "other_unit": 0, "unknown": 0}
        for line in proc.stdout.splitlines():
            pid = safe_number(line)
            if pid is None:
                continue
            try:
                groups = (Path("/proc") / str(pid) / "cgroup").read_text().splitlines()
            except OSError:
                counts["unknown"] += 1
            else:
                paths = [group.rsplit(":", 1)[-1] for group in groups]
                owned = cgroup and any(path == cgroup or path.startswith(cgroup + "/") for path in paths)
                counts["media_unit" if owned else "other_unit"] += 1
        processes[name] = counts
    return {"active_state": enum(values.get("ActiveState"), ("active", "inactive", "failed", "activating", "deactivating")),
            "main_pid": safe_number(values.get("MainPID")), "processes": processes}


def versions():
    proc = run(["dpkg-query", "-W", "-f=${Package}\t${Version}\n", *PACKAGES])
    result = {}
    for line in proc.stdout.splitlines():
        name, _, version = line.partition("\t")
        if name in PACKAGES and re.fullmatch(r"[0-9a-zA-Z.+:~_-]+", version):
            result[name] = version
    return result


def private_graph():
    root = Path(os.environ.get("XDG_RUNTIME_DIR") or f"/run/user/{os.getuid()}")
    sockets = [path for path in root.glob(f"{pi_ctl.PIPEWIRE_PREFIX}*/{pi_ctl.PIPEWIRE_SOCKET}") if path.is_socket()]
    if len(sockets) != 1:
        return {"private_sockets": len(sockets)}
    socket = sockets[0]
    env = dict(os.environ, PIPEWIRE_REMOTE=socket.name, PIPEWIRE_RUNTIME_DIR=str(socket.parent))
    config = socket.parent / "config" / "wireplumber" / "wireplumber.conf.d" / "99-overtooth.conf"
    settings = config.read_text(encoding="utf-8") if config.is_file() else ""
    codecs = re.search(r"bluez5\.codecs\s*=\s*\[([^\]]*)\]", settings)
    return {"private_sockets": 1,
            "bluez_seat_monitor_disabled": "monitor.bluez.seat-monitoring = disabled" in settings,
            "sink_only": "bluez5.roles = [ a2dp_sink ]" in settings,
            "headset_autoswitch_disabled": "bluetooth.autoswitch-to-headset-profile = false" in settings,
            "explicit_a2dp_input_role": 'bluez5.media-source-role = "input"' in settings,
            "configured_codecs": re.findall(r"\b(?:sbc|aac)\b", codecs[1]) if codecs else [],
            "objects": capture_json(["pw-dump"], env=env)}


def main():
    path = enrolled_path()
    peer = normalized(path.rsplit("/", 1)[-1][4:]) if path else None
    card = alsa_index(pi_ctl.OUTPUT)
    snapshot = {"alsa_headphones_card": safe_number(card)}
    for key, section in (("packages", versions), ("services", service_report)):
        try:
            snapshot[key] = section()
        except (OSError, subprocess.SubprocessError) as error:
            snapshot[key] = {"unavailable": type(error).__name__}
    try:
        bluez = capture_json(pi_ctl.bluez("--json=short", "call", "org.bluez", "/",
                                         "org.freedesktop.DBus.ObjectManager", "GetManagedObjects"))
        snapshot["bluez"] = bluez_report(bluez, path)
    except (OSError, RuntimeError, ValueError, KeyError, subprocess.SubprocessError) as error:
        snapshot["bluez"] = {"unavailable": type(error).__name__}
    try:
        graph = private_graph()
        if "objects" in graph:
            graph.update(graph_report(graph.pop("objects"), peer, card))
        snapshot["pipewire"] = graph
    except (OSError, RuntimeError, ValueError, KeyError, subprocess.SubprocessError) as error:
        snapshot["pipewire"] = {"unavailable": type(error).__name__}
    print(json.dumps(snapshot, indent=2))


if __name__ == "__main__":
    main()
