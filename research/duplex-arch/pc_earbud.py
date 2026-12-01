"""The PC plays the part of an Overtooth Duplex earbud, on a real radio, for a real phone.

There is no earbud with OTD firmware yet. This program makes the PC's Bluetooth adapter behave like
one, so the host side (an ordinary, unrooted phone) can be developed and measured now:

  - it advertises itself as a headset and accepts pairing
  - it is a standard A2DP sink: the phone's own music player streams to it like to any earbud
  - it offers the OTD microphone service (RFCOMM, found by UUID through SDP)
  - when an OTD client says START, it sends a synthetic "voice" as Opus frames until STOP

It does not make sound. It counts and stores what the phone sent (to check that left and right
survived) and reports how the uplink went from its side. The phone-side half is ../android/.

    python pc_earbud.py --seconds 180

Nothing here is firmware. It is the reference behaviour the firmware should match
(FIRMWARE_REQUIREMENTS.md), running on a PC.
"""
from __future__ import annotations

import argparse, asyncio, json, os, sys, time, warnings
from collections import deque
from pathlib import Path

import numpy as np

import overtooth_duplex as otd
from sim_duplex import OTD_UUID, Pipe, SR_MEDIA, sbc_decode, tone_db, voice_pcm

HERE = Path(__file__).resolve().parent
PRIVATE = HERE.parents[1] / "private" / "duplex"
NAME = "Overtooth Dev Earbud"
PING, PONG = 0x04, 0x05          # draft 1 addition: clock line-up. PING {"id"} -> PONG {"id", "pos": capture position in samples}


def aac_decode(packets: list[bytes]) -> np.ndarray:
    """A2DP carries AAC as LATM, one access unit per RTP packet (RFC 3016). Decode a list of them to int16 (n, 2).

    The decoder wants the LOAS framing around each unit: an 11-bit sync word and a 13-bit length.
    """
    import av, io
    stream = b"".join(bytes([0x56, 0xE0 | (len(d) >> 8), len(d) & 0xFF]) + d for d in packets if len(d) < 8192)
    out = []
    try:
        with av.open(io.BytesIO(stream), "r", format="loas") as container:
            resample = av.AudioResampler(format="s16", layout="stereo", rate=SR_MEDIA)
            for frame in container.decode(audio=0):
                for r in resample.resample(frame):
                    out.append(r.to_ndarray().reshape(-1, 2))
    except Exception as error:
        print("AAC decode stopped:", repr(error)[:120], flush=True)
    return np.concatenate(out) if out else np.zeros((0, 2), np.int16)


def load_voice(path: str, rate: int) -> np.ndarray:
    """A mono int16 recording at the codec's rate, peak-normalised to a third of full scale."""
    import wave
    with wave.open(path, "rb") as w:
        raw = np.frombuffer(w.readframes(w.getnframes()), np.int16).astype(np.float64)
        raw = raw.reshape(-1, w.getnchannels()).mean(axis=1)
        src = w.getframerate()
    if src != rate:
        raw = np.interp(np.arange(0, len(raw), src / rate), np.arange(len(raw)), raw)
    peak = np.abs(raw).max() or 1.0
    return (raw / peak * 0.33 * 32767).astype(np.int16)


