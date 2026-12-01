"""Real earbud, real radio: does small two-way data traffic fit next to A2DP on the same ACL link?

Overtooth Duplex needs the earbud to send about 50 to 100 small packets a second back to the host
while music plays. A stock earbud has no OTD service, but every Bluetooth device must answer an
L2CAP Echo Request by sending the same bytes back. So an echo at the microphone's packet rate and
size is a stand-in for the uplink: the earbud really transmits that many bytes, that often, on the
link that carries the music.

Phases, each `--seconds` long:
    1. echo alone            round-trip time with an idle link
    2. music alone           baseline delivery rate of the music packets
    3. music + echo          the case that matters
    4. music alone again     did anything stick?

Measured: echo round-trip time and losses; music packets written and packets the controller reports
delivered; any AVDTP signal the earbud sends. NOT measured: whether the earbud keeps *rendering* the
music. Earlier work showed delivery and rendering are separate things, so that needs ears.

Uses only standard L2CAP signalling. Touches nothing vendor-specific. The test tone is quiet
(`--gain`, default 0.05 of full scale).

    python echo_probe.py --rate 25 --size 40
    python echo_probe.py --listen          asks the wearer what they hear, in a window, phase by phase

--listen waits for the wearer to press Start, fades the tone in from -50 dB over six seconds, and has
a Stop button that cuts the link (and so the sound) at once.
"""
from __future__ import annotations

import argparse, asyncio, io, json, os, struct, sys, time, warnings
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
PRIVATE = HERE.parents[1] / "private" / "a2dp-mic"
SR = 44100


def quiet_music(seconds: float, gain: float, fade_in: bool = False) -> bytes:
    """Left 660 Hz beeps on the second, right 880 Hz on the half second, as an SBC stream."""
    import av
    t = np.arange(int(SR * seconds)) / SR
    pcm = np.zeros((len(t), 2), np.float32)
    if fade_in:                                              # -50 dB up to the target, evenly in dB
        gain = gain * 10 ** (-50 / 20 * (1 - t / t[-1]))
    for ch, (t0, f) in enumerate(((0.0, 660.0), (0.5, 880.0))):
        x = t % 1.0 - t0
        pcm[:, ch] = gain * np.clip(np.minimum(x, 0.18 - x) / 0.012, 0, 1) * np.sin(2 * np.pi * f * x)
    pcm, buf = (pcm * 32767).astype(np.int16), io.BytesIO()
    c = av.open(buf, "w", format="sbc")
    st = c.add_stream("sbc", rate=SR)
    st.codec_context.layout, st.codec_context.format, st.codec_context.bit_rate = "stereo", "s16", 328000
    n = st.codec_context.frame_size or 128
    for pos in range(0, len(pcm) - n + 1, n):
        f = av.AudioFrame.from_ndarray(np.ascontiguousarray(pcm[pos:pos + n].reshape(1, -1)), format="s16", layout="stereo")
        f.sample_rate, f.pts = SR, pos
        for p in st.encode(f):
            c.mux(p)
    for p in st.encode(None):
        c.mux(p)
    c.close()
    return buf.getvalue()


class Looper:
    """Endless reader: `intro` once (the fade-in), then `data` over and over."""

    def __init__(self, data: bytes, intro: bytes = b""):
        self.data, self.pos, self.intro = data, 0, intro

    async def read(self, n: int) -> bytes:
        out, self.intro = self.intro[:n], self.intro[n:]
        while len(out) < n:
            take = self.data[self.pos:self.pos + n - len(out)]
            out += take
            self.pos = (self.pos + len(take)) % len(self.data)
        return out


def summary(values_ms: list[float]) -> dict:
    if not values_ms:
        return {"n": 0}
    a = np.array(values_ms)
    return {"n": len(a), "p50": round(float(np.percentile(a, 50)), 1), "p95": round(float(np.percentile(a, 95)), 1),
            "p99": round(float(np.percentile(a, 99)), 1), "max": round(float(a.max()), 1)}


CHOICES = ("左右交互に、はっきり聞こえる", "聞こえるが、途切れる・ブツブツする", "片耳だけ、またはこもった音", "聞こえない")


