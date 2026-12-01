"""Overtooth Duplex in simulation: music down over A2DP and microphone up over OTD on ONE virtual ACL link.

Two complete Bluetooth stacks (Bumble hosts on Bumble's virtual controllers) talk over an in-process
link. The "phone" is a standard A2DP source plus an OTD client; the "earbud" is a standard A2DP sink
plus an OTD server. Nothing here touches a radio or a real device.

What a run checks
  1. the earbud receives the SBC stream and left/right are still separate after decoding
  2. the phone receives the microphone, in order, and it matches what the earbud captured
  3. both streams were flowing during the same seconds
  4. neither host ever sent a synchronous-connection (SCO/eSCO) command

What a run cannot tell you: anything about air time, radio loss, or how a real earbud's audio path
reacts. The virtual link delivers every packet instantly and never loses one, so radio trouble is
imitated by `--stall` (see Radio below). Timing figures are those of the Python scheduler.

    python sim_duplex.py                       one run, L2CAP transport
    python sim_duplex.py --transport rfcomm    the variant an unrooted phone app can open
    python sim_duplex.py --matrix              transports x impairment x jitter-buffer depth
"""
from __future__ import annotations

import argparse, asyncio, io, json, random, struct, sys, time, warnings
from collections import deque
from pathlib import Path

import numpy as np

import overtooth_duplex as otd

HERE = Path(__file__).resolve().parent
SR_MEDIA = 44100
OTD_UUID = "0f7e0001-4f54-4455-504c-455800000000"
PHONE_ADDR, EARBUD_ADDR = ":".join(("F0", "F1", "F2", "F3", "F4", "F5")), ":".join(("E0", "E1", "E2", "E3", "E4", "E5"))


# ----------------------------------------------------------------------------- test signals
def music_pcm(seconds: float) -> np.ndarray:
    """Left ear: 660 Hz beeps on the second. Right ear: 880 Hz beeps on the half second. Never both."""
    t = np.arange(int(SR_MEDIA * seconds)) / SR_MEDIA
    out = np.zeros((len(t), 2), np.float32)
    tt = t % 1.0
    for ch, (t0, f) in enumerate(((0.0, 660.0), (0.5, 880.0))):
        x = tt - t0
        env = np.clip(np.minimum(x, 0.18 - x) / 0.012, 0, 1)
        out[:, ch] = 0.2 * env * np.sin(2 * np.pi * f * x)
    return (out * 32767).astype(np.int16)


def sbc_stream(seconds: float) -> bytes:
    import av
    pcm, buf = music_pcm(seconds), io.BytesIO()
    c = av.open(buf, "w", format="sbc")
    st = c.add_stream("sbc", rate=SR_MEDIA)
    st.codec_context.layout, st.codec_context.format, st.codec_context.bit_rate = "stereo", "s16", 328000
    n = st.codec_context.frame_size or 128
    for pos in range(0, len(pcm) - n + 1, n):
        f = av.AudioFrame.from_ndarray(np.ascontiguousarray(pcm[pos:pos + n].reshape(1, -1)), format="s16", layout="stereo")
        f.sample_rate, f.pts = SR_MEDIA, pos
        for p in st.encode(f):
            c.mux(p)
    for p in st.encode(None):
        c.mux(p)
    c.close()
    return buf.getvalue()


def sbc_decode(data: bytes) -> np.ndarray:
    import av
    out = []
    with av.open(io.BytesIO(data), "r", format="sbc") as c:
        for frame in c.decode(audio=0):
            a = frame.to_ndarray()
            out.append(a.reshape(-1, 2) if a.shape[0] == 1 else a.T)      # packed or planar
    return np.concatenate(out) if out else np.zeros((0, 2), np.int16)


def voice_pcm(rate: int, seconds: float, seed=7) -> np.ndarray:
    """Speech-shaped test signal: syllable-length bursts of a harmonic tone whose pitch wanders."""
    rng = np.random.default_rng(seed)
    n = int(rate * seconds)
    out, pos = np.zeros(n, np.float32), int(0.1 * rate)
    while pos < n:
        length = int(rng.uniform(0.09, 0.28) * rate)
        seg = np.arange(min(length, n - pos)) / rate
        f0 = rng.uniform(110, 230) * (1 + 0.15 * seg / max(seg[-1], 1e-3))
        phase = 2 * np.pi * np.cumsum(f0) / rate
        tone = sum(np.sin(k * phase) / k for k in range(1, 9))
        env = np.sin(np.pi * np.arange(len(seg)) / len(seg)) ** 0.6
        out[pos:pos + len(seg)] = 0.22 * env * tone
        pos += length + int(rng.uniform(0.03, 0.16) * rate)
    return (np.clip(out, -1, 1) * 32767).astype(np.int16)


