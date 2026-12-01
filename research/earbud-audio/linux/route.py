"""Route only the enrolled Bluetooth source to the named ALSA output."""

import argparse
import json
from pathlib import Path
import re
import signal
import subprocess
import time

ALSA_CARD_NAMES = ("alsa.card_name", "api.alsa.card.name", "alsa.card_id", "api.alsa.card.id")
ALSA_CARD_NUMBERS = ("alsa.card", "api.alsa.card", "api.alsa.pcm.card")


def normalized(value):
    return re.sub(r"[^a-fA-F0-9]", "", str(value)).lower()


def properties(obj):
    return obj.get("info", {}).get("props", {})


def bluetooth_peer_matches(props, parent, peer):
    addresses = {normalized(value) for record in (props, parent)
                 if (value := record.get("api.bluez5.address"))}
    if addresses:
        return addresses == {peer}
    names = (props.get("node.name", ""), parent.get("device.name", ""))
    tokens = {normalized(token) for name in names for token in name.split(".")[1:]
              if re.fullmatch(r"[0-9a-fA-F]{12}|(?:[0-9a-fA-F]{2}[:_-]){5}[0-9a-fA-F]{2}", token)}
    return tokens == {peer}


def alsa_card_matches(props, parent, card, alsa_number):
    names = {record.get(key) for record in (props, parent) for key in ALSA_CARD_NAMES}
    numbers = {str(record.get(key, "")) for record in (props, parent) for key in ALSA_CARD_NUMBERS}
    return card in names or (alsa_number is not None and str(alsa_number) in numbers)


def find_route(objects, peer, card, alsa_number=None):
    prop_by_id = {obj.get("id"): properties(obj) for obj in objects}
    sources, outputs = [], []
    for obj in objects:
        if obj.get("type") != "PipeWire:Interface:Node":
            continue
        props = properties(obj)
        try:
            parent = prop_by_id.get(int(props.get("device.id", -1)), {})
        except (TypeError, ValueError):
            parent = {}
        node = str(props.get("node.name", ""))
        media_class = props.get("media.class")
        if media_class == "Audio/Source" and node.startswith("bluez_input."):
            profile = props.get("api.bluez5.profile")
            factory = props.get("factory.name")
            if profile not in (None, "a2dp-source") or factory not in (None, "api.bluez5.a2dp.source"):
                continue
            if bluetooth_peer_matches(props, parent, peer):
                codec = props.get("api.bluez5.codec") or parent.get("api.bluez5.codec") or "unknown"
                if codec not in ("sbc", "sbc_xq", "aac", "unknown"):
                    continue
                sources.append((node, codec))
        if (media_class == "Audio/Sink" and node.startswith("alsa_output.")
                and alsa_card_matches(props, parent, card, alsa_number)):
            outputs.append(node)
    # Avoid selecting an unintended channel if the graph exposes multiple candidates.
    if len(sources) == len(outputs) == 1:
        return sources[0][0], outputs[0], sources[0][1]
    return None


def alsa_index(card):
    path = Path("/proc/asound") / card
    try:
        name = path.resolve(strict=True).name
    except OSError:
        name = ""
    if re.fullmatch(r"card\d+", name):
        return name[4:]
    for id_path in Path("/sys/class/sound").glob("card*/id"):
        try:
            if id_path.read_text().strip() == card and re.fullmatch(r"card\d+", id_path.parent.name):
                return id_path.parent.name[4:]
        except OSError:
            continue
    return None


def route_identity(objects, route):
    names = route[:2]
    serials = {properties(obj).get("node.name"): properties(obj).get("object.serial", obj.get("id"))
               for obj in objects if obj.get("type") == "PipeWire:Interface:Node"}
    return tuple(serials[name] for name in names)


def stop(child):
    if child is None or child.poll() is not None:
        return
    child.terminate()
    try:
        child.wait(timeout=3)
    except subprocess.TimeoutExpired:
        child.kill()
        child.wait()


def run(peer, card):
    running = True

    def on_signal(_number, _frame):
        nonlocal running
        running = False

    signal.signal(signal.SIGTERM, on_signal)
    signal.signal(signal.SIGINT, on_signal)
    loop, route, identity = None, None, None
    graph_error = None
    print("OTD_MEDIA_WAIT looking for the enrolled A2DP source and wired output", flush=True)
    try:
        while running:
            try:
                dump = subprocess.run(["pw-dump"], capture_output=True, text=True, timeout=4, check=True)
                objects = json.loads(dump.stdout)
                found = find_route(objects, peer, card, alsa_index(card))
                found_identity = route_identity(objects, found) if found else None
            except (subprocess.SubprocessError, ValueError, OSError) as error:
                if type(error) != graph_error:
                    print(f"OTD_MEDIA_GRAPH_ERROR error={type(error).__name__}", flush=True)
                graph_error = type(error)
                time.sleep(0.75)
                continue
            graph_error = None
            if found != route or found_identity != identity or (route and loop.poll() is not None):
                stop(loop)
                if route and found is None:
                    print("OTD_MEDIA_DOWN", flush=True)
                loop, route, identity = None, found, found_identity
                if route:
                    source, sink, codec = route
                    props = json.dumps({"node.dont-fallback": True, "stream.dont-remix": True})
                    loop = subprocess.Popen([
                        "pw-loopback", "-C", str(source), "-P", str(sink), "-c", "2", "-m", "[ FL FR ]",
                        "--capture-props", props, "--playback-props", props,
                    ], stdout=subprocess.DEVNULL)
                    print(f"OTD_MEDIA_ROUTE codec={codec}", flush=True)
            time.sleep(0.75)
    finally:
        stop(loop)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--peer", required=True)
    parser.add_argument("--card", default="Headphones")
    args = parser.parse_args()
    peer = normalized(args.peer)
    if len(peer) != 12 or not re.fullmatch(r"[A-Za-z0-9_]+", args.card):
        parser.error("provide the enrolled peer and an ALSA card ID")
    run(peer, args.card)


if __name__ == "__main__":
    main()
