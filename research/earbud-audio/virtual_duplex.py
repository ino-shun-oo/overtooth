"""Exercise independent Overtooth Duplex endpoints with A2DP/RFCOMM on LocalLink."""

import argparse
import asyncio
import io
from pathlib import Path
import struct

import av
import numpy as np
from bumble import a2dp, avdtp, codecs, core, rfcomm, rtp, sdp
from bumble.apps.player.player import sbc_codec_capabilities
from bumble.testing.test_utils import TwoDevices

from duplex.test_host_interop import load_host, wire
from virtual_classic import queued_packets, stereo_sbc

OTD_UUID = "0f7e0001-4f54-4455-504c-455800000000"


class StreamReader:
    def __init__(self, channel):
        self.pending = bytearray()
        self.queue = asyncio.Queue()
        channel.sink = self.queue.put_nowait

    async def read(self, count):
        while len(self.pending) < count:
            self.pending.extend(await self.queue.get())
        data = bytes(self.pending[:count])
        del self.pending[:count]
        return data

    async def packet(self, host):
        length, = struct.unpack("<H", await self.read(2))
        return host.Packet.from_bytes(await self.read(length))


def aac_fixture():
    encoder = av.CodecContext.create("aac", "w")
    encoder.sample_rate, encoder.layout, encoder.format, encoder.bit_rate = 44100, "stereo", "fltp", 128000
    encoder.open()
    count = encoder.frame_size
    packets = []
    for i in range(3):
        t = (i * count + np.arange(count)) / encoder.sample_rate
        stereo = (0.25 * np.sin(2 * np.pi * np.array([[660], [880]]) * t)).astype(np.float32)
        frame = av.AudioFrame.from_ndarray(stereo, format="fltp", layout="stereo")
        frame.sample_rate = 44100
        frame.pts = i * count
        packets.extend(encoder.encode(frame))
    packets.extend(encoder.encode(None))
    latm = bytes(codecs.AacAudioRtpPacket.for_simple_aac(44100, 2, bytes(packets[1])))
    spec = a2dp.AacMediaCodecInformation
    caps = avdtp.MediaCodecCapabilities(avdtp.AVDTP_AUDIO_MEDIA_TYPE, a2dp.A2DP_MPEG_2_4_AAC_CODEC_TYPE,
                                        spec(spec.ObjectType.MPEG_4_AAC_LC, spec.SamplingFrequency.SF_44100,
                                             spec.Channels.STEREO, 1, 128000))
    return caps, latm, count


async def media_stream(host_acl, earbud, codec):
    if codec == "AAC":
        caps, payload, frames = aac_fixture()
        codec_type = a2dp.A2DP_MPEG_2_4_AAC_CODEC_TYPE
    else:
        sbc, frames = stereo_sbc()
        source = io.BytesIO(sbc)

        async def read_sbc(count):
            return source.read(count)

        caps = await sbc_codec_capabilities(read_sbc)
        payload, codec_type = b"\x01" + sbc, a2dp.A2DP_SBC_CODEC_TYPE
    received, outbound = asyncio.Queue(), asyncio.Queue()
    listener = avdtp.Listener.for_device(earbud)
    listener.on("connection", lambda protocol: protocol.add_sink(caps).on("rtp_packet", received.put_nowait))
    protocol = await avdtp.Protocol.connect(host_acl)
    await protocol.discover_remote_endpoints()
    sink = protocol.find_remote_sink_by_codec(avdtp.AVDTP_AUDIO_MEDIA_TYPE, codec_type)
    if sink is None:
        raise RuntimeError("AVDTP sink missing")
    pump = protocol.add_source(caps, avdtp.MediaPacketPump(queued_packets(outbound)))
    stream = await protocol.create_stream(pump, sink)
    await stream.start()

    async def send(sequence):
        packet = rtp.MediaPacket(2, 0, 0, 0, sequence, sequence * frames, 1, [], 96, payload)
        packet.timestamp_seconds = sequence * frames / 44100
        await outbound.put(packet)
        delivered = await received.get()
        if delivered.sequence_number != sequence or delivered.timestamp != sequence * frames:
            raise RuntimeError("AVDTP sequence or timestamp changed")
        if codec == "AAC":
            compressed = codecs.AacAudioRtpPacket.from_bytes(delivered.payload).to_adts()
        else:
            compressed = delivered.payload[1:]
        with av.open(io.BytesIO(compressed), format=codec.lower()) as audio:
            decoded, = audio.decode(audio=0)
        assert decoded.samples == frames and len(decoded.layout.channels) == 2

    return stream, send


