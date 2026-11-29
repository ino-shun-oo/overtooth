"""Policy-free host experiment: A2DP streaming and an (e)SCO link to the same headset at once.

Windows and Android both stop A2DP themselves when the headset microphone is opened, so neither can
tell us what the headset would do if the host simply kept going. This program is a host with no such
policy. Using Google's Bumble stack directly on a USB Bluetooth controller it

  1. connects to the headset, authenticates and encrypts,
  2. opens an A2DP stream carrying beeps that alternate between the left and the right ear,
  3. opens the Hands-Free service and an SCO/eSCO link, in the order asked for,
  4. keeps sending A2DP media the whole time and records everything the headset does about it.

Milestone = all four of: media packets still being delivered while SCO is up, SCO link established,
stereo actually heard (asked of the wearer), microphone audio actually received (measured).

STATUS: written against Bumble 0.0.236. See ../results/2026-11-29-policy-free-host.md
for hardware results and limits. The --selftest option exercises the synthetic signal path.

Usage:
  python dual_link.py --selftest
  python dual_link.py --pair                              # headset in pairing mode
  python dual_link.py --only a2dp                         # control: music alone (are the beeps heard, left/right?)
  python dual_link.py --only sco                          # control: voice link alone (does mic audio arrive?)
  python dual_link.py --order a2dp-first --codec cvsd --call none
  python dual_link.py --order sco-first  --codec msbc --call vr

The headset address is read from <project>/private/a2dp-mic/target.txt (one line, never published).
"""
from __future__ import annotations

import argparse, asyncio, io, json, struct, sys, time, wave
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
PROJECT = HERE.parents[2]                      # tools -> a2dp-mic -> research -> project root
# Everything captured from real devices (address, keys, recordings, raw run logs) lives outside the
# research tree, in a folder that is never published.
PRIVATE = PROJECT / "private" / "a2dp-mic"
RUNS = PRIVATE / "runs"
SR_MEDIA = 44100


# ----------------------------------------------------------------------------- test signal
SIGNAL = "beeps"          # set from --signal; both signals repeat exactly every second


def programme(rate: int, seconds: float) -> np.ndarray:
    """The test programme as float stereo, shape (n, 2), at any sample rate.

    beeps: left ear 660 Hz at t=0, right ear 880 Hz at t=0.5 s (tells stereo from mono).
    tones: left ear 440 Hz and right ear 554 Hz, both continuous (makes every dropout obvious).
    """
    t = np.arange(int(rate * seconds)) / rate
    out = np.zeros((len(t), 2))
    if SIGNAL == "tones":
        out[:, 0] = 0.12 * np.sin(2 * np.pi * 440.0 * t)
        out[:, 1] = 0.12 * np.sin(2 * np.pi * 554.0 * t)
        return out
    tt = t % 1.0
    for ch, (t0, f) in enumerate(((0.0, 660.0), (0.5, 880.0))):
        x = tt - t0
        env = np.clip(np.minimum(x, 0.18 - x) / 0.012, 0, 1)
        out[:, ch] = 0.2 * env * np.sin(2 * np.pi * f * x)
    return out


def beep_pcm(seconds: float) -> np.ndarray:
    """The programme at the media rate as int16, shape (n, 2)."""
    return (programme(SR_MEDIA, seconds) * 32767).astype(np.int16)


def fill_pcm(gain: float) -> np.ndarray:
    """One second of the programme as the voice link carries it: mono, 8 kHz, int16."""
    x = programme(8000, 1.0).sum(axis=1) * gain
    return (np.clip(x, -1, 1) * 32767).astype(np.int16)


def sbc_bytes(seconds: float = 4.0) -> bytes:
    """The beep pattern as a raw SBC stream (44.1 kHz stereo, about 328 kbit/s)."""
    import av
    pcm = beep_pcm(seconds)
    buf = io.BytesIO()
    c = av.open(buf, "w", format="sbc")
    st = c.add_stream("sbc", rate=SR_MEDIA)
    st.codec_context.layout = "stereo"
    st.codec_context.format = "s16"
    st.codec_context.bit_rate = 328000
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


