"""Test the embedded C endpoint against a separate checkout of the draft-0 host."""

import argparse
import importlib.util
from pathlib import Path
import struct
import subprocess
import sys

import numpy as np


def load_host(path):
    spec = importlib.util.spec_from_file_location("otd_reference_host", path)
    if spec is None or spec.loader is None:
        raise ValueError("provide the independent overtooth_duplex.py")
    host = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = host
    # Never write __pycache__ into the host developer's checkout.
    sys.dont_write_bytecode = True
    spec.loader.exec_module(host)
    return host


def wire(packet):
    body = packet.to_bytes()
    return struct.pack("<H", len(body)) + body


def run(host, executable, ms):
    config = {"bitrate": 24000, "frame_ms": ms, "codec": "opus", "rate": 16000}
    get_offer = wire(host.Packet.control(host.HELLO, v=host.VERSION))
    start = wire(host.Packet.control(host.START, **config))
    stop = wire(host.Packet(host.STOP))
    ping_off = wire(host.Packet.control(host.PING, id=0))
    ping_on = wire(host.Packet.control(host.PING, id=1))
    operations = [
        "tick 8",
        "rx " + get_offer[:1].hex(),
        "rx " + get_offer[1:].hex(),
        "drain",
        "rx " + ping_off.hex(),
        "drain",
        "rx " + start[:5].hex(),
        "rx " + start[5:].hex(),
        "tick 60",
        "rx " + ping_on.hex(),
        "drain",
        "rx " + stop.hex(),
        "tick 8",
        "rx " + start.hex(),
        "tick 4",
        "close",
        "tick 8",
        "open",
        "rx " + start.hex(),
        "tick 4",
        "rx " + get_offer.hex(),
        "drain",
        "rx " + start.hex(),
        "tick 4",
        "close",
    ]
    result = subprocess.run(
        [str(executable), "exchange"],
        input="\n".join(operations) + "\n",
        text=True,
        capture_output=True,
        check=True,
        timeout=30,
    )
    messages = []
    for line in result.stdout.splitlines():
        packet = bytes.fromhex(line)
        assert struct.unpack_from("<H", packet)[0] == len(packet) - 2
        messages.append(host.Packet.from_bytes(packet[2:]))
    offers = [packet for packet in messages if packet.type == host.HELLO]
    assert len(offers) == 2 and offers[0].json() == offers[1].json()
    offer = offers[0]
    pongs = [packet.json() for packet in messages if packet.type == host.PONG]
    assert pongs == [{"id": 0, "pos": None}, {"id": 1, "pos": 9600}]
    audio = [packet for packet in messages if packet.type == host.AUDIO]
    assert offer.type == host.HELLO and offer.json()["v"] == host.VERSION
    assert config in offer.json()["codecs"]
    frames, samples = 600 // ms, 16 * ms
    brief = 40 // ms
    assert len(audio) == frames + 2 * brief
    for stream in (audio[:frames], audio[frames:frames + brief], audio[frames + brief:]):
        for seq, packet in enumerate(stream):
            assert packet.type == host.AUDIO and packet.sequence == seq
            assert packet.timestamp == seq * samples and len(packet.payload) == 3 * ms
            assert packet.flags == (host.FLAG_RESET if seq == 0 else 0)

    ref = host.OpusUplink(sample_rate=16000, frame_ms=ms, bitrate=24000)
    jitter = host.JitterBuffer(depth=2)
    recovered = []
    for packet in audio[:frames]:
        jitter.push(packet.sequence, packet.payload)
        while jitter.ready():
            recovered.append(ref.decode(jitter.pop()))
    decoded = np.concatenate(recovered)[1600:].astype(np.float64)
    assert jitter.lost == 0 and jitter.received == frames
    assert decoded.size > 4800 and np.sqrt(np.mean(decoded**2)) > 100
    window = np.hanning(decoded.size)
    peak = np.argmax(np.abs(np.fft.rfft(decoded * window))) * 16000 / decoded.size
    assert 990 <= peak <= 1010, peak
    assert result.stderr.strip() == f"plays=96 captures=68 sent={len(audio)}"
    print(f"PASS {ms} ms: independent host decoded {peak:.1f} Hz mic, stereo ran across both connections")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--host", type=Path, required=True)
    parser.add_argument("--endpoint", type=Path, required=True)
    args = parser.parse_args()
    host = load_host(args.host.resolve())
    for ms in (10, 20, 40):
        run(host, args.endpoint.resolve(), ms)


if __name__ == "__main__":
    main()