def tone_db(x: np.ndarray, freq: float, rate: int) -> float:
    w = np.exp(-2j * np.pi * freq * np.arange(len(x)) / rate)
    return 20 * np.log10(abs(np.dot(x.astype(np.float64), w)) / max(len(x), 1) + 1e-9)


def match(sent: np.ndarray, got: np.ndarray, rate: int) -> dict:
    """Find where `got` sits inside `sent` and how alike they are (loudness contour, 10 ms steps)."""
    hop = rate // 100
    env = lambda x: np.sqrt(np.mean(x[:len(x) // hop * hop].astype(np.float64).reshape(-1, hop) ** 2, axis=1))
    a, b = env(sent), env(got)
    if len(b) < 50:
        return {"contour_r": 0.0, "offset_ms": None}
    best = (-1.0, 0)
    for lag in range(0, max(1, len(a) - len(b) + 1)):
        seg = a[lag:lag + len(b)]
        if seg.std() > 0 and b.std() > 0:
            r = float(np.corrcoef(seg, b)[0, 1])
            if r > best[0]:
                best = (r, lag)
    return {"contour_r": round(best[0], 3), "offset_ms": best[1] * 10}


# ----------------------------------------------------------------------------- transport glue
class Looper:
    def __init__(self, data: bytes):
        self.data, self.pos = data, 0

    async def read(self, n: int) -> bytes:
        out = b""
        while len(out) < n:
            take = self.data[self.pos:self.pos + n - len(out)]
            out += take
            self.pos = (self.pos + len(take)) % len(self.data)
        return out


class Pipe:
    """One OTD packet in, one OTD packet out, over either transport.

    L2CAP keeps packet boundaries by itself. RFCOMM is a byte stream, so each packet gets a
    2-byte length in front.
    """

    def __init__(self, channel, stream: bool):
        self.channel, self.stream, self.on_packet, self._rx = channel, stream, None, b""
        channel.sink = self._on_data

    def send(self, packet: otd.Packet):
        data = packet.to_bytes()
        if self.stream:
            self.channel.write(struct.pack("<H", len(data)) + data)
        else:
            self.channel.send_pdu(data)

    def _on_data(self, data: bytes):
        if not self.stream:
            return self.on_packet and self.on_packet(otd.Packet.from_bytes(data))
        self._rx += data
        while len(self._rx) >= 2:
            (n,) = struct.unpack_from("<H", self._rx)
            if len(self._rx) < 2 + n:
                break
            body, self._rx = self._rx[2:2 + n], self._rx[2 + n:]
            if self.on_packet:
                self.on_packet(otd.Packet.from_bytes(body))


class Radio:
    """Stand-in for a busy radio between the earbud's encoder and the link.

    A real ACL link does not lose data, it delays it: a packet that fails is resent until it gets
    through, and everything behind it waits. So trouble is modelled as stalls. With probability
    `p` per packet the link is blocked for `stall_ms`; packets queue meanwhile. A microphone has no
    use for old audio, so when more than `limit` packets wait, the oldest is thrown away.
    """

    def __init__(self, pipe: Pipe, p=0.0, stall_ms=0, limit=6, seed=1):
        self.pipe, self.p, self.stall, self.limit = pipe, p, stall_ms / 1000, limit
        self.queue, self.rng, self.dropped, self.stalls, self.sent = deque(), random.Random(seed), 0, 0, 0
        self.wake = asyncio.Event()
        self.task = asyncio.create_task(self._run())

    def send(self, packet: otd.Packet):
        self.queue.append(packet)
        while len(self.queue) > self.limit:
            self.queue.popleft()
            self.dropped += 1
        self.wake.set()

    async def _run(self):
        while True:
            await self.wake.wait()
            self.wake.clear()
            while self.queue:
                if self.p and self.rng.random() < self.p:
                    self.stalls += 1
                    await asyncio.sleep(self.stall)
                    if not self.queue:
                        break
                self.pipe.send(self.queue.popleft())
                self.sent += 1


def watch_hci(device, seen: list):
    """Record every HCI command this host sends to its controller."""
    from bumble import hci
    original = device.host.send_hci_packet

    def send(packet):
        if isinstance(packet, hci.HCI_Command):
            seen.append(packet.name)
        return original(packet)

    device.host.send_hci_packet = send


# ----------------------------------------------------------------------------- one run
async def run(transport="l2cap", depth=2, stall=(0.0, 0), frame_ms=10, bitrate=24000,
              seconds=5.0, quiet=False) -> dict:
    from bumble import a2dp, avdtp, core, hci, l2cap, rfcomm, sdp
    from bumble.controller import Controller
    from bumble.device import Device
    from bumble.link import LocalLink
    from bumble.transport.common import AsyncPipeSink
    from bumble.apps.player.player import a2dp_source_sdp_records, sbc_codec_capabilities

    say = (lambda *a: None) if quiet else (lambda *a: print(*a, flush=True))
    loop = asyncio.get_running_loop()
    link = LocalLink()
    commands = {"phone": [], "earbud": []}

    def make(name, addr):
        address = hci.Address(addr, hci.Address.PUBLIC_DEVICE_ADDRESS)
        controller = Controller(name + "-ctl", link=link, public_address=address)
        device = Device.with_hci(name, address, controller, AsyncPipeSink(controller))
        device.classic_enabled = True
        watch_hci(device, commands[name])
        return device, controller

    phone, phone_ctl = make("phone", PHONE_ADDR)
    earbud, earbud_ctl = make("earbud", EARBUD_ADDR)

    # ------------------------------------------------------------------ earbud: A2DP sink
    sink_state = {"packets": 0, "bytes": 0, "first": None, "last": None, "sbc": bytearray()}
    sink_caps = avdtp.MediaCodecCapabilities(
        media_type=avdtp.AVDTP_AUDIO_MEDIA_TYPE, media_codec_type=a2dp.A2DP_SBC_CODEC_TYPE,
        media_codec_information=a2dp.SbcMediaCodecInformation(
            sampling_frequency=a2dp.SbcMediaCodecInformation.SamplingFrequency.SF_44100
            | a2dp.SbcMediaCodecInformation.SamplingFrequency.SF_48000,
            channel_mode=a2dp.SbcMediaCodecInformation.ChannelMode.STEREO
            | a2dp.SbcMediaCodecInformation.ChannelMode.JOINT_STEREO,
            block_length=a2dp.SbcMediaCodecInformation.BlockLength.BL_16,
            subbands=a2dp.SbcMediaCodecInformation.Subbands.S_8,
            allocation_method=a2dp.SbcMediaCodecInformation.AllocationMethod.LOUDNESS
            | a2dp.SbcMediaCodecInformation.AllocationMethod.SNR,
            minimum_bitpool_value=2, maximum_bitpool_value=53))

    def on_rtp(packet):
        now = loop.time()
        sink_state["first"] = sink_state["first"] or now
        sink_state["last"] = now
        sink_state["packets"] += 1
        sink_state["bytes"] += len(packet.payload)
        sink_state["sbc"] += packet.payload[1:]                 # first byte: number of SBC frames

    def on_avdtp(protocol):
        protocol.add_sink(sink_caps).on(avdtp.LocalSink.EVENT_RTP_PACKET, on_rtp)

    avdtp.Listener.for_device(earbud).on(avdtp.Listener.EVENT_CONNECTION, on_avdtp)

    # ------------------------------------------------------------------ earbud: OTD server
    codec_tx = otd.OpusUplink(16000, frame_ms, bitrate)
    mic = voice_pcm(codec_tx.sample_rate, seconds + 1.0)
    ear = {"radio": None, "task": None, "captured": {}, "frames": 0, "wire_bytes": 0}

    async def microphone(radio: Radio):
        """Capture clock: one frame is due every frame_ms; if the scheduler is late, catch up."""
        step, n, seq, pos = frame_ms / 1000, codec_tx.frame_samples, 0, 0
        due = loop.time() + step
        while pos + n <= len(mic):
            while loop.time() >= due and pos + n <= len(mic):
                for frame in codec_tx.encode(mic[pos:pos + n]):
                    packet = otd.Packet(otd.AUDIO, otd.FLAG_RESET if seq == 0 else 0, seq, pos, frame)
                    ear["captured"][seq] = due
                    ear["wire_bytes"] += len(packet.to_bytes())
                    radio.send(packet)
                    seq += 1
                pos += n
                due += step
            await asyncio.sleep(max(0.0, due - loop.time()))
        ear["frames"] = seq

    def serve(pipe: Pipe):
        def on_packet(packet: otd.Packet):
            if packet.type == otd.START and ear["task"] is None:
                ear["radio"] = Radio(pipe, stall[0], stall[1])
                ear["task"] = asyncio.create_task(microphone(ear["radio"]))
            elif packet.type == otd.STOP and ear["task"]:
                ear["task"].cancel()
            elif packet.type == otd.HELLO:
                pipe.send(otd.Packet.control(otd.HELLO, v=otd.VERSION, codecs=[codec_tx.describe()]))
        pipe.on_packet = on_packet

    record = [
        sdp.ServiceAttribute(sdp.SDP_SERVICE_RECORD_HANDLE_ATTRIBUTE_ID, sdp.DataElement.unsigned_integer_32(0x00010002)),
        sdp.ServiceAttribute(sdp.SDP_BROWSE_GROUP_LIST_ATTRIBUTE_ID,
                             sdp.DataElement.sequence([sdp.DataElement.uuid(sdp.SDP_PUBLIC_BROWSE_ROOT)])),
        sdp.ServiceAttribute(sdp.SDP_SERVICE_CLASS_ID_LIST_ATTRIBUTE_ID,
                             sdp.DataElement.sequence([sdp.DataElement.uuid(core.UUID(OTD_UUID))])),
    ]
    if transport == "rfcomm":
        channel_number = rfcomm.Server(earbud).listen(lambda dlc: serve(Pipe(dlc, stream=True)))
        descriptor = [sdp.DataElement.sequence([sdp.DataElement.uuid(core.BT_L2CAP_PROTOCOL_ID)]),
                      sdp.DataElement.sequence([sdp.DataElement.uuid(core.BT_RFCOMM_PROTOCOL_ID),
                                                sdp.DataElement.unsigned_integer_8(channel_number)])]
    else:
        earbud.create_l2cap_server(spec=l2cap.ClassicChannelSpec(psm=otd.PSM), handler=lambda ch: serve(Pipe(ch, stream=False)))
        descriptor = [sdp.DataElement.sequence([sdp.DataElement.uuid(core.BT_L2CAP_PROTOCOL_ID),
                                                sdp.DataElement.unsigned_integer_16(otd.PSM)])]
    record.append(sdp.ServiceAttribute(sdp.SDP_PROTOCOL_DESCRIPTOR_LIST_ATTRIBUTE_ID, sdp.DataElement.sequence(descriptor)))
    earbud.sdp_service_records = {0x00010001: a2dp.make_audio_sink_service_sdp_records(0x00010001), 0x00010002: record}
    phone.sdp_service_records = a2dp_source_sdp_records()

    # ------------------------------------------------------------------ connect
    await earbud.power_on()
    await phone.power_on()
    await earbud.set_discoverable(True)
    await earbud.set_connectable(True)
    connection = await phone.connect(EARBUD_ADDR, transport=core.PhysicalTransport.BR_EDR)
    say(f"[{transport}] ACL link up")

    # ------------------------------------------------------------------ phone: A2DP source
    media = sbc_stream(4.0)
    version = await avdtp.find_avdtp_service_with_connection(connection)
    protocol = await avdtp.Protocol.connect(connection, version)
    await protocol.discover_remote_endpoints()
    remote_sink = protocol.find_remote_sink_by_codec(avdtp.AVDTP_AUDIO_MEDIA_TYPE, a2dp.A2DP_SBC_CODEC_TYPE)
    looper = Looper(media)
    caps = await sbc_codec_capabilities(Looper(media).read)
    pump = avdtp.MediaPacketPump(a2dp.SbcPacketSource(looper.read, protocol.l2cap_channel.peer_mtu).packets)
    stream = await protocol.create_stream(protocol.add_source(caps, pump), remote_sink)
    await stream.start()
    t_music = loop.time()
    say("music streaming (A2DP, SBC 44.1 kHz stereo)")
    await asyncio.sleep(1.0)

    # ------------------------------------------------------------------ phone: OTD client
    async with sdp.Client(connection) as client:
        found = await client.search_attributes(uuids=[core.UUID(OTD_UUID)],
                                               attribute_ids=[sdp.SDP_PROTOCOL_DESCRIPTOR_LIST_ATTRIBUTE_ID])
    layers = found[0][0].value.value
    if len(layers) > 1:
        dlc = await (await rfcomm.Client(connection).start()).open_dlc(layers[1].value[1].value)
        pipe, where = Pipe(dlc, stream=True), f"RFCOMM channel {layers[1].value[1].value}"
    else:
        psm = layers[0].value[1].value
        pipe, where = Pipe(await connection.create_l2cap_channel(spec=l2cap.ClassicChannelSpec(psm=psm)), stream=False), f"L2CAP PSM 0x{psm:04X}"
    say(f"found the microphone service by SDP: {where}")

    codec_rx = otd.OpusUplink(16000, frame_ms, bitrate)
    jitter = otd.JitterBuffer(depth)
    rx = {"hello": None, "first": None, "last": None, "played": [], "latency": [], "pcm": [], "gaps": 0, "arrival": []}
    hello = asyncio.Event()

    def on_packet(packet: otd.Packet):
        if packet.type == otd.HELLO:
            rx["hello"] = packet.json()
            hello.set()
        elif packet.type == otd.AUDIO:
            now = loop.time()
            rx["first"] = rx["first"] or now
            rx["last"] = now
            rx["arrival"].append(now)
            jitter.push(packet.sequence, packet.payload)

    pipe.on_packet = on_packet
    pipe.send(otd.Packet.control(otd.HELLO, v=otd.VERSION))
    await asyncio.wait_for(hello.wait(), 5)
    pipe.send(otd.Packet.control(otd.START, **rx["hello"]["codecs"][0]))
    say("microphone requested:", rx["hello"]["codecs"][0])

    async def playout():
        """Playout clock: once the buffer has filled, take exactly one frame every frame_ms."""
        step = frame_ms / 1000
        while not jitter.ready():
            await asyncio.sleep(0.002)
        due = loop.time()
        while True:
            while loop.time() >= due:
                if rx["gaps"] and not jitter.frames:            # told the earbud to stop and played all it sent
                    return
                seq = jitter.next
                frame = jitter.pop()
                if frame is not None and seq in ear["captured"]:
                    rx["latency"].append(due - ear["captured"][seq])
                rx["pcm"].append(codec_rx.decode(frame)[:codec_rx.frame_samples])
                due += step
            await asyncio.sleep(max(0.0, due - loop.time()))

    player = asyncio.create_task(playout())
    await asyncio.sleep(seconds)
    pipe.send(otd.Packet(otd.STOP))
    rx["gaps"] = 1
    await asyncio.sleep(0.3)
    player.cancel()
    t_mic_end = loop.time()
    await asyncio.sleep(1.0)                                    # music keeps going after the microphone stops
    await stream.stop()
    await asyncio.sleep(0.2)

    # ------------------------------------------------------------------ verdicts
    music = sbc_decode(bytes(sink_state["sbc"]))
    left, right = music[:, 0], music[:, 1]
    separation = {"left_660": tone_db(left, 660, SR_MEDIA), "left_880": tone_db(left, 880, SR_MEDIA),
                  "right_880": tone_db(right, 880, SR_MEDIA), "right_660": tone_db(right, 660, SR_MEDIA)}
    got = np.concatenate(rx["pcm"]) if rx["pcm"] else np.zeros(0, np.int16)
    alike = match(mic, got, 16000)
    lat = np.array(rx["latency"]) * 1000 if rx["latency"] else np.array([0.0])
    gaps = np.diff(rx["arrival"]) * 1000 if len(rx["arrival"]) > 1 else np.array([0.0])
    sent = max(ear["radio"].sent, 1)
    played = len(rx["pcm"])
    sync = [c for who in commands.values() for c in who if "SYNCHRONOUS" in c or "SCO" in c]
    result = {
        "transport": transport, "jitter_depth_frames": depth, "stall": {"p": stall[0], "ms": stall[1]},
        "codec": codec_tx.describe(),
        "music": {"rtp_packets": sink_state["packets"], "seconds_decoded": round(len(music) / SR_MEDIA, 2),
                  "kbit_s": round(sink_state["bytes"] * 8 / max(sink_state["last"] - sink_state["first"], 1e-3) / 1000, 1),
                  "left_minus_crosstalk_db": round(separation["left_660"] - separation["left_880"], 1),
                  "right_minus_crosstalk_db": round(separation["right_880"] - separation["right_660"], 1)},
        "mic": {"frames_captured": len(ear["captured"]), "frames_sent": ear["radio"].sent,
                "dropped_at_earbud": ear["radio"].dropped, "stalls": ear["radio"].stalls,
                "frames_received": jitter.received, "frames_played": played,
                "concealed": jitter.lost, "arrived_too_late": jitter.late,
                "concealed_percent": round(100 * jitter.lost / max(played, 1), 2),
                "wire_kbit_s": round(ear["wire_bytes"] * 8 / max(len(ear["captured"]), 1) / frame_ms, 1),
                "arrival_gap_ms_p50_p95_max": [round(float(np.percentile(gaps, q)), 1) for q in (50, 95, 100)],
                "latency_ms_p50_p95_max": [round(float(np.percentile(lat, q)), 1) for q in (50, 95, 100)],
                **alike},
        "overlap_seconds": round(min(sink_state["last"], rx["last"] or 0) - max(sink_state["first"], rx["first"] or 1e9), 2),
        "music_before_mic_s": round((rx["first"] or 0) - t_music, 2),
        "music_after_mic_s": round(sink_state["last"] - t_mic_end, 2),
        "sync_link_commands": sync, "sco_links_in_controllers": len(phone_ctl.sco_links) + len(earbud_ctl.sco_links),
        "hci_commands_sent": {k: len(v) for k, v in commands.items()},
    }
    checks = {
        "music arrived and left/right stayed separate":
            result["music"]["rtp_packets"] > 100 and min(result["music"]["left_minus_crosstalk_db"], result["music"]["right_minus_crosstalk_db"]) > 20,
        "microphone arrived and matches the source": played > 0.8 * seconds * 1000 / frame_ms and alike["contour_r"] > 0.9,
        "both flowed at the same time": result["overlap_seconds"] > 0.8 * seconds and result["music_after_mic_s"] > 0.5,
        "no synchronous link was ever requested": not sync and result["sco_links_in_controllers"] == 0,
    }
    checks = {k: bool(v) for k, v in checks.items()}
    result["checks"], result["pass"] = checks, all(checks.values())
    return result


def one_line(r: dict) -> str:
    m = r["mic"]
    return (f"{r['transport']:6} depth {r['jitter_depth_frames']}  stall {r['stall']['p']:.2f}x{r['stall']['ms']:>3}ms | "
            f"music {r['music']['rtp_packets']:4} pkts sep {r['music']['left_minus_crosstalk_db']:.0f}/{r['music']['right_minus_crosstalk_db']:.0f} dB | "
            f"mic played {m['frames_played']:4} concealed {m['concealed_percent']:5.2f}% dropped {m['dropped_at_earbud']:3} "
            f"latency p50 {m['latency_ms_p50_p95_max'][0]:5.1f} p95 {m['latency_ms_p50_p95_max'][1]:5.1f} ms  r={m['contour_r']:.3f} | "
            f"{'PASS' if r['pass'] else 'FAIL'}")


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--transport", choices=("l2cap", "rfcomm"), default="l2cap")
    ap.add_argument("--depth", type=int, default=2, help="jitter buffer depth in frames")
    ap.add_argument("--stall", default="0,0", help="P,MS: each packet has probability P of blocking the link for MS ms")
    ap.add_argument("--frame-ms", type=int, default=10, choices=(10, 20))
    ap.add_argument("--bitrate", type=int, default=24000)
    ap.add_argument("--seconds", type=float, default=5.0)
    ap.add_argument("--matrix", action="store_true")
    ap.add_argument("--save", help="write results as JSON to this path")
    args = ap.parse_args()
    warnings.filterwarnings("ignore")
    p, ms = args.stall.split(",")
    results = []
    if args.matrix:
        for transport in ("l2cap", "rfcomm"):
            for stall in ((0.0, 0), (0.01, 40), (0.01, 120)):
                for depth in (1, 2, 4, 8):
                    r = asyncio.run(run(transport, depth, stall, args.frame_ms, args.bitrate, args.seconds, quiet=True))
                    results.append(r)
                    print(one_line(r), flush=True)
    else:
        r = asyncio.run(run(args.transport, args.depth, (float(p), int(ms)), args.frame_ms, args.bitrate, args.seconds))
        results.append(r)
        print(json.dumps(r, indent=2, ensure_ascii=False))
        print(one_line(r))
    if args.save:
        Path(args.save).write_text(json.dumps(results, indent=2, ensure_ascii=False), encoding="utf-8")
    sys.stdout.flush()
    import os
    os._exit(0 if all(r["pass"] for r in results) else 1)


if __name__ == "__main__":
    main()