async def run(args):
    from bumble import a2dp, avdtp, core, rfcomm
    from bumble.device import Device, DeviceConfiguration
    from bumble.pairing import PairingConfig
    from bumble.transport import open_transport
    import bumble.transport.usb as usb_transport

    usb_transport.load_libusb = lambda: None                 # see ../a2dp-mic/tools/dual_link.py for why
    if args.fine_timer and sys.platform == "win32":
        # Windows wakes sleeping programs on a 15.6 ms grid by default. A frame every 10 or 20 ms then leaves in
        # uneven clumps, and that unevenness would be blamed on the radio. Ask for a 1 ms grid while we run.
        import ctypes
        ctypes.windll.winmm.timeBeginPeriod(1)
    warnings.filterwarnings("ignore")
    loop = asyncio.get_running_loop()
    t0 = loop.time()
    say = lambda *a: print(f"[{loop.time() - t0:6.1f}s]", *a, flush=True)
    result = {"config": vars(args).copy(), "events": [], "music": {}, "mic": {}}
    note = lambda kind, **kw: (result["events"].append({"t": round(loop.time() - t0, 2), "event": kind, **kw}), say(kind, kw or ""))

    async with await open_transport(args.transport) as (hci_source, hci_sink):
        cfg = DeviceConfiguration()
        cfg.name, cfg.keystore = NAME, "JsonKeyStore"
        cfg.classic_enabled, cfg.le_enabled = True, False
        cfg.classic_sc_enabled = cfg.classic_smp_enabled = False
        cfg.class_of_device = 0x240404                       # audio / wearable headset: phones list it as headphones
        device = Device.from_config_with_hci(cfg, hci_source, hci_sink)
        device.pairing_config_factory = lambda connection: PairingConfig(mitm=False, bonding=True)

        # ---------------------------------------------------------- A2DP sink
        music = {"packets": 0, "bytes": 0, "first": None, "last": None, "sbc": bytearray(), "gaps": [], "big_gaps": [],
                 "codec": None, "aac": []}
        aac_caps = avdtp.MediaCodecCapabilities(
            media_type=avdtp.AVDTP_AUDIO_MEDIA_TYPE, media_codec_type=a2dp.A2DP_MPEG_2_4_AAC_CODEC_TYPE,
            media_codec_information=a2dp.AacMediaCodecInformation(
                object_type=a2dp.AacMediaCodecInformation.ObjectType.MPEG_2_AAC_LC,
                sampling_frequency=a2dp.AacMediaCodecInformation.SamplingFrequency.SF_44100
                | a2dp.AacMediaCodecInformation.SamplingFrequency.SF_48000,
                channels=a2dp.AacMediaCodecInformation.Channels.MONO | a2dp.AacMediaCodecInformation.Channels.STEREO,
                vbr=1, bitrate=320000))
        caps = avdtp.MediaCodecCapabilities(
            media_type=avdtp.AVDTP_AUDIO_MEDIA_TYPE, media_codec_type=a2dp.A2DP_SBC_CODEC_TYPE,
            media_codec_information=a2dp.SbcMediaCodecInformation(
                sampling_frequency=a2dp.SbcMediaCodecInformation.SamplingFrequency.SF_44100
                | a2dp.SbcMediaCodecInformation.SamplingFrequency.SF_48000,
                channel_mode=a2dp.SbcMediaCodecInformation.ChannelMode.MONO
                | a2dp.SbcMediaCodecInformation.ChannelMode.DUAL_CHANNEL
                | a2dp.SbcMediaCodecInformation.ChannelMode.STEREO
                | a2dp.SbcMediaCodecInformation.ChannelMode.JOINT_STEREO,
                block_length=a2dp.SbcMediaCodecInformation.BlockLength.BL_4 | a2dp.SbcMediaCodecInformation.BlockLength.BL_8
                | a2dp.SbcMediaCodecInformation.BlockLength.BL_12 | a2dp.SbcMediaCodecInformation.BlockLength.BL_16,
                subbands=a2dp.SbcMediaCodecInformation.Subbands.S_4 | a2dp.SbcMediaCodecInformation.Subbands.S_8,
                allocation_method=a2dp.SbcMediaCodecInformation.AllocationMethod.LOUDNESS
                | a2dp.SbcMediaCodecInformation.AllocationMethod.SNR,
                minimum_bitpool_value=2, maximum_bitpool_value=53))

        def on_rtp(packet, codec="sbc"):
            now = loop.time()
            if music["codec"] != codec:
                music["codec"] = codec
                note("music_codec", codec=codec)
            if music["first"] is None:
                music["first"] = now
                note("music_first_packet")
            else:
                gap = (now - music["last"]) * 1000
                music["gaps"].append(gap)
                if gap > 80:                                 # normal spacing is about 23 ms
                    music["big_gaps"].append({"t": round(now - t0, 2), "clock": time.strftime("%H:%M:%S"), "ms": round(gap)})
                    say("music gap", round(gap), "ms")
            music["last"] = now
            music["packets"] += 1
            if len(trace["music"]) < 1_000_000:
                trace["music"].append(round(loop.time() - t0, 4))
            music["bytes"] += len(packet.payload)
            if codec == "sbc":
                if len(music["sbc"]) < 6_000_000:            # keep the first couple of minutes for the stereo check
                    music["sbc"] += packet.payload[1:]
            elif len(music["aac"]) < 6000:                   # AAC: one LATM frame per RTP packet (RFC 3016)
                music["aac"].append(bytes(packet.payload))

        def on_avdtp(protocol):
            music["signalling"] = True
            note("avdtp_connected")
            for codec in args.codecs.split(","):             # the order here is the order the phone sees
                sink = protocol.add_sink(aac_caps if codec == "aac" else caps)
                sink.on(avdtp.LocalSink.EVENT_RTP_PACKET, lambda packet, c=codec: on_rtp(packet, c))
                for name in ("start", "suspend", "close", "abort"):
                    sink.on(name, lambda *a, n=name, c=codec: note("music_" + n, codec=c))

        listener = avdtp.Listener.for_device(device)
        listener.on(avdtp.Listener.EVENT_CONNECTION, on_avdtp)

        # ---------------------------------------------------------- OTD microphone service
        mic = {"task": None, "captured": 0, "sent": 0, "dropped": 0, "bytes": 0, "config": None, "sessions": 0,
               "max_backlog_bytes": 0}

        # Timing trace, to tell apart "this program sent late", "the radio held it" and "the phone delivered it late".
        # Times are seconds on this PC since the program started; `pos` (earbud sample clock) ties frames to the
        # phone's record through the PING/PONG pairs both sides keep.
        trace = {"frames": [], "completed": [], "mode": [], "music": [], "sessions": [], "record_errors": 0, "last_record_error": None}
        host = device.host

        def wrap(name, record):
            original = getattr(host, name, None)
            if original is None:
                return
            def wrapped(event, *a, **kw):
                try:
                    record(event)
                except Exception as error:               # never let the recorder disturb the link, but do not hide it
                    trace["record_errors"] += 1
                    trace["last_record_error"] = repr(error)[:200]
                return original(event, *a, **kw)
            setattr(host, name, wrapped)

        wrap("on_hci_number_of_completed_packets_event",
             lambda e: trace["completed"].append((round(loop.time() - t0, 4), int(sum(e.num_completed_packets)))))
        wrap("on_hci_mode_change_event",
             lambda e: (trace["mode"].append((round(loop.time() - t0, 3), int(e.current_mode), int(e.interval))),
                        note("mode_change", mode=int(e.current_mode), interval_slots=int(e.interval))))

        async def microphone(pipe: Pipe, config: dict):
            codec = otd.OpusUplink(config.get("rate", 16000), config.get("frame_ms", 20), config.get("bitrate", 24000),
                                   app=config.get("app", "voip"), fec=config.get("fec", 0), loss=args.fec_loss)
            voice = load_voice(args.voice, codec.sample_rate) if args.voice else voice_pcm(codec.sample_rate, 30.0, seed=args.seed)
            # --skew-ppm makes this side's sample clock run fast (+) or slow (-) against real time, like a worse crystal
            skew = 1 + args.skew_ppm * 1e-6
            step, n, seq, pos = codec.frame_ms / 1000 / skew, codec.frame_samples, 0, 0
            due = loop.time() + step
            mic["t_start"], mic["rate"] = due - step, codec.sample_rate * skew   # when sample 0 was "captured"
            trace["sessions"].append({"t": round(loop.time() - t0, 3), "first_frame_index": len(trace["frames"]), "config": config})
            dlc = pipe.channel
            held = []
            import random
            rng = random.Random(1)
            while True:
                while loop.time() >= due:
                    index = pos % (len(voice) - n)
                    for frame in codec.encode(voice[index:index + n]):
                        mic["captured"] += 1
                        backlog = len(getattr(dlc, "tx_buffer", b""))        # bytes RFCOMM has not been allowed to send yet
                        if len(trace["frames"]) < 3_000_000:                 # (seq, pos, time, how late this tick ran ms, backlog)
                            trace["frames"].append((seq, pos, round(loop.time() - t0, 4), round((loop.time() - due) * 1000, 1), backlog))
                        mic["max_backlog_bytes"] = max(mic["max_backlog_bytes"], backlog)
                        if args.drop_percent and rng.random() * 100 < args.drop_percent:
                            mic["dropped_on_purpose"] = mic.get("dropped_on_purpose", 0) + 1
                            seq += 1
                            continue
                        stalled = args.stall_every and (loop.time() - t0) % args.stall_every < args.stall_ms / 1000
                        if stalled:                          # pretend the radio is blocked: frames wait, the oldest fall out
                            held.append(otd.Packet(otd.AUDIO, 0, seq, pos, frame))
                            if len(held) > 6:
                                held.pop(0)
                                mic["dropped"] += 1
                            mic["stalled_frames"] = mic.get("stalled_frames", 0) + 1
                        elif backlog > 6 * 64:               # the link is behind by about six frames: old audio is worthless
                            mic["dropped"] += 1
                        else:
                            for waiting in held:             # the stall is over: what survived goes out in a burst
                                pipe.send(waiting)
                                mic["sent"] += 1
                            held.clear()
                            packet = otd.Packet(otd.AUDIO, otd.FLAG_RESET if seq == 0 else 0, seq, pos, frame)
                            pipe.send(packet)
                            mic["sent"] += 1
                            mic["bytes"] += len(packet.to_bytes()) + 2
                        seq += 1                             # the number advances for dropped frames too (requirement F9)
                    pos += n
                    due += step
                await asyncio.sleep(max(0.0, due - loop.time()))

        def serve(dlc):
            note("otd_channel_open")
            pipe = Pipe(dlc, stream=True)

            def stop(*_):
                if mic["task"]:
                    mic["task"].cancel()
                    mic["task"], mic["t_start"] = None, None
                    note("mic_stopped", sent=mic["sent"], dropped=mic["dropped"])

            def on_packet(packet: otd.Packet):
                if packet.type == otd.HELLO:
                    pipe.send(otd.Packet.control(otd.HELLO, v=otd.VERSION, seed=args.seed, codecs=[
                        {"codec": "opus", "rate": 16000, "frame_ms": 20, "bitrate": 24000},
                        {"codec": "opus", "rate": 16000, "frame_ms": 10, "bitrate": 24000},
                        {"codec": "opus", "rate": 16000, "frame_ms": 40, "bitrate": 24000},
                        # Entries 0-2 are the draft-1 set every endpoint offers. The ones below are extensions: a host
                        # that does not know them simply never picks them.
                        {"codec": "opus", "rate": 16000, "frame_ms": 10, "bitrate": 32000, "fec": 1},
                        {"codec": "opus", "rate": 16000, "frame_ms": 10, "bitrate": 24000, "app": "lowdelay"},
                        {"codec": "opus", "rate": 16000, "frame_ms": 5, "bitrate": 32000, "app": "lowdelay"},
                        {"codec": "opus", "rate": 16000, "frame_ms": 20, "bitrate": 32000, "fec": 1}]))
                    note("hello_answered")
                elif packet.type == otd.START and mic["task"] is None:
                    mic["config"], mic["sessions"] = packet.json(), mic["sessions"] + 1
                    mic["task"] = asyncio.create_task(microphone(pipe, mic["config"]))
                    note("mic_started", **mic["config"])
                elif packet.type == otd.STOP:
                    stop()
                elif packet.type == PING:
                    # Answer with where the capture clock stands right now, so the host can line its clock up with ours.
                    running = mic["task"] is not None and mic.get("t_start") is not None
                    pos = (loop.time() - mic["t_start"]) * mic["rate"] if running else None
                    pipe.send(otd.Packet.control(PONG, id=packet.json().get("id"), pos=pos))
            pipe.on_packet = on_packet
            dlc.on("close", stop)

        def serve_external(dlc):
            """Hand the channel to the firmware team's endpoint core (their exerciser, run as a child process).

            The bytes the phone sends go to it untouched and its bytes go to the phone untouched, so this is
            their protocol code and their Opus encoder talking to the phone over a real radio. Only the timing is
            ours: one 10 ms capture tick per 10 ms. Its microphone is a built-in 1 kHz tone.
            """
            import subprocess, threading
            note("otd_channel_open", endpoint=Path(args.endpoint).name)
            child = subprocess.Popen([args.endpoint, "exchange"], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                     stderr=subprocess.PIPE, text=True, bufsize=1)
            state = {"open": True, "to_phone": 0, "from_phone": 0}

            def pump():                                       # child -> phone
                for line in child.stdout:
                    line = line.strip()
                    if line and line != ".":
                        data = bytes.fromhex(line)
                        state["to_phone"] += 1
                        mic["sent"] += 1
                        mic["bytes"] += len(data)
                        loop.call_soon_threadsafe(lambda d=data: state["open"] and dlc.write(d))
                note_safe = child.stderr.read().strip()
                loop.call_soon_threadsafe(lambda: note("endpoint_exit", code=child.poll(), said=note_safe[-200:]))
            threading.Thread(target=pump, daemon=True).start()

            def tell(text):
                try:
                    child.stdin.write(text)
                    child.stdin.flush()
                except (OSError, ValueError):
                    state["open"] = False

            def on_data(data: bytes):                         # phone -> child, exactly as received
                state["from_phone"] += len(data)
                tell("rx " + data.hex() + "\nmark\n")
            dlc.sink = on_data

            async def ticks():
                due = loop.time()
                while state["open"]:
                    while loop.time() >= due:
                        tell("tick 1\nmark\n")
                        due += 0.010
                    await asyncio.sleep(max(0.0, due - loop.time()))
            task = asyncio.create_task(ticks())

            def closed(*_):
                state["open"] = False
                task.cancel()
                try:
                    child.stdin.close()
                except OSError:
                    pass
                note("otd_channel_closed", packets_to_phone=state["to_phone"], bytes_from_phone=state["from_phone"])
            dlc.on("close", closed)

        channel = rfcomm.Server(device).listen(serve_external if args.endpoint else serve)
        device.sdp_service_records = {
            0x00010001: a2dp.make_audio_sink_service_sdp_records(0x00010001),
            0x00010002: rfcomm.make_service_sdp_records(0x00010002, channel, core.UUID(OTD_UUID))}

        await device.power_on()
        async def offer_music(connection):
            """Earbuds that reconnect open the music signalling channel themselves. Do the same if the phone has not."""
            await asyncio.sleep(args.offer_after)
            if music.get("signalling"):
                return
            try:
                protocol = await avdtp.Protocol.connect(connection, (1, 3))
                # Tell the listener this link already has a signalling channel, so the phone's next channel on the
                # same PSM is taken as the media channel. Without this the phone's START was rejected (no media channel).
                listener.set_server(connection, protocol)
                note("avdtp_opened_from_this_side")
                on_avdtp(protocol)
            except Exception as error:
                note("avdtp_offer_failed", error=repr(error)[:120])

        def on_link(connection):
            note("link_up", peer=str(connection.peer_address)[:8] + "...")
            music["signalling"] = False
            connection.on("disconnection", lambda reason: note("link_down", reason=str(reason)))
            asyncio.create_task(offer_music(connection))

        device.on("connection", on_link)
        await device.set_discoverable(True)
        await device.set_connectable(True)
        say(f'visible as "{NAME}". On the phone: Bluetooth settings -> pair with it, then play music.')
        stop_file = PRIVATE / "STOP"                         # create this file to end the run early and get the report
        stop_file.unlink(missing_ok=True)
        while loop.time() - t0 < args.seconds and not stop_file.exists():
            await asyncio.sleep(0.5)
        stop_file.unlink(missing_ok=True)

        # ---------------------------------------------------------- report
        if music["packets"]:
            span = max(music["last"] - music["first"], 1e-3)
            if music["aac"]:                                 # keep the raw units so the check can be redone offline
                PRIVATE.mkdir(parents=True, exist_ok=True)
                (PRIVATE / "last_aac_units.bin").write_bytes(b"".join(len(d).to_bytes(2, "little") + d for d in music["aac"]))
            pcm = aac_decode(music["aac"]) if music["codec"] == "aac" else sbc_decode(bytes(music["sbc"]))
            gaps = np.array(music["gaps"] or [0.0])
            result["music"] = {"codec": music["codec"], "big_gaps": music["big_gaps"],
                               "rtp_packets": music["packets"], "seconds": round(span, 1),
                               "packets_per_s": round(music["packets"] / span, 1),
                               "kbit_s": round(music["bytes"] * 8 / span / 1000, 1),
                               "gap_ms_p50_p95_max": [round(float(np.percentile(gaps, q)), 1) for q in (50, 95, 100)],
                               "decoded_seconds": round(len(pcm) / SR_MEDIA, 1),
                               # is it really two different channels? SBC header says the mode; the samples say the rest
                               "sbc_channel_mode": ["mono", "dual", "stereo", "joint stereo"][(music["sbc"][1] >> 2) & 3] if len(music["sbc"]) > 2 else None,
                               "decoded_channels": int(pcm.shape[1]) if pcm.ndim == 2 else 1,
                               "left_right_correlation": round(float(np.corrcoef(pcm[:, 0], pcm[:, 1])[0, 1]), 3) if len(pcm) > 1000 and pcm.std() > 0 else None,
                               "side_to_mid_energy_db": round(float(10 * np.log10((np.mean((pcm[:, 0].astype(float) - pcm[:, 1]) ** 2) + 1e-9)
                                                                               / (np.mean((pcm[:, 0].astype(float) + pcm[:, 1]) ** 2) + 1e-9))), 1) if len(pcm) > 1000 else None,
                               }
        result["mic"] = {k: v for k, v in mic.items() if k not in ("task", "t_start")}
        PRIVATE.mkdir(parents=True, exist_ok=True)
        out = PRIVATE / f"{time.strftime('%m%d-%H%M%S')}_pc-earbud.json"
        out.write_text(json.dumps(result, indent=2, ensure_ascii=False, default=str), encoding="utf-8")
        print(json.dumps({"music": result["music"], "mic": result["mic"]}, indent=2, ensure_ascii=False))
        (PRIVATE / out.name.replace("_pc-earbud.json", "_pc-trace.json")).write_text(json.dumps(trace), encoding="utf-8")
        print("saved", out.name, flush=True)
        os._exit(0)                                          # closing the USB transport hangs on Windows


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--transport", default="usb:0BDA:C820+sco=0")
    ap.add_argument("--seconds", type=float, default=180, help="how long to stay up")
    ap.add_argument("--seed", type=int, default=7, help="which synthetic voice to send")
    ap.add_argument("--offer-after", type=float, default=3.0,
                    help="seconds after the link comes up before this side opens the music signalling channel itself")
    ap.add_argument("--coarse-timer", dest="fine_timer", action="store_false",
                    help="leave the Windows timer at its default 15.6 ms (as in the runs before 2026-11-30 Phase 3)")
    ap.add_argument("--codecs", default="aac,sbc", help="music codecs to offer, in order of preference")
    ap.add_argument("--endpoint", help="run the firmware team's exerciser (path to its executable) as the OTD endpoint "
                                       "instead of the built-in one")
    ap.add_argument("--fec-loss", type=int, default=10, help="loss percentage the encoder plans for when FEC is on")
    ap.add_argument("--drop-percent", type=float, default=0, help="throw away this share of uplink frames at random (loss test)")
    ap.add_argument("--skew-ppm", type=float, default=0, help="run the capture clock this many parts per million fast")
    ap.add_argument("--stall-every", type=float, default=0, help="seconds between deliberate uplink stalls (0 = none)")
    ap.add_argument("--stall-ms", type=float, default=700, help="length of each deliberate stall")
    ap.add_argument("--voice", help="send this WAV recording (looped) instead of the synthetic voice")
    ap.add_argument("--debug-log", help="write Bumble's own debug log to this file (contains addresses: keep it private)")
    args = ap.parse_args()
    if args.debug_log:
        import logging
        logging.basicConfig(filename=args.debug_log, level=logging.DEBUG, format="%(asctime)s %(name)s %(message)s")
    try:
        asyncio.run(run(args))
    except BaseException as error:
        import traceback
        traceback.print_exc()
        print("FAILED:", repr(error), flush=True)
    os._exit(1)


if __name__ == "__main__":
    main()