async def run(host, endpoint, codec):
    devices = TwoDevices()
    source, earbud = devices[0], devices[1]
    source.classic_enabled = earbud.classic_enabled = True
    synchronous = []
    for device in (source, earbud):
        device.on("sco_request", lambda *args: synchronous.append("request"))
        device.on("sco_connection", lambda *args: synchronous.append("connection"))
    await asyncio.gather(source.power_on(), earbud.power_on())
    host_acl, _ = await asyncio.gather(
        source.connect(earbud.public_address, transport=core.PhysicalTransport.BR_EDR),
        earbud.accept(source.public_address),
    )
    stream, send_media = await media_stream(host_acl, earbud, codec)
    await send_media(0)
    inbound = asyncio.get_running_loop().create_future()
    server = rfcomm.Server(earbud)
    channel = server.listen(inbound.set_result)
    handle = 0x00010002
    earbud.sdp_service_records = {
        handle: rfcomm.make_service_sdp_records(handle, channel, core.UUID(OTD_UUID)),
    }
    async with sdp.Client(host_acl) as browser:
        records = await browser.search_attributes(
            uuids=[core.UUID(OTD_UUID)], attribute_ids=[sdp.SDP_PROTOCOL_DESCRIPTOR_LIST_ATTRIBUTE_ID],
        )
    layers = records[0][0].value.value
    assert layers[1].value[1].value == channel
    host_dlc = await (await rfcomm.Client(host_acl).start()).open_dlc(channel)
    ear_dlc = await inbound
    host_rx, ear_rx = StreamReader(host_dlc), StreamReader(ear_dlc)

    async def request(*commands):
        endpoint.stdin.write(("\n".join((*commands, "mark")) + "\n").encode("ascii"))
        await endpoint.stdin.drain()
        packets = []
        while True:
            line = await endpoint.stdout.readline()
            if line == b".\n" or line == b".\r\n":
                return packets
            if not line:
                raise RuntimeError((await endpoint.stderr.read()).decode(errors="replace"))
            packets.append(bytes.fromhex(line.decode("ascii")))

    async def command(packet):
        body = wire(packet)
        host_dlc.write(body[:1])
        host_dlc.write(body[1:])
        delivered = await ear_rx.read(len(body))
        assert delivered == body
        for response in await request("rx " + delivered.hex(), "drain"):
            ear_dlc.write(response)

    assert not await request("tick 2")
    await command(host.Packet.control(host.HELLO, v=host.VERSION))
    config = (await host_rx.packet(host)).json()["codecs"][0]
    assert config["frame_ms"] == 20
    await command(host.Packet.control(host.START, **config))
    receiver = host.OpusUplink(sample_rate=16000, frame_ms=20, bitrate=24000)
    up_pcm = []
    for sequence in range(30):
        # Deliver AVDTP and ask the separate C process to capture and encode in the same interval.
        _, packets = await asyncio.gather(send_media(sequence + 1), request("tick 2"))
        assert len(packets) == 1
        ear_dlc.write(packets[0])
        packet = await host_rx.packet(host)
        assert packet.type == host.AUDIO and packet.sequence == sequence
        assert packet.timestamp == sequence * 320 and len(packet.payload) == 60
        up_pcm.append(receiver.decode(packet.payload))
    await command(host.Packet(host.STOP))
    assert not await request("tick 2")
    await send_media(31)
    assert not synchronous
    pcm = np.concatenate(up_pcm)[1600:].astype(np.float64)
    peak = np.argmax(np.abs(np.fft.rfft(pcm * np.hanning(pcm.size)))) * 16000 / pcm.size
    assert 990 <= peak <= 1010, peak

    await stream.stop()
    await stream.close()
    await host_acl.disconnect()
    print(f"PASS: 32 {codec} AVDTP stereo packets, 30 mic Opus packets at {peak:.1f} Hz, no synchronous events")


async def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--host", type=Path, required=True)
    parser.add_argument("--endpoint", type=Path, required=True)
    args = parser.parse_args()
    host = load_host(args.host.resolve())
    for codec in ("SBC", "AAC"):
        endpoint = await asyncio.create_subprocess_exec(
            str(args.endpoint.resolve()), "exchange",
            stdin=asyncio.subprocess.PIPE, stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE,
        )
        try:
            async with asyncio.timeout(20):
                await run(host, endpoint, codec)
        finally:
            if endpoint.returncode is None:
                endpoint.stdin.close()
                async with asyncio.timeout(5):
                    await endpoint.wait()


if __name__ == "__main__":
    asyncio.run(main())
