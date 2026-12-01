"""Overtooth Duplex host for a desktop OS: receive the microphone and hand it to an audio device.

Meant for the next step, when a separate device (the Raspberry Pi prototype) is the earbud and a Windows PC is the
host. Pointing the output at a *virtual audio cable* turns the Overtooth microphone into a microphone that any call
program can select. This program does not install such a driver; it only writes to an output device by name.

    python win_host.py --rfcomm <Bluetooth-address>,3 --device "CABLE Input"     # real link (see status below)
    python win_host.py --tcp 127.0.0.1:47000 --wav out.wav --seconds 20        # test against otd_tcp_endpoint.py

Status (2026-11-30)
    tested     protocol, jitter buffer, concealment/FEC, clock following, WAV output: over TCP on one PC
    NOT tested the Bluetooth socket (this PC's adapter is switched to the lab driver), and output to a real or
               virtual audio device. The RFCOMM channel number must be given by hand; looking it up from the
               service UUID through the Windows Bluetooth API is not written yet.

The playout rule is the one in otd_playout.py ("resample"), here with real decoding through libopus.
"""
from __future__ import annotations

import argparse, ctypes, json, socket, struct, threading, time, wave
from pathlib import Path

import numpy as np

import overtooth_duplex as otd
from plc_eval import Opus

PING, PONG = 0x04, 0x05


class Receiver:
    """Protocol side: reads packets from a byte stream and hands frames to the playout."""

    def __init__(self, stream: socket.socket, codec_index: int):
        self.s, self.codec_index, self.buf = stream, codec_index, b""
        self.lock = threading.Lock()
        self.frames: dict[int, bytes] = {}
        self.recent: list[float] = []
        self.last_ext, self.play_q, self.first_arrival = -1, -1, None
        self.config, self.late, self.received, self.pongs = None, 0, 0, []
        self.frame_ms = 10

    def send(self, packet: otd.Packet):
        body = packet.to_bytes()
        self.s.sendall(struct.pack("<H", len(body)) + body)

    def read(self) -> otd.Packet | None:
        while True:
            if len(self.buf) >= 2:
                (n,) = struct.unpack_from("<H", self.buf)
                if len(self.buf) >= 2 + n:
                    body, self.buf = self.buf[2:2 + n], self.buf[2 + n:]
                    return otd.Packet.from_bytes(body)
            data = self.s.recv(4096)
            if not data:
                return None
            self.buf += data

    def start(self):
        self.send(otd.Packet.control(otd.HELLO, v=otd.VERSION))
        hello = self.read().json()
        self.config = hello["codecs"][min(self.codec_index, len(hello["codecs"]) - 1)]
        self.frame_ms = self.config["frame_ms"]
        self.send(otd.Packet.control(otd.START, **self.config))
        threading.Thread(target=self.loop, daemon=True).start()

    def loop(self):
        next_ping, ping_id, sent = time.perf_counter() + 0.3, 0, {}
        while True:
            packet = self.read()
            now = time.perf_counter() * 1000
            if packet is None:
                return
            if time.perf_counter() >= next_ping:
                sent[ping_id] = now
                self.send(otd.Packet.control(PING, id=ping_id))
                ping_id, next_ping = ping_id + 1, next_ping + 1
            if packet.type == PONG:
                answer = packet.json()
                if answer.get("pos") is not None and answer["id"] in sent:
                    self.pongs.append((now - sent[answer["id"]], (now + sent[answer["id"]]) / 2, answer["pos"]))
                continue
            if packet.type != otd.AUDIO:
                continue
            with self.lock:
                ext = packet.sequence if self.last_ext < 0 else self.last_ext + ((packet.sequence - self.last_ext + 32768) % 65536 - 32768)
                self.last_ext = max(self.last_ext, ext)
                self.received += 1
                if self.first_arrival is None:
                    self.first_arrival, self.play_q = now, ext
                self.recent.append(now - ext * self.frame_ms)
                del self.recent[:-1024]
                if ext < self.play_q:
                    self.late += 1
                else:
                    self.frames[ext] = packet.payload