class Window:
    """The wearer's side of a listening run. Tk runs on the main thread; the experiment asks from its own."""

    def __init__(self):
        import tkinter as tk
        self.tk, self.root = tk, tk.Tk()
        self.root.title("Overtooth 聴取テスト")
        self.root.attributes("-topmost", True)
        self.root.geometry("560x400")
        self.text = tk.Label(self.root, wraplength=520, justify="left", font=("Yu Gothic UI", 13))
        self.text.pack(padx=16, pady=14, anchor="w")
        self.box = tk.Frame(self.root)
        self.box.pack(padx=16, fill="x")
        tk.Button(self.root, text="停止（すぐに音を止める）", bg="#b00020", fg="white", font=("Yu Gothic UI", 12, "bold"),
                  command=lambda: os._exit(0)).pack(side="bottom", fill="x", padx=16, pady=14)
        self.root.protocol("WM_DELETE_WINDOW", lambda: os._exit(0))
        self.wanted, self.shown, self.answer = None, None, None
        self.root.after(100, self._poll)

    def ask(self, text: str, choices):                       # called from the experiment thread
        self.answer, self.wanted = None, (text, tuple(choices))

    def _poll(self):
        if self.wanted is not self.shown:
            self.shown = self.wanted
            text, choices = self.shown
            self.text.config(text=text)
            for child in self.box.winfo_children():
                child.destroy()
            for choice in choices:
                self.tk.Button(self.box, text=choice, font=("Yu Gothic UI", 12), anchor="w",
                               command=lambda c=choice: self._picked(c)).pack(fill="x", pady=3)
        self.root.after(100, self._poll)

    def _picked(self, choice):
        self.answer = choice
        for child in self.box.winfo_children():
            child.destroy()
        self.text.config(text="受け付けました。次へ進みます…")


def finish(result: dict, args):
    runs = PRIVATE / "runs"
    runs.mkdir(parents=True, exist_ok=True)
    out = runs / f"{time.strftime('%m%d-%H%M%S')}_echo{'-listen' if args.listen else int(args.rate)}x{args.size}.result.json"
    out.write_text(json.dumps(result, indent=2), encoding="utf-8")
    for name, ph in result["phases"].items():
        if ph.get("heard"):
            print("  heard in", name, ":", ph["heard"], "| round trip", ph["echo_round_trip_ms"],
                  "| music delivered/s", ph["packets_delivered_per_s"], "| answered", ph["echo_answered"], "/", ph["echo_sent"])
    print("AVDTP signals from the earbud:", result["avdtp_from_headset"] or "none")
    print("saved", out.name, flush=True)
    os._exit(0)