class Looper:
    """Endless async reader over a whole number of SBC frames, as the packet source expects."""

    def __init__(self, data: bytes):
        self.data, self.pos, self.frames_read = data, 0, 0

    async def read(self, n: int) -> bytes:
        out = b""
        while len(out) < n:
            take = self.data[self.pos:self.pos + n - len(out)]
            out += take
            self.pos = (self.pos + len(take)) % len(self.data)
        return out


# ----------------------------------------------------------------------------- run log
class Log:
    def __init__(self, name: str):
        RUNS.mkdir(parents=True, exist_ok=True)
        self.path = RUNS / f"{time.strftime('%m%d-%H%M%S')}_{name}.jsonl"   # keep it short: Windows path limit
        self.f = open(self.path, "w", encoding="utf-8")
        self.t0 = time.time()
        self.phase = "setup"

    def __call__(self, kind: str, **kw):
        rec = {"t": round(time.time() - self.t0, 3), "phase": self.phase, "kind": kind, **kw}
        self.f.write(json.dumps(rec, ensure_ascii=False, default=str) + "\n")
        self.f.flush()
        print(f"{rec['t']:8.3f} [{self.phase}] {kind} " + " ".join(f"{k}={v}" for k, v in kw.items()), flush=True)


# ----------------------------------------------------------------------------- microphone analysis
def mic_report(raw: bytes, codec: str) -> dict:
    """What came up the voice link. CVSD arrives as 16-bit 8 kHz PCM (the controller decodes it)."""
    rep = {"bytes": len(raw), "codec": codec}
    if codec != "cvsd" or len(raw) < 1600:
        return rep                                   # mSBC frames are saved raw and decoded offline
    x = np.frombuffer(raw[: len(raw) // 2 * 2], np.int16).astype(np.float64) / 32768
    rep.update(seconds=round(len(x) / 8000, 2), rms_db=round(10 * np.log10((x ** 2).mean() + 1e-12), 1),
               peak=round(float(np.abs(x).max()), 3), nonzero_share=round(float((x != 0).mean()), 3))
    fr = x[: len(x) // 40 * 40].reshape(-1, 40)       # 5 ms frames
    e = 10 * np.log10((fr ** 2).mean(1) + 1e-12)
    hot = e > max(-45.0, np.median(e) + 20)
    rep["bursts"] = int(np.sum(hot[1:] & ~hot[:-1]))  # separate loud events: speech, coughs, teeth clicks
    return rep


def selftest():
    data = sbc_bytes(2.0)
    assert data[0] == 0x9C, "not an SBC stream"
    import bumble.a2dp as a2dp

    async def count():
        lp = Looper(data)
        n = 0
        async for _ in a2dp.SbcParser(lp.read).frames:
            n += 1
            if n == 1000:                             # more frames than the buffer holds: proves it loops cleanly
                return n
    assert asyncio.run(count()) == 1000
    pcm = beep_pcm(1.0).astype(float)
    both = int(((np.abs(pcm[:, 0]) > 30) & (np.abs(pcm[:, 1]) > 30)).sum())
    assert both == 0, "left and right overlap"
    click = np.zeros(8000 * 2, np.int16)
    click[4000:4080] = 9000
    click[6400:6480] = 9000
    rep = mic_report(click.tobytes(), "cvsd")
    assert rep["bursts"] == 2, rep
    print("selftest ok:", len(data), "bytes of SBC for 2 s; loops; left/right never overlap; mic report", rep)


# ----------------------------------------------------------------------------- the experiment
async def run(args, cue=None):
    from bumble import a2dp, avdtp, hci, hfp, rfcomm
    from bumble.apps.player.player import a2dp_source_sdp_records, sbc_codec_capabilities
    from bumble.core import PhysicalTransport
    from bumble.device import Device, DeviceConfiguration
    from bumble.pairing import PairingConfig
    from bumble.transport import open_transport
    import bumble.transport.usb as usb_transport

    # Bumble prefers the libusb build from the libusb_package wheel. On Windows with a WinUSB function
    # that spans two interfaces, that build refused to claim the voice interface (LIBUSB_ERROR_NOT_SUPPORTED),
    # while the build bundled with the libusb1 wheel accepted it. Keep the latter.
    usb_transport.load_libusb = lambda: None

    # Bumble marks its SCO path "experimental" and raises a Python warning for every single voice packet
    # (hundreds a second). Formatting them starves the event loop, so silence them.
    import warnings
    warnings.filterwarnings("ignore")

    # Reading voice packets crashed in two ways on Windows / Python 3.13 / WinUSB:
    #   - python-libusb1's iterISO builds a ctypes array type per packet inside the USB event thread, which
    #     killed the interpreter ("_PyThreadState_Attach: non-NULL old thread state");
    #   - with that replaced by a plain copy, some packets reported lengths that are not usable and the copy
    #     faulted ("access violation reading ...").
    # This replacement copies only packets whose status is good and whose length fits their slot, and counts the rest.
    import ctypes
    import usb1
    import usb1._libusb1 as libusb1_internals
    iso_stats = {"good": 0, "bad": 0}

    def safe_iter_iso(self):
        transfer_p = self._USBTransfer__transfer
        contents = transfer_p.contents
        base, total = contents.buffer, contents.length       # the buffer libusb was given, and its size
        packets = list(libusb1_internals.get_iso_packet_list(transfer_p))
        # Every slot was requested with the same size. Do not trust the per-packet `length` field on the way
        # back: on this stack some entries come back as garbage (around 2**32), which is what sent the original
        # code reading far outside the buffer.
        slot = total // len(packets) if packets else 0
        for index, packet in enumerate(packets):
            n = packet.actual_length
            if packet.status == 0 and base and 0 < n <= slot:
                iso_stats["good"] += 1
                yield 0, bytearray(ctypes.string_at(base + index * slot, n))
            else:
                if packet.status != 0 or n != 0:
                    iso_stats["bad"] += 1
                    if iso_stats["bad"] <= 3:
                        print(f"odd voice packet: status={packet.status} actual={n} slot={slot}", flush=True)
                yield 0, bytearray()                          # Bumble skips empty packets
    usb1.USBTransfer.iterISO = safe_iter_iso

    target = (PRIVATE / "target.txt").read_text().strip()
    tag = "p" + args.pulse.replace(",", "-") if args.pulse else ("only-" + args.only if args.only else args.order.replace("-first", "1st"))
    log = Log(f"{tag}_{args.codec}_{args.call}_{args.link}{'_up' if args.uplink_only else ''}")
    log("signal", signal=args.signal, fill=args.fill, fill_delay_ms=args.fill_delay_ms, fill_gain=args.fill_gain)
    log("config", order=args.order, codec=args.codec, call=args.call, link=args.link, uplink_only=args.uplink_only,
        pulse=args.pulse, only=args.only, transport=args.transport, seconds=args.seconds)
    media = sbc_bytes(4.0)
    result = {"avdtp_from_headset": [], "sco": None, "media": {}, "mic": None, "ear": None}

    async with await open_transport(args.transport) as (hci_source, hci_sink):
        cfg = DeviceConfiguration()
        cfg.name, cfg.keystore = "dual-link-lab", "JsonKeyStore"
        cfg.classic_enabled, cfg.le_enabled = True, False
        cfg.classic_sc_enabled = cfg.classic_smp_enabled = False
        device = Device.from_config_with_hci(cfg, hci_source, hci_sink)
        device.sdp_service_records = a2dp_source_sdp_records()
        device.pairing_config_factory = lambda connection: PairingConfig(mitm=False)
        await device.power_on()
        log("controller", address=str(device.public_address)[:8] + "…", manufacturer=getattr(device.host, "local_version", None))

        # every packet the controller says it has delivered, per link: the evidence that media is still flowing
        done = {}
        orig_done = device.host.on_hci_number_of_completed_packets_event

        def on_done(event):
            for h, n in zip(event.connection_handles, event.num_completed_packets):
                done[h] = done.get(h, 0) + n
            return orig_done(event)
        device.host.on_hci_number_of_completed_packets_event = on_done

        connection = await device.connect(target, transport=PhysicalTransport.BR_EDR)
        log("acl", handle=connection.handle)
        connection.on("disconnection", lambda reason: log("acl_disconnected", reason=reason))
        await connection.authenticate()
        await connection.encrypt()
        log("secured")
        if args.pair:
            log("paired", note="key stored; run again without --pair")
            return

        # ---- A2DP: discover, configure, but do not start yet
        version = await avdtp.find_avdtp_service_with_connection(connection)
        protocol = await avdtp.Protocol.connect(connection, version)
        orig_msg = protocol.on_message

        def on_message(transaction_label, message):          # every AVDTP signal the headset sends us
            name = type(message).__name__
            if not name.endswith(("Response", "Accept")):
                result["avdtp_from_headset"].append({"t": round(time.time() - log.t0, 3), "phase": log.phase, "signal": name})
                log("AVDTP_FROM_HEADSET", signal=name)
            return orig_msg(transaction_label, message)
        protocol.on_message = on_message

        endpoints = await protocol.discover_remote_endpoints()
        described = []
        for e in endpoints:
            item = {"seid": e.seid, "in_use": e.in_use, "media_type": e.media_type, "role": "sink" if e.tsep else "source"}
            try:
                item["capabilities"] = [str(c) for c in e.capabilities]
            except Exception as err:
                item["capabilities"] = repr(err)
            described.append(item)
        result["endpoints"] = described
        log("endpoints", list=described)
        sink = protocol.find_remote_sink_by_codec(avdtp.AVDTP_AUDIO_MEDIA_TYPE, a2dp.A2DP_SBC_CODEC_TYPE)
        if sink is None:
            raise RuntimeError("headset offers no SBC sink")
        looper = Looper(media)
        caps = await sbc_codec_capabilities(Looper(media).read)
        packets = a2dp.SbcPacketSource(looper.read, protocol.l2cap_channel.peer_mtu)
        pump = avdtp.MediaPacketPump(packets.packets)
        source = protocol.add_source(caps, pump)
        stream = await protocol.create_stream(source, sink)
        sent = {"n": 0}

        def count_media_writes():
            """The packet pump writes straight to the stream's media channel, so that is where to count."""
            ch = stream.rtp_channel
            if ch is None or getattr(ch, "_counted", False):
                return
            orig_write = ch.write

            def write(data):
                sent["n"] += 1
                return orig_write(data)
            ch.write, ch._counted = write, True
        count_media_writes()
        log("a2dp_configured", state=str(stream.state), media_channel_open=stream.rtp_channel is not None)

        # ---- Hands-Free service level connection
        record = await hfp.find_hf_sdp_record(connection)
        if record is None:
            raise RuntimeError("headset has no Hands-Free record")
        channel, hf_version, hf_features = record
        log("hf_record", channel=channel, version=str(hf_version), features=str(hf_features))
        mux = await rfcomm.Client(connection).start()
        dlc = await mux.open_dlc(channel)
        ag = hfp.AgProtocol(dlc, hfp.AgConfiguration(
            supported_ag_features=[hfp.AgFeature.CODEC_NEGOTIATION, hfp.AgFeature.ESCO_S4_SETTINGS_SUPPORTED,
                                   hfp.AgFeature.ENHANCED_CALL_STATUS, hfp.AgFeature.VOICE_RECOGNITION_FUNCTION],
            supported_ag_indicators=[hfp.AgIndicatorState.call(), hfp.AgIndicatorState.callsetup(), hfp.AgIndicatorState.callheld(),
                                     hfp.AgIndicatorState.service(), hfp.AgIndicatorState.signal(), hfp.AgIndicatorState.roam(),
                                     hfp.AgIndicatorState.battchg()],
            supported_hf_indicators=[], supported_ag_call_hold_operations=[],
            supported_audio_codecs=[hfp.AudioCodec.CVSD, hfp.AudioCodec.MSBC]))
        slc = asyncio.get_running_loop().create_future()
        ag.once("slc_complete", lambda: slc.done() or slc.set_result(True))
        await asyncio.wait_for(slc, 15)
        log("hfp_slc_complete", hf_codecs=[c.name for c in getattr(ag, "supported_audio_codecs", [])])

        mic = bytearray()
        sco_state = {"link": None, "rx": 0, "tx": 0}
        fill_table = fill_pcm(args.fill_gain)

        def on_sco_packet(packet):
            sco_state["rx"] += 1
            mic.extend(packet.data)
            if args.fill:                                      # the fill has its own clock: see fill_loop
                return
            if not args.sco_tx:                                # receive-only by default: see --sco-tx
                return
            try:                                               # keep the downlink fed with silence at the same cadence
                device.host.send_sco_sdu(sco_state["link"].handle, bytes(len(packet.data)))
                sco_state["tx"] += 1
            except Exception as e:
                if sco_state["tx"] == 0 and sco_state["rx"] == 1:
                    log("sco_tx_unavailable", error=repr(e))

        async def fill_loop(link):
            """Send the programme down the voice link in real time for as long as this link is the open one."""
            late = time.time() - sco_state["media_t0"] - args.fill_delay_ms / 1000
            pos = int((late % 1.0) * 8000)                     # where the listener is in the 1-second programme
            t_open, sent, size = time.time(), 0, max(2, (link.tx_packet_length or 60) // 2)
            while sco_state["link"] is link:
                due = int((time.time() - t_open) * 8000) + 240   # stay 30 ms ahead so the link never runs dry
                while sent < due:
                    idx = (pos + sent + np.arange(size)) % 8000
                    try:
                        device.host.send_sco_sdu(link.handle, fill_table[idx].tobytes())
                    except Exception as e:
                        log("fill_send_error", error=repr(e))
                        return
                    sent += size
                    sco_state["tx"] += 1
                await asyncio.sleep(0.004)

        async def open_sco():
            if args.call == "vr":
                ag.send_response("+BVRA: 1")                   # voice-recognition session, no call
            elif args.call == "call":
                ag.update_ag_indicator(hfp.AgIndicator.CALL, 1)  # pretend a call is active
            if args.codec == "msbc":
                await ag.negotiate_codec(hfp.AudioCodec.MSBC)
                params = hfp.ESCO_PARAMETERS[hfp.DefaultCodecParameters.ESCO_MSBC_T2]
            else:
                params = hfp.ESCO_PARAMETERS[hfp.DefaultCodecParameters.ESCO_CVSD_S4]
            fut = asyncio.get_running_loop().create_future()
            device.once("sco_connection", lambda link: fut.done() or fut.set_result(link))
            device.once("sco_connection_failure", lambda *a: fut.done() or fut.set_exception(RuntimeError(f"SCO failed: {a}")))
            if device.host.supports_command(hci.HCI_ENHANCED_SETUP_SYNCHRONOUS_CONNECTION_COMMAND):
                command = hci.HCI_Enhanced_Setup_Synchronous_Connection_Command(
                    connection_handle=connection.handle, **params.asdict())
                how = "enhanced"
            else:
                # Older controllers only have the original command, which Bumble does not model: build it by hand.
                # Voice setting: 0x0060 = CVSD on air, 16-bit linear PCM towards the host; 0x0063 = transparent (mSBC frames).
                voice = 0x0063 if args.codec == "msbc" else 0x0060
                latency, retx, ptype = params.max_latency, int(params.retransmission_effort), int(params.packet_type)
                if args.link == "sco":
                    # plain SCO: HV1/HV2/HV3 only, no retransmission, latency "don't care"; the four 0x03C0 bits
                    # mean "may NOT use" the EDR eSCO packet types
                    latency, retx, ptype = 0xFFFF, 0x00, 0x03C7
                tx_bw = 0 if args.uplink_only else 8000       # host -> headset bytes per second
                command = hci.HCI_Command(op_code=hci.HCI_SETUP_SYNCHRONOUS_CONNECTION_COMMAND, parameters=struct.pack(
                    "<HIIHHBH", connection.handle, tx_bw, 8000, latency, voice, retx, ptype))
                how = f"classic link={args.link} tx_bw={tx_bw} latency={latency:#x} retx={retx} packet_types={ptype:#06x}"
            log("sco_setup_sent", command=how)
            await device.send_command(command)
            t_sent = time.time()
            link = await asyncio.wait_for(fut, 10)
            sco_state["setup_ms"] = round((time.time() - t_sent) * 1000)
            sco_state["fill_pos"] = None
            link.sink = on_sco_packet
            sco_state["link"] = link
            link.on("disconnection", lambda reason: log("sco_disconnected", reason=reason))
            if args.fill and sco_state.get("media_t0") is not None:
                asyncio.create_task(fill_loop(link))
            result["sco"] = {"handle": link.handle, "link_type": link.link_type, "air_mode": str(link.air_mode),
                             "rx_len": link.rx_packet_length, "tx_len": link.tx_packet_length}
            log("SCO_ESTABLISHED", **result["sco"])

        async def start_a2dp():
            await stream.start()
            sco_state["media_t0"] = time.time()
            count_media_writes()                               # the media channel only exists once the stream is open
            log("A2DP_STARTED", state=str(stream.state))

        async def nothing():
            log("skipped", note=f"control run: --only {args.only}")

        async def pulse(on_s, off_s, total_s):
            """Open the voice link for on_s, close it for off_s, repeat. Returns one record per window."""
            windows, end = [], time.time() + total_s
            while time.time() < end:
                rx0, n0, t0 = sco_state["rx"], len(mic), time.time()
                try:
                    await open_sco()
                except Exception as e:
                    windows.append({"error": repr(e)})
                    await asyncio.sleep(off_s)
                    continue
                first = None
                while time.time() - t0 < on_s + sco_state["setup_ms"] / 1000:
                    if first is None and sco_state["rx"] > rx0:
                        first = round((time.time() - t0) * 1000)
                    await asyncio.sleep(0.002)
                try:
                    await sco_state["link"].disconnect()
                except Exception as e:
                    log("sco_close_error", error=repr(e))
                sco_state["link"] = None
                windows.append({"setup_ms": sco_state["setup_ms"], "first_packet_ms": first,
                                "open_ms": round((time.time() - t0) * 1000), "mic_bytes": len(mic) - n0})
                await asyncio.sleep(off_s)
            return windows

        def snap(label):
            result["media"][label] = {"handed_to_stack": sent["n"], "delivered_acl": done.get(connection.handle, 0),
                                      "stream_state": str(stream.state), "sco_rx": sco_state["rx"]}
            log("counters", label=label, **result["media"][label])

        if args.pulse:
            on_s, off_s = (float(v) / 1000 for v in args.pulse.split(","))

            async def pulsed():
                result["pulse"] = {"on_ms": on_s * 1000, "off_ms": off_s * 1000}
            first, second = start_a2dp, pulsed
        elif args.only == "a2dp":
            first, second = start_a2dp, nothing
        elif args.only == "sco":
            first, second = open_sco, nothing
        else:
            first, second = (start_a2dp, open_sco) if args.order == "a2dp-first" else (open_sco, start_a2dp)
        result["mode"] = f"only-{args.only}" if args.only else args.order
        log.phase = "first_only"
        cue and cue.show("いまは片方だけ動かしています（6秒）\n\n音楽の経路なら、左耳 → 右耳と交互に「ピッ」が鳴ります")
        await first()
        await cue_sleep(cue, 7)
        snap("before_second")
        if cue:
            result["ear_first_only"] = await cue.ask("いまの数秒間、「ピッ」はどう聞こえましたか？")
            log("ear_first_only", answer=result["ear_first_only"])
            cue.show("次の段階に進みます…")
        log.phase = "both"
        try:
            await second()
        except Exception as e:
            log("SECOND_STEP_FAILED", error=repr(e))
            result["second_step_error"] = repr(e)
        await cue_sleep(cue, 2)
        snap("both_2s")
        cue and cue.show("いま聞いてください\n\n「ピッ」は左右交互に鳴っていますか？\n歯をカチカチ鳴らすか、少ししゃべってください")
        if args.pulse:
            windows = await pulse(on_s, off_s, args.seconds)
            ok = [w for w in windows if "error" not in w]
            result["pulse"].update(windows=len(windows), failed=len(windows) - len(ok),
                                   setup_ms=sorted(w["setup_ms"] for w in ok),
                                   first_packet_ms=sorted(w["first_packet_ms"] for w in ok if w["first_packet_ms"] is not None),
                                   mic_bytes_per_window=sorted(w["mic_bytes"] for w in ok))
            log("pulse_summary", **result["pulse"])
        else:
            await cue_sleep(cue, args.seconds)
        snap("both_end")
        if cue:
            result["ear"] = await cue.ask("通話回線が開いていた間、「ピッ」はどう聞こえましたか？")
        log("ear_answer", answer=result["ear"])

        log.phase = "teardown"
        if sco_state["link"] is not None:
            try:
                await sco_state["link"].disconnect()
            except Exception as e:
                log("sco_close_error", error=repr(e))
        cue and cue.show("通話回線を閉じました。音楽の経路は開いたままです（8秒）")
        await asyncio.sleep(8 if cue else 4)
        snap("after_sco_closed")
        if cue:
            result["ear_after_sco_closed"] = await cue.ask("通話回線を閉じたあと、「ピッ」はどう聞こえましたか？")
            log("ear_after_sco_closed", answer=result["ear_after_sco_closed"])
            cue.close()
        try:
            await stream.stop()
            await stream.close()
        except Exception as e:
            log("a2dp_close_error", error=repr(e))

        result["mic"] = mic_report(bytes(mic), args.codec)
        result["usb_voice_packets"] = dict(iso_stats)
        log("usb_voice_packets", **iso_stats)
        import faulthandler
        faulthandler.dump_traceback_later(12, exit=True)     # if saving the result ever stalls, say where and leave
        try:
            if mic:
                PRIVATE.mkdir(parents=True, exist_ok=True)                        # voice recordings never go into the public tree
                if args.codec == "cvsd":
                    with wave.open(str(PRIVATE / (log.path.stem.split("_")[0] + "_mic.wav")), "wb") as w:
                        w.setnchannels(1), w.setsampwidth(2), w.setframerate(8000)
                        w.writeframes(bytes(mic[: len(mic) // 2 * 2]))
                else:
                    (PRIVATE / (log.path.stem.split("_")[0] + "_mic.msbc")).write_bytes(bytes(mic))

            m = result["media"]
            during = m["both_end"]["delivered_acl"] - m["both_2s"]["delivered_acl"]
            verdict = {
                "1_media_delivered_while_sco_up": bool(result["sco"]) and during > 100 and sent["n"] > 100,
                "2_sco_established": bool(result["sco"]),
                "3_stereo_heard": result["ear"] == "sep" if result["ear"] else None,
                "4_mic_audio_received": bool(result["mic"].get("bursts", 0) >= 1 and result["mic"].get("peak", 0) > 0.02),
            }
            result["verdict"] = verdict
            result["media_packets_delivered_during_both"] = during
            log("RESULT", **verdict, headset_signals=[s["signal"] for s in result["avdtp_from_headset"]])
            (log.path.with_suffix(".result.json")).write_text(json.dumps(result, indent=2, ensure_ascii=False, default=str), encoding="utf-8")
            log.f.flush()
            # Closing Bumble's USB transport never returns on this Windows setup, and a lingering process keeps the
            # controller claimed so the next run cannot open it. Everything is on disk at this point: leave hard.
            import os
            os._exit(0)
        except BaseException:
            # Without this, an error here would wait forever on the USB transport closing and never be shown.
            import os, traceback
            traceback.print_exc()
            log.f.flush()
            os._exit(1)


class Cue:
    """What the wearer should see, shared between the experiment (worker thread) and the window (main thread).

    Same three choices and wording as baseline.py, so answers are comparable across experiments.
    """

    def __init__(self):
        self.text, self.asking, self.answer, self.closed = "準備中…", False, None, False

    def show(self, text):
        self.text = text

    async def ask(self, question="計測していた間、「ピッ」はどう聞こえましたか？") -> str:
        self.answer = None
        self.text, self.asking = question, True
        end = time.time() + 180
        while self.answer is None and time.time() < end:
            await asyncio.sleep(0.05)
        self.asking = False
        return self.answer or "no_answer"

    def close(self):
        self.closed = True


def run_window(cue: Cue):
    """Tk wants the main thread and its own loop; it only mirrors the Cue state."""
    import tkinter as tk
    root = tk.Tk()
    root.title("同時接続の実験")
    root.geometry("920x440+180+120")
    root.attributes("-topmost", True)
    label = tk.Label(root, font=("Yu Gothic UI", 22, "bold"), wraplength=860, justify="center")
    label.pack(expand=True, fill="both", padx=20, pady=20)
    row = tk.Frame(root)
    row.pack(pady=(0, 20))
    shown = {"buttons": False}

    def tick():
        if cue.closed:
            root.destroy()
            return
        label.config(text=cue.text)
        if cue.asking and not shown["buttons"]:
            shown["buttons"] = True
            for key, text in (("sep", "左右べつべつに聞こえた"), ("choppy", "左右べつべつだが途切れた"),
                              ("mono", "両耳同時・こもった"), ("none", "聞こえなかった")):
                tk.Button(row, text=text, font=("Yu Gothic UI", 13),
                          command=lambda k=key: setattr(cue, "answer", k)).pack(side="left", padx=6)
        elif not cue.asking and shown["buttons"]:
            shown["buttons"] = False
            for child in row.winfo_children():
                child.destroy()
        root.after(50, tick)

    root.after(50, tick)
    root.mainloop()
    cue.closed = True


async def cue_sleep(cue, seconds):
    await asyncio.sleep(seconds)


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--selftest", action="store_true")
    ap.add_argument("--pair", action="store_true", help="pair and store the link key, then exit")
    ap.add_argument("--transport", default="usb:0BDA:C820+sco=0",
                    help="Bumble transport spec; +sco=0 enables voice-link transfers with automatic packet size")
    ap.add_argument("--order", choices=("a2dp-first", "sco-first"), default="a2dp-first")
    ap.add_argument("--only", choices=("a2dp", "sco"), help="control run: open just one of the two, to prove that path works alone")
    ap.add_argument("--codec", choices=("cvsd", "msbc"), default="cvsd")
    ap.add_argument("--call", choices=("none", "vr", "call"), default="none", help="what the headset is told about call state")
    ap.add_argument("--link", choices=("esco", "sco"), default="esco", help="eSCO (default) or the original SCO link type")
    ap.add_argument("--uplink-only", action="store_true", help="ask for a voice link with no bandwidth towards the headset")
    ap.add_argument("--pulse", metavar="ON_MS,OFF_MS", help="open the voice link for ON_MS, close it for OFF_MS, repeat")
    ap.add_argument("--signal", choices=("beeps", "tones"), default="beeps",
                    help="beeps tell stereo from mono; continuous tones make every dropout obvious")
    ap.add_argument("--fill", action="store_true",
                    help="while the voice link is open, play the same programme through its downlink (gap concealment)")
    ap.add_argument("--fill-delay-ms", type=float, default=150,
                    help="how much later the media path is heard than the voice path")
    ap.add_argument("--fill-gain", type=float, default=1.0, help="level of the fill relative to the programme")
    ap.add_argument("--seconds", type=float, default=15)
    ap.add_argument("--sco-tx", action="store_true",
                    help="also send silence down the voice link (crashed the interpreter on Windows in first tests)")
    ap.add_argument("--no-ask", dest="ask", action="store_false")
    args = ap.parse_args()
    global SIGNAL
    SIGNAL = args.signal
    if args.selftest:
        return selftest()
    if not args.ask or args.pair:
        asyncio.run(run(args))
        import os
        os._exit(0)
    import threading
    cue = Cue()

    def worker():
        try:
            asyncio.run(run(args, cue))
        finally:
            cue.close()
    t = threading.Thread(target=worker)
    t.start()
    run_window(cue)
    t.join(timeout=20)
    import os
    os._exit(0)                                # some USB/asyncio threads do not wind down on Windows


if __name__ == "__main__":
    main()
