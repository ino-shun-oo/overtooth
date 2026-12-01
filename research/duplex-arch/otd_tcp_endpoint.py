"""An OTD earbud endpoint reachable over TCP, for testing hosts without any radio.

Speaks the same bytes as the RFCOMM service (2-byte length, 8-byte header, payload). Sends a recording (or the
synthetic voice) as Opus, and can misbehave on purpose: a clock that runs fast or slow, frames thrown away,
frames delayed.

    python otd_tcp_endpoint.py --port 47000 --skew-ppm 300 --drop-percent 3 --jitter-ms 25
"""
from __future__ import annotations

import argparse, ctypes, random, socket, struct, sys, time

import overtooth_duplex as otd

PING, PONG = 0x04, 0x05
OFFER = [{"codec": "opus", "rate": 16000, "frame_ms": 20, "bitrate": 24000},
         {"codec": "opus", "rate": 16000, "frame_ms": 10, "bitrate": 24000},
         {"codec": "opus", "rate": 16000, "frame_ms": 40, "bitrate": 24000},
         {"codec": "opus", "rate": 16000, "frame_ms": 10, "bitrate": 32000, "fec": 1},
         {"codec": "opus", "rate": 16000, "frame_ms": 10, "bitrate": 24000, "app": "lowdelay"}]


def serve(args):
    if sys.platform == "win32":
        ctypes.windll.winmm.timeBeginPeriod(1)
    if args.wav:
        from pc_earbud import load_voice
        voice = load_voice(args.wav, 16000)
    else:
        from sim_duplex import voice_pcm
        voice = voice_pcm(16000, 30.0)
    server = socket.socket()
    server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    server.bind(("127.0.0.1", args.port))
    server.listen(1)
    print("listening on", args.port, flush=True)
    conn, _ = server.accept()
    conn.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
    conn.settimeout(0.0005)
    buf, rng = b"", random.Random(1)
    codec = t_start = None
    seq = pos = sent = dropped = 0
    due, step, n = 0.0, 0.0, 0
    delayed: list[tuple[float, bytes]] = []
    skew = 1 + args.skew_ppm * 1e-6

    def out(packet: otd.Packet) -> bytes:
        body = packet.to_bytes()
        return struct.pack("<H", len(body)) + body

    while True:
        try:
            data = conn.recv(4096)
            if not data:
                break
            buf += data
        except (socket.timeout, BlockingIOError):
            pass
        except OSError:
            break
        while len(buf) >= 2 and len(buf) >= 2 + struct.unpack_from("<H", buf)[0]:
            (size,) = struct.unpack_from("<H", buf)
            packet, buf = otd.Packet.from_bytes(buf[2:2 + size]), buf[2 + size:]
            if packet.type == otd.HELLO:
                conn.sendall(out(otd.Packet.control(otd.HELLO, v=otd.VERSION, codecs=OFFER)))
            elif packet.type == otd.START:
                c = packet.json()
                codec = otd.OpusUplink(c["rate"], c["frame_ms"], c["bitrate"], app=c.get("app", "voip"), fec=c.get("fec", 0), loss=10)
                n, step = codec.frame_samples, c["frame_ms"] / 1000 / skew
                due = time.perf_counter() + step
                t_start, seq, pos = due - step, 0, 0
            elif packet.type == PING:
                where = (time.perf_counter() - t_start) * 16000 * skew if codec else None
                conn.sendall(out(otd.Packet.control(PONG, id=packet.json().get("id"), pos=where)))
            elif packet.type == otd.STOP:
                print(f"stopped: sent {sent}, dropped on purpose {dropped}", flush=True)
                return
        now = time.perf_counter()
        while delayed and delayed[0][0] <= now:
            conn.sendall(delayed.pop(0)[1])
        while codec and now >= due:
            index = pos % (len(voice) - n)
            for frame in codec.encode(voice[index:index + n]):
                wire = out(otd.Packet(otd.AUDIO, otd.FLAG_RESET if seq == 0 else 0, seq, pos, frame))
                if rng.random() * 100 < args.drop_percent:
                    dropped += 1
                elif args.jitter_ms:
                    delayed.append((now + abs(rng.gauss(0, args.jitter_ms / 2000)), wire))
                    delayed.sort()
                    sent += 1
                else:
                    conn.sendall(wire)
                    sent += 1
                seq += 1
            pos += n
            due += step


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--port", type=int, default=47000)
    ap.add_argument("--wav")
    ap.add_argument("--skew-ppm", type=float, default=0)
    ap.add_argument("--drop-percent", type=float, default=0)
    ap.add_argument("--jitter-ms", type=float, default=0, help="spread of an artificial delay added to each packet")
    serve(ap.parse_args())