async def run(args, ui: Window | None = None) -> dict:
    from bumble import a2dp, avdtp, l2cap
    from bumble.apps.player.player import a2dp_source_sdp_records, sbc_codec_capabilities
    from bumble.core import PhysicalTransport
    from bumble.device import Device, DeviceConfiguration
    from bumble.pairing import PairingConfig
    from bumble.transport import open_transport
    import bumble.transport.usb as usb_transport

    usb_transport.load_libusb = lambda: None                 # see ../a2dp-mic/tools/dual_link.py for why
    warnings.filterwarnings("ignore")
    loop = asyncio.get_running_loop()
    target = (PRIVATE / "target.txt").read_text().strip()
    result = {"config": {"rate": args.rate, "size": args.size, "seconds": args.seconds, "gain": args.gain,
                         "listen": ui is not None}, "phases": {}, "avdtp_from_headset": []}

    async def ask(text: str, choices, limit: float = 600) -> str:
        ui.ask(text, choices)
        waited = 0.0
        while ui.answer is None and waited < limit:
            await asyncio.sleep(0.1)
            waited += 0.1
        return ui.answer or "回答なし"

    if ui:
        await ask("イヤホンを両耳に着けてください。\n\n「開始」を押すと、小さなビープ音が左右交互に鳴ります（最初はごく小さく、6秒かけて大きくなります）。"
                  "\n\n音量が大きすぎる、または不快なときは、下の赤い「停止」を押してください。すぐに止まります。", ["開始"], limit=3600)
        if ui.answer is None:
            print("nobody pressed Start within an hour; nothing was played", flush=True)
            os._exit(2)
        ui.ask("イヤホンにつないでいます…", [])

    async with await open_transport(args.transport) as (hci_source, hci_sink):
        cfg = DeviceConfiguration()
        cfg.name, cfg.keystore = "dual-link-lab", "JsonKeyStore"
        cfg.classic_enabled, cfg.le_enabled = True, False
        cfg.classic_sc_enabled = cfg.classic_smp_enabled = False
        device = Device.from_config_with_hci(cfg, hci_source, hci_sink)
        device.sdp_service_records = a2dp_source_sdp_records()
        device.pairing_config_factory = lambda connection: PairingConfig(mitm=False)
        await device.power_on()

        # The controller reports each packet it has got across to the earbud, in the order it was given them.
        # Keeping our own list in the same order tells us when each echo request actually left: that splits
        # the round trip into "waiting to go out" (our side) and "coming back" (earbud's side plus the air).
        from collections import deque
        queue = device.host.acl_packet_queue
        result["controller"] = {"acl_packet_bytes": queue.max_packet_size, "acl_packets_buffered": queue.max_in_flight}
        delivered, in_flight, tag, went_out = {"n": 0}, deque(), {"seq": None}, {}
        original_done = device.host.on_hci_number_of_completed_packets_event
        original_pdu = device.host.send_l2cap_pdu

        def send_l2cap_pdu(handle, cid, pdu):
            pieces = -(-(len(pdu) + 4) // queue.max_packet_size)
            for i in range(pieces):
                in_flight.append((tag["seq"] if i == pieces - 1 else None, loop.time()))
            return original_pdu(handle, cid, pdu)
        device.host.send_l2cap_pdu = send_l2cap_pdu

        def on_done(event):
            now = loop.time()
            for _ in range(sum(event.num_completed_packets)):
                delivered["n"] += 1
                if in_flight:
                    seq, sent_at = in_flight.popleft()
                    if seq is not None:
                        went_out[seq] = (now - sent_at) * 1000
            return original_done(event)
        device.host.on_hci_number_of_completed_packets_event = on_done

        print("connecting to the earbud ...", flush=True)
        connection = await device.connect(target, transport=PhysicalTransport.BR_EDR, timeout=20)
        alive = {"up": True}
        connection.on("disconnection", lambda reason: alive.update(up=False, reason=reason))
        await connection.authenticate()
        await connection.encrypt()
        print("link up and encrypted", flush=True)

        # ---- echo machinery: the payload carries our own sequence number and send time
        manager = device.l2cap_channel_manager
        pending, rtts, outs, backs, echo = {}, [], [], [], {"sent": 0, "answered": 0, "seq": 0}
        original_echo = manager.on_l2cap_echo_response

        def on_echo(conn, cid, response):
            if len(response.data) >= 4:
                (seq,) = struct.unpack_from("<I", response.data)
                sent_at = pending.pop(seq, None)
                if sent_at is not None:
                    echo["answered"] += 1
                    rtt = (loop.time() - sent_at) * 1000
                    rtts.append(rtt)
                    out = went_out.pop(seq, None)
                    if out is not None:
                        outs.append(out)
                        backs.append(rtt - out)
            return original_echo(conn, cid, response)
        manager.on_l2cap_echo_response = on_echo

        async def pinger(rate: float):
            step, due = 1 / rate, loop.time()
            while True:
                while loop.time() >= due:
                    seq = echo["seq"]
                    echo["seq"] += 1
                    data = struct.pack("<I", seq) + bytes(max(0, args.size - 4))
                    pending[seq] = loop.time()
                    tag["seq"] = seq
                    manager.send_control_frame(connection, l2cap.L2CAP_SIGNALING_CID,
                                               l2cap.L2CAP_Echo_Request(identifier=manager.next_identifier(connection), data=data))
                    tag["seq"] = None
                    echo["sent"] += 1
                    due += step
                await asyncio.sleep(max(0.0, due - loop.time()))

        media = {"written": 0}

        async def phase(name: str, with_echo: bool, rate: float = 0, question: str = ""):
            rtts.clear(), outs.clear(), backs.clear(), pending.clear()
            start = {"t": loop.time(), "written": media["written"], "delivered": delivered["n"],
                     "sent": echo["sent"], "answered": echo["answered"]}
            task = asyncio.create_task(pinger(rate or args.rate)) if with_echo else None
            heard = None
            if ui and question:                              # the condition keeps running until the wearer answers
                ui.ask("聞いてください…", [])
                await asyncio.sleep(4.0)                     # let them hear it first
                heard = await ask(question, CHOICES, limit=90)
            else:
                await asyncio.sleep(args.seconds)
            if task:
                task.cancel()
                await asyncio.sleep(0.5)                     # let the last answers come home
            span = loop.time() - start["t"]                 # the real span, including the wait for late answers
            sent, answered = echo["sent"] - start["sent"], echo["answered"] - start["answered"]
            result["phases"][name] = {
                "music_packets_written_per_s": round((media["written"] - start["written"]) / span, 1),
                "packets_delivered_per_s": round((delivered["n"] - start["delivered"]) / (loop.time() - start["t"]), 1),
                "echo_sent": sent, "echo_answered": answered,
                "echo_lost_percent": round(100 * (sent - answered) / sent, 2) if sent else None,
                "echo_round_trip_ms": summary(list(rtts)), "of_which_waiting_to_leave_ms": summary(list(outs)),
                "of_which_coming_back_ms": summary(list(backs)), "link_still_up": alive["up"],
                "series_back_ms": [round(v, 1) for v in backs], "heard": heard,
                "echo_per_s": (rate or args.rate) if with_echo else 0}
            shown = {k: v for k, v in result["phases"][name].items() if k != "series_back_ms"}
            print(f"  {name:22} {json.dumps(shown)}", flush=True)

        if not ui:
            await phase("1 echo alone", True)

        version = await avdtp.find_avdtp_service_with_connection(connection)
        protocol = await avdtp.Protocol.connect(connection, version)
        original_message = protocol.on_message

        def on_message(label, message):
            name = type(message).__name__
            if not name.endswith(("Response", "Accept")):
                result["avdtp_from_headset"].append({"t": round(loop.time(), 2), "signal": name})
            return original_message(label, message)
        protocol.on_message = on_message
        await protocol.discover_remote_endpoints()
        sink = protocol.find_remote_sink_by_codec(avdtp.AVDTP_AUDIO_MEDIA_TYPE, a2dp.A2DP_SBC_CODEC_TYPE)
        stream_bytes = quiet_music(4.0, args.gain)
        caps = await sbc_codec_capabilities(Looper(stream_bytes).read)
        intro = quiet_music(6.0, args.gain, fade_in=True) if ui else b""
        pump = avdtp.MediaPacketPump(a2dp.SbcPacketSource(Looper(stream_bytes, intro).read, protocol.l2cap_channel.peer_mtu).packets)
        stream = await protocol.create_stream(protocol.add_source(caps, pump), sink)
        await stream.start()
        channel = stream.rtp_channel                         # exists only once the stream is open
        original_write = channel.write

        def write(data):
            media["written"] += 1
            return original_write(data)
        channel.write = write
        if ui:
            ui.ask("音が少しずつ大きくなります。そのままお待ちください…", [])
            await asyncio.sleep(7.0)
            q = "いまの聞こえ方に一番近いものを選んでください。"
            if args.blind:
                # The wearer is not told which condition is running, and the order is shuffled each run.
                import random
                order = [0, 25, 50] * args.blind
                random.shuffle(order)
                result["config"]["blind_order"] = order
                for k, rate in enumerate(order, 1):
                    await phase(f"trial {k:02d} echo {rate}/s", rate > 0, rate, f"【{k}/{len(order)}】" + q)
            else:
                await phase("2 music alone", False, question="【1/4】" + q)
                await phase("3 music + echo 25/s", True, 25, "【2/4】" + q)
                await phase("4 music + echo 50/s", True, 50, "【3/4】" + q)
                await phase("5 music alone again", False, question="【4/4】" + q)
            ui.ask("終わりました。ありがとうございました。この窓は自動で閉じます。", [])
        else:
            await asyncio.sleep(1.5)                         # let the earbud's own buffering settle
            await phase("2 music alone", False)
            await phase("3 music + echo", True)
            await phase("4 music alone again", False)
        await stream.stop()
        await asyncio.sleep(0.3)
        finish(result, args)                                 # never returns: closing the USB transport hangs on Windows


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--transport", default="usb:0BDA:C820+sco=0")
    ap.add_argument("--rate", type=float, default=50, help="echo requests per second")
    ap.add_argument("--size", type=int, default=40, help="bytes the earbud must send back each time")
    ap.add_argument("--seconds", type=float, default=8)
    ap.add_argument("--gain", type=float, default=0.05, help="test tone level, fraction of full scale")
    ap.add_argument("--listen", action="store_true", help="ask the wearer what they hear, in a window")
    ap.add_argument("--blind", type=int, default=0, metavar="N",
                    help="with --listen: N rounds of {no echo, 25/s, 50/s} in shuffled order, condition not shown")
    args = ap.parse_args()
    if args.gain > 0.2:
        sys.exit("gain above 0.2 refused: this plays into someone's ears")
    if args.rate > 50:
        sys.exit("rate above 50 refused: at 100 a second the earbud stopped answering and dropped the link")
    def work(ui=None):
        try:
            asyncio.run(run(args, ui) if ui else asyncio.wait_for(run(args), 60 + 5 * args.seconds))
        except BaseException as error:
            import traceback
            traceback.print_exc()
            print("FAILED:", repr(error), flush=True)
        os._exit(1)

    if args.listen:
        import threading
        ui = Window()
        threading.Thread(target=work, args=(ui,), daemon=True).start()
        ui.root.mainloop()
    else:
        work()


if __name__ == "__main__":
    main()
