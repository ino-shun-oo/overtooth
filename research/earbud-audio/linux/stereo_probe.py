"""Generate channel-isolated WAV audio and compare two taps on the Pi's A2DP route."""

import argparse
from array import array
from collections import Counter
import json
import math
import os
from pathlib import Path
from statistics import median
import subprocess
import sys
import tempfile
import time
import wave

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
from trial_audio import basis, level, wav_samples

RATE = 48000
TONES = (660, 990)
CHANNELS = ("FL", "FR")
SBC_MODE = {8: "mono", 4: "dual-channel", 2: "stereo", 1: "joint-stereo"}
AAC_OBJECT_TYPE = {0x80: "MPEG-2 AAC-LC", 0x40: "MPEG-4 AAC-LC", 0x20: "MPEG-4 AAC-LTP",
                   0x10: "MPEG-4 AAC-SCA", 0x02: "MPEG-4 AAC-ELD"}
AAC_CHANNEL_COUNT = {0x04: 2, 0x08: 1}


def stimulus(path):
    sequence = []
    for channel, frequency in enumerate(TONES):
        frames = array("h")
        for sample in range(RATE * 4):
            envelope = min(1.0, sample / 480, (RATE * 4 - 1 - sample) / 480)
            tone = round(8192 * envelope * math.sin(math.tau * frequency * sample / RATE))
            frames.extend((tone, 0) if channel == 0 else (0, tone))
        if sys.byteorder != "little":
            frames.byteswap()
        sequence.append(frames.tobytes())
    silence = bytes(RATE * 4)
    with path.open("xb") as file, wave.open(file, "wb") as wav:
        wav.setparams((2, 2, RATE, 0, "NONE", "not compressed"))
        wav.writeframesraw(silence)
        for _ in range(3):
            for tone in sequence:
                wav.writeframesraw(tone)
                wav.writeframesraw(silence)


