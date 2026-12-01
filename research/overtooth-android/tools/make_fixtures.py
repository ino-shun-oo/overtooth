"""Writes the test fixtures of sdk-core from the two existing implementations of Overtooth Duplex.

    python tools/make_fixtures.py [--endpoint path/to/otd_endpoint.exe]

1. otd_vectors.json            packets built by the host reference (research/duplex-arch/overtooth_duplex.py)
2. endpoint_transcript.json    what the firmware team's endpoint core answers to HELLO / START / PING / STOP
                               (only with --endpoint: their exerciser built from their sources; synthetic 1 kHz tone)
3. playout_reference.json      a synthetic arrival trace and what the reference playout rule (otd_playout.py) does on it

The Java tests read these files; they do not need Python. Re-run this script when the protocol or the rule changes.
"""
import argparse, json, random, subprocess, sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
REF = HERE.parents[1] / "duplex-arch"
OUT = HERE.parent / "sdk-core" / "src" / "test" / "resources"
sys.path.insert(0, str(REF))
import overtooth_duplex as otd          # noqa: E402
import otd_playout                      # noqa: E402
import numpy as np                      # noqa: E402

PING, PONG = 0x04, 0x05
OFFER = [{"codec": "opus", "rate": 16000, "frame_ms": 20, "bitrate": 24000},
         {"codec": "opus", "rate": 16000, "frame_ms": 10, "bitrate": 24000},
         {"codec": "opus", "rate": 16000, "frame_ms": 40, "bitrate": 24000},
         {"codec": "opus", "rate": 16000, "frame_ms": 10, "bitrate": 32000, "fec": 1},
         {"codec": "opus", "rate": 16000, "frame_ms": 10, "bitrate": 24000, "app": "lowdelay"},
         {"codec": "opus", "rate": 16000, "frame_ms": 5, "bitrate": 32000, "app": "lowdelay"},
         {"codec": "opus", "rate": 16000, "frame_ms": 20, "bitrate": 32000, "fec": 1}]


def framed(p: otd.Packet) -> str:
    body = p.to_bytes()
    return (len(body).to_bytes(2, "little") + body).hex()


def vectors():
    cases = [("hello_host", otd.Packet.control(otd.HELLO, v=otd.VERSION)),
             ("hello_earbud", otd.Packet.control(otd.HELLO, v=otd.VERSION, codecs=OFFER)),
             ("start_10ms", otd.Packet.control(otd.START, **OFFER[1])),
             ("start_5ms_lowdelay", otd.Packet.control(otd.START, **OFFER[5])),
             ("stop", otd.Packet(otd.STOP)),
             ("ping", otd.Packet.control(PING, id=7)),
             ("pong", otd.Packet.control(PONG, id=7, pos=123456.5)),
             ("pong_idle", otd.Packet.control(PONG, id=8, pos=None)),
             ("audio_first", otd.Packet(otd.AUDIO, otd.FLAG_RESET, 0, 0, bytes(range(30)))),
             ("audio_wrap_seq", otd.Packet(otd.AUDIO, 0, 65535, 65535 * 160, bytes(60))),
             ("audio_wrap_timestamp", otd.Packet(otd.AUDIO, 0, 12, 0xFFFFFFFF, b"\x01\x02\x03"))]
    rows = [{"name": n, "framed_hex": framed(p), "type": p.type, "flags": p.flags, "sequence": p.sequence & 0xFFFF,
             "timestamp": p.timestamp & 0xFFFFFFFF, "payload_hex": p.payload.hex()} for n, p in cases]
    (OUT / "otd_vectors.json").write_text(json.dumps(rows, indent=1), encoding="utf-8")
    print("otd_vectors.json", len(rows), "packets")


def transcript(exe: str):
    child = subprocess.Popen([exe, "exchange"], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, bufsize=1)

    def tell(text: str) -> list[str]:
        child.stdin.write(text + "\nmark\n")
        child.stdin.flush()
        out = []
        while True:
            line = child.stdout.readline().strip()
            if line == "." or line == "":
                return out
            out.append(line)

    steps = []

    def host(name: str, packet: otd.Packet):
        steps.append({"host": name, "sent_hex": framed(packet), "answer_hex": tell("rx " + framed(packet))})

    host("hello", otd.Packet.control(otd.HELLO, v=otd.VERSION))
    steps.append({"host": "tick", "sent_hex": "", "answer_hex": tell("tick 1")})      # the endpoint answers on its next tick
    answer = bytes.fromhex("".join(h for st in steps for h in st["answer_hex"]))
    offered = otd.Packet.from_bytes(answer[2:2 + int.from_bytes(answer[:2], "little")]).json()["codecs"]
    host("start", otd.Packet.control(otd.START, **offered[1]))
    for i in range(40):
        steps.append({"host": "tick", "sent_hex": "", "answer_hex": tell("tick 1")})
        if i == 20:
            host("ping", otd.Packet.control(PING, id=3))
    host("stop", otd.Packet(otd.STOP))
    for i in range(5):
        steps.append({"host": "tick", "sent_hex": "", "answer_hex": tell("tick 1")})
    child.stdin.close()
    (OUT / "endpoint_transcript.json").write_text(json.dumps({"note": "answers of the firmware team's endpoint core (exerciser, 'exchange' mode); one tick = 10 ms of capture", "steps": steps}, indent=1), encoding="utf-8")
    print("endpoint_transcript.json", len(steps), "steps")


def playout():
    rng = random.Random(20261201)
    scenarios = []
    for name, frame_ms, ppm, jitter, stalls, seconds in (("steady_10ms", 10, 0, 6, 0, 120), ("skew_plus300_10ms", 10, 300, 6, 0, 300),
                                                         ("skew_minus200_10ms", 10, -200, 6, 0, 300), ("bursty_5ms", 5, 30, 10, 3, 180),
                                                         ("stall_10ms", 10, 30, 6, 4, 180)):
        n = seconds * 1000 // frame_ms
        t = np.arange(n) * frame_ms / (1 + ppm * 1e-6) + 5.0          # the sender's clock runs fast by ppm
        extra = np.array([max(0.0, rng.gauss(0, jitter)) + (rng.random() < 0.08) * rng.uniform(15, 30) for _ in range(n)])
        for _ in range(stalls):
            at = rng.randrange(n // 5, n - 200)
            length = rng.uniform(80, 220)
            for k in range(int(length / frame_ms) + 1):               # packets queue behind the stall and arrive together
                extra[at + k] = max(extra[at + k], length - k * frame_ms)
        arrivals = np.maximum.accumulate(t + extra)                   # the link keeps order
        p = otd_playout.run(arrivals, lambda q: q * frame_ms / (1 + ppm * 1e-6), frame_ms, rule="resample", pct=0.99)
        s = otd_playout.summarise(p)
        scenarios.append({"name": name, "frame_ms": frame_ms, "ppm": ppm, "arrivals_ms": [round(float(a), 3) for a in arrivals],
                          "reference": {k: s[k] for k in ("delay_p50", "delay_p95", "delay_p99", "played", "plc", "silence", "late",
                                                          "inserted", "dropped", "ratio_ppm_mean", "delay_growth_ms_per_hour")}})
        print(name, scenarios[-1]["reference"])
    (OUT / "playout_reference.json").write_text(json.dumps({"note": "delay = playout time minus capture time, no codec look-ahead, no output device", "scenarios": scenarios}), encoding="utf-8")


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--endpoint")
    args = ap.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)
    vectors()
    if args.endpoint:
        transcript(args.endpoint)
    playout()