def run(args) -> dict:
    if args.tcp:
        host, port = args.tcp.split(":")
        stream = socket.create_connection((host, int(port)))
        stream.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
    else:
        address, channel = args.rfcomm.split(",")
        stream = socket.socket(socket.AF_BLUETOOTH, socket.SOCK_STREAM, socket.BTPROTO_RFCOMM)   # untested, see module text
        stream.connect((address, int(channel)))
    rx = Receiver(stream, args.codec)
    rx.start()
    frame_ms, rate = rx.frame_ms, rx.config["rate"]
    lookahead = 2.5 if rx.config.get("app") == "lowdelay" else 6.5
    opus = Opus()
    dec = ctypes.c_void_p(opus.lib.otd_dec_new(rate))
    n = rate * frame_ms // 1000
    pcm = np.zeros(n, np.int16)
    if args.fine_timer:
        ctypes.windll.winmm.timeBeginPeriod(1)

    out_stream, wav = None, None
    if args.wav:
        wav = wave.open(args.wav, "wb")
        wav.setnchannels(1), wav.setsampwidth(2), wav.setframerate(rate)
    if args.device:
        import sounddevice as sd
        out_stream = sd.OutputStream(samplerate=rate, channels=1, dtype="int16", device=args.device, latency="low")
        out_stream.start()

    while rx.first_arrival is None:
        time.sleep(0.002)
    stats = {k: 0 for k in ("played", "plc", "fec", "silence", "inserted", "dropped")}
    due = rx.first_arrival + args.hold
    ratio, trim, last_control, pending, missing_run, frac, previous = 1.0, 0.0, 0.0, 0, 0, 0.0, 0
    control, ages, t_end, safety = [], [], time.perf_counter() + args.seconds, 3.0
    while time.perf_counter() < t_end:
        wait = due / 1000 - time.perf_counter()
        if wait > 0:
            time.sleep(wait)
        now = time.perf_counter() * 1000
        with rx.lock:
            playout_p = due - rx.play_q * frame_ms
            if now - last_control >= 500 and len(rx.recent) >= 100:
                last_control = now
                ordered = sorted(rx.recent)
                slow, fast = ordered[min(len(ordered) - 1, int(len(ordered) * args.pct))], ordered[int(len(ordered) * 0.05)]
                error = playout_p - (slow + safety)
                if error < -frame_ms * 0.75:
                    pending += int(min(8, np.ceil(-error / frame_ms)))
                elif error > 2.5 * frame_ms + 10:
                    rx.frames.pop(rx.play_q, None)
                    rx.play_q += 1
                    stats["dropped"] += 1
                elif not args.no_resample:
                    trim = max(-0.002, min(0.002, trim + 0.02 * max(-1.0, min(1.0, error)) * 1e-4))
                    ratio = 1.0 + trim + max(-0.003, min(0.003, error * 0.0003))
                control.append((round(now / 1000, 1), round(playout_p - fast, 1), round(error, 1), round((ratio - 1) * 1e6)))
            q = rx.play_q
            if pending > 0:
                pending -= 1
                stats["inserted"] += 1
                frame, mode = None, "plc"
            else:
                frame = rx.frames.pop(q, None)
                nxt = rx.frames.get(q + 1)
                if frame is not None:
                    mode, missing_run = "play", 0
                elif nxt is not None and opus.lib.otd_has_lbrr(nxt, len(nxt)) > 0:
                    frame, mode, missing_run = nxt, "fec", 0
                elif missing_run * frame_ms < 60:
                    mode, missing_run = "plc", missing_run + 1
                else:
                    mode, missing_run = "silence", missing_run + 1
                rx.play_q += 1
        if mode == "play":
            opus.lib.otd_dec(dec, frame, len(frame), pcm.ctypes.data, n, 0)
            stats["played"] += 1
        elif mode == "fec":
            opus.lib.otd_dec(dec, frame, len(frame), pcm.ctypes.data, n, 1)
            stats["fec"] += 1
        else:
            opus.lib.otd_dec(dec, None, 0, pcm.ctypes.data, n, 0)
            if mode == "silence":
                pcm[:] = 0
                stats["silence"] += 1
            elif pending >= 0 and frame is None:
                stats["plc"] += 1
        # stretch or squeeze the frame to last frame / ratio
        positions = np.arange(frac, n, ratio)
        ext = np.concatenate(([previous], pcm)).astype(np.float64)
        whole = positions.astype(int)
        block = (ext[whole] + (ext[whole + 1] - ext[whole]) * (positions - whole)).astype(np.int16)
        frac, previous = positions[-1] + ratio - n, int(pcm[-1])
        if wav:
            wav.writeframes(block.tobytes())
        if out_stream:
            out_stream.write(block)
        if rx.pongs:
            rtt, mid, pos = min(rx.pongs[-5:])
            captured = mid + (q * n - lookahead * rate / 1000 - pos) * 1000 / rate
            ages.append(now - captured)
        due += frame_ms / ratio
    rx.send(otd.Packet(otd.STOP))
    if wav:
        wav.close()
    a = np.array(ages[len(ages) // 10:] or [0.0])
    third = len(a) // 3 or 1
    return {"codec": rx.config, "seconds": args.seconds, "received": rx.received, "late": rx.late, **stats,
            "capture_to_decoded_ms": {"p50": round(float(np.median(a)), 1), "p95": round(float(np.percentile(a, 95)), 1),
                                      "p99": round(float(np.percentile(a, 99)), 1),
                                      "thirds": [round(float(np.median(a[i * third:(i + 1) * third])), 1) for i in range(3)]},
            "ratio_ppm_last": control[-1][3] if control else 0, "hold_ms_last": control[-1][1] if control else None,
            "note": "capture -> decoded sound handed to the audio device; the device's own delay is not included"}


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--tcp", help="HOST:PORT of otd_tcp_endpoint.py (testing)")
    ap.add_argument("--rfcomm", help="ADDRESS,CHANNEL of the earbud's OTD service")
    ap.add_argument("--device", help="name of the audio output device to write to (for example a virtual cable)")
    ap.add_argument("--wav", help="also write what is played to this file")
    ap.add_argument("--codec", type=int, default=1, help="index into the earbud's offer")
    ap.add_argument("--seconds", type=float, default=30)
    ap.add_argument("--hold", type=float, default=40, help="initial hold in ms")
    ap.add_argument("--pct", type=float, default=0.99)
    ap.add_argument("--no-resample", action="store_true")
    ap.add_argument("--coarse-timer", dest="fine_timer", action="store_false")
    args = ap.parse_args()
    if not (args.tcp or args.rfcomm):
        ap.error("give --tcp or --rfcomm")
    print(json.dumps(run(args), indent=1))


if __name__ == "__main__":
    main()