def channel_measurements(data, rate=RATE):
    ref = [basis(rate, freq) for freq in TONES]
    size = rate // 10
    per_tone = [[], []]
    for start in range(0, len(data) - size * 4 + 1, size * 4):
        samples = wav_samples(data[start:start + size * 4])
        left, right = samples[::2], samples[1::2]
        scores = [(level(left, r), level(right, r)) for r in ref]
        for idx, pair in enumerate(scores):
            if max(pair) >= -65 and max(pair) >= max(scores[1 - idx]) + 12:
                per_tone[idx].append((pair[idx], pair[1 - idx]))
    result = {}
    for name, windows in zip(CHANNELS, per_tone):
        row = {"windows": len(windows)}
        if len(windows) >= 6:
            intended, other = zip(*windows)
            separation = sorted(a - b for a, b in windows)
            row.update(intended_dbfs=round(median(intended), 1), opposite_dbfs=round(median(other), 1),
                       separation_db_p10=round(separation[(len(separation) - 1) // 10], 1),
                       separation_db_median=round(median(separation), 1))
        result[name] = row
    return result


def transport_modes(reply, peer):
    from media_diag import variant

    objects = reply["data"]
    if isinstance(objects, list):
        objects = objects[0]
    modes = []
    for interfaces in objects.values():
        tr = interfaces.get("org.bluez.MediaTransport1", {})
        codec = variant(tr, "Codec")
        if variant(tr, "Device") != peer or codec not in (0, 2):
            continue
        config = variant(tr, "Configuration", [])
        state = variant(tr, "State")
        row = {"state": state if state in ("idle", "pending", "active") else "unknown"}
        if codec == 0:
            row["sbc_channel_mode"] = SBC_MODE.get(config[0] & 15, "unknown") if len(config) == 4 else "unknown"
        else:
            row["aac_object_type"] = AAC_OBJECT_TYPE.get(config[0], "unknown") if len(config) == 6 else "unknown"
            row["aac_channels"] = AAC_CHANNEL_COUNT.get(config[2] & 0x0C) if len(config) == 6 else None
        modes.append(row)
    return modes


def graph_links(objects):
    from route import properties

    ports = {obj["id"]: properties(obj) for obj in objects if obj["type"] == "PipeWire:Interface:Port"}
    links = []
    for obj in objects:
        if obj["type"] != "PipeWire:Interface:Link":
            continue
        info = obj["info"]
        out, into = info["output-port-id"], info["input-port-id"]
        out_ch, in_ch = (ports.get(port, {}).get("audio.channel") for port in (out, into))
        links.append({"out_node": info["output-node-id"], "out_port": out,
                      "out_channel": out_ch if out_ch in CHANNELS else "other",
                      "out_monitor": ports.get(out, {}).get("port.monitor") in (True, "true"),
                      "in_node": info["input-node-id"], "in_port": into,
                      "in_channel": in_ch if in_ch in CHANNELS else "other",
                      "state": info.get("state", "unknown")})
    return links


def topology(objects, source, sink):
    from route import properties

    links = graph_links(objects)
    legs = [row for row in links if row["out_node"] == source or row["in_node"] == sink]
    active_inputs = Counter(row["in_port"] for row in legs if row["in_node"] == sink and row["state"] == "active")
    connected_nodes = {row[key] for row in legs for key in ("out_node", "in_node")} - {source, sink}
    neighbors = []
    loopback_groups = {}
    for node in objects:
        if node["type"] != "PipeWire:Interface:Node" or node["id"] not in connected_nodes:
            continue
        props = properties(node)
        name = props.get("node.name", "")
        leg = "loopback_capture" if name.startswith(("input.loopback-", "input.pw-loopback")) else (
            "loopback_playback" if name.startswith(("output.loopback-", "output.pw-loopback")) else "other")
        summary = dict(node_summary(node), role=leg)
        group = props.get("node.link-group")
        if group and leg != "other":
            summary["loopback_group"] = loopback_groups.setdefault(group, len(loopback_groups) + 1)
        neighbors.append(summary)
    return {"links_at_source_or_sink": legs, "neighbors": neighbors,
            "active_sources_to_headphones": sorted({row["out_node"] for row in legs
                                                    if row["in_node"] == sink and row["state"] == "active"}),
            "headphones_ports_with_multiple_inputs": sorted(port for port, count in active_inputs.items() if count > 1)}


def tap_matches(links, target, recorder, monitor=False):
    attached = [row for row in links if row["in_node"] == recorder and row["state"] == "active"]
    actual = {(row["out_node"], row["out_channel"], row["in_channel"], row["out_monitor"]) for row in attached}
    return len(attached) == 2 and actual == {(target, ch, ch, monitor) for ch in CHANNELS}


def node_summary(node):
    from route import properties

    props = properties(node)
    params = node["info"].get("params", {})
    formats = []
    for item in params.get("Format", []):
        positions = item.get("position") or []
        formats.append({"rate": item.get("rate"), "channels": item.get("channels"),
                        "position": [p if p in CHANNELS else "other" for p in positions]})
    return {"id": node["id"], "formats": formats,
            "mixing": {name: props[name] for name in (
                "stream.dont-remix", "channelmix.disable", "channelmix.upmix", "channelmix.mix-lfe",
                "resample.disable", "node.autoconnect") if name in props}}


def private_pipewire_env():
    from pi_ctl import PIPEWIRE_PREFIX, PIPEWIRE_SOCKET

    runtime = Path(os.environ.get("XDG_RUNTIME_DIR") or f"/run/user/{os.getuid()}")
    sockets = [p for p in runtime.glob(f"{PIPEWIRE_PREFIX}*/{PIPEWIRE_SOCKET}") if p.is_socket()]
    if len(sockets) != 1:
        raise RuntimeError(f"Expected one private PipeWire socket, found {len(sockets)}")
    socket = sockets[0]
    return dict(os.environ, PIPEWIRE_RUNTIME_DIR=str(socket.parent), PIPEWIRE_REMOTE=socket.name)


def recording_rate(summary):
    for item in summary["formats"]:
        rate = item["rate"]
        if type(rate) is int and 8000 <= rate <= 192000 and rate % 10 == 0:
            return rate
    return RATE


def recorder(env, target, name, monitor, rate, output):
    props = {"node.name": name, "node.passive": True, "node.dont-fallback": True,
             "node.dont-reconnect": True, "stream.dont-remix": True}
    if monitor:
        props["stream.capture.sink"] = True
    args = ["pw-record", "--target", target, "--rate", str(rate), "--format", "s16",
            "--channels", "2", "--channel-map", "stereo", "--raw", "--properties", json.dumps(props), "-"]
    return subprocess.Popen(args, env=env, stdout=output, stderr=subprocess.DEVNULL)


def capture(seconds, graph_only=False):
    from media_diag import capture_json, enrolled_path
    from pi_ctl import OUTPUT, bluez
    from route import alsa_index, find_route, normalized, properties, stop

    path = enrolled_path()
    if path is None:
        raise RuntimeError("No enrolled Android found")
    env = private_pipewire_env()
    objects = capture_json(["pw-dump"], env=env)
    route = find_route(objects, normalized(path.rsplit("/dev_", 1)[1]), OUTPUT, alsa_index(OUTPUT))
    if route is None:
        raise RuntimeError("No enrolled A2DP route. Start playing the test WAV on Android first")
    nodes = {properties(obj).get("node.name"): obj for obj in objects if obj["type"] == "PipeWire:Interface:Node"}
    source, sink = (nodes[name] for name in route[:2])
    result = {"codec": route[2], "source": node_summary(source), "headphones": node_summary(sink),
              "topology": topology(objects, source["id"], sink["id"])}
    query = bluez("--json=short", "call", "org.bluez", "/", "org.freedesktop.DBus.ObjectManager", "GetManagedObjects")
    try:
        result["transport"] = transport_modes(capture_json(query), path)
    except (OSError, RuntimeError, ValueError, subprocess.SubprocessError):
        result["transport"] = "unavailable"
    if graph_only:
        return result
    taps = (("decoded_source", source, False), ("headphones_monitor", sink, True))
    rates = {"decoded_source": recording_rate(result["source"]),
             "headphones_monitor": recording_rate(result["headphones"])}
    labels = {key: f"overtooth-stereo-{os.getpid()}-{key}" for key, _, _ in taps}
    with tempfile.TemporaryDirectory(prefix="overtooth-stereo-") as temp:
        children, files = {}, {}
        try:
            for key, node, monitor in taps:
                props = properties(node)
                target = props["node.name"]
                files[key] = Path(temp) / key
                with files[key].open("xb") as output:
                    children[key] = recorder(env, target, labels[key], monitor, rates[key], output)
            began = time.monotonic()
            checked = {key: [] for key in labels}
            observed = {key: [] for key in labels}
            # Check the actual links while recording. Reject measurements that could have remixed.
            for elapsed in (min(1.5, seconds / 3), seconds / 2, seconds):
                time.sleep(max(0, began + elapsed - time.monotonic()))
                graph = capture_json(["pw-dump"], env=env)
                ids = {properties(obj).get("node.name"): obj["id"] for obj in graph if obj["type"] == "PipeWire:Interface:Node"}
                links = graph_links(graph)
                for key, node, monitor in taps:
                    recorder_id = ids.get(labels[key])
                    checked[key].append(tap_matches(links, node["id"], recorder_id, monitor))
                    observed[key].append({"recorder_present": recorder_id is not None,
                                          "input_links": [link for link in links if link["in_node"] == recorder_id]})
        finally:
            for child in children.values():
                stop(child)
        for key in labels:
            size = files[key].stat().st_size
            rate = rates[key]
            verified = all(checked[key]) and size >= rate * 4 and size % 4 == 0
            result[key] = {"tap_fl_fr_verified": verified, "active_at_checks": checked[key],
                           "sample_rate": rate, "pcm_seconds": round(size / (rate * 4), 2),
                           "measurements": channel_measurements(files[key].read_bytes(), rate) if verified else None}
            if not verified:
                result[key]["link_checks"] = observed[key]
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--generate", type=Path, metavar="WAV")
    parser.add_argument("--graph-only", action="store_true", help="report topology and codec mode without recording")
    parser.add_argument("--seconds", type=int, default=18, help="capture duration on Raspberry Pi, 8 to 30 seconds")
    args = parser.parse_args()
    if args.generate:
        stimulus(args.generate)
        print(args.generate)
        return 0
    if not 8 <= args.seconds <= 30:
        parser.error("--seconds must be in 8..30")
    try:
        print(json.dumps(capture(args.seconds, args.graph_only), indent=2))
    except (OSError, RuntimeError, ValueError, KeyError, subprocess.SubprocessError) as error:
        print(str(error) if type(error) is RuntimeError else type(error).__name__, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
