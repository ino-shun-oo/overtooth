"""Verify AVDTP media before, during and after simulated eSCO on an in-process link."""

import asyncio
import io
import math

import av
import numpy as np

from bumble import a2dp, avdtp, core, hci, hfp, rfcomm, rtp
from bumble.apps.player.player import sbc_codec_capabilities
from bumble.testing.test_utils import TwoDevices


def stereo_sbc():
    codec = av.CodecContext.create("sbc", "w")
    codec.sample_rate = 44100
    codec.layout = "stereo"
    codec.format = "s16"
    codec.bit_rate = 328000
    codec.open()
    frames = codec.frame_size
    t = np.arange(frames) / codec.sample_rate
    samples = np.column_stack((np.sin(math.tau * 660 * t), np.sin(math.tau * 880 * t)))
    pcm = np.rint(samples * 5000).astype(np.int16).reshape(1, -1)
    frame = av.AudioFrame.from_ndarray(pcm, format="s16", layout="stereo")
    frame.sample_rate = codec.sample_rate
    packets = [*codec.encode(frame), *codec.encode(None)]
    if len(packets) != 1:
        raise RuntimeError("Expected one complete SBC frame")
    return bytes(packets[0]), frames


async def queued_packets(queue):
    while True:
        yield await queue.get()


async def virtual_classic():
    # This fixture creates its own controllers and LocalLink. It has no transport URI.
    devices = TwoDevices()
    gateway, headset = devices[0], devices[1]
    gateway.classic_enabled = headset.classic_enabled = True
    await asyncio.gather(gateway.power_on(), headset.power_on())
    acl, peer_acl = await asyncio.gather(
        gateway.connect(headset.public_address, transport=core.PhysicalTransport.BR_EDR),
        headset.accept(gateway.public_address),
    )

    sbc, frames = stereo_sbc()
    raw_sbc = io.BytesIO(sbc)

    async def read_sbc(count):
        return raw_sbc.read(count)

    caps = await sbc_codec_capabilities(read_sbc)
    received = asyncio.Queue()
    listener = avdtp.Listener.for_device(headset)
    listener.on("connection", lambda protocol: protocol.add_sink(caps).on("rtp_packet", received.put_nowait))

    protocol = await avdtp.Protocol.connect(acl)
    await protocol.discover_remote_endpoints()
    sink = protocol.find_remote_sink_by_codec(avdtp.AVDTP_AUDIO_MEDIA_TYPE, a2dp.A2DP_SBC_CODEC_TYPE)
    if sink is None:
        raise RuntimeError("The virtual headset did not advertise its SBC endpoint")

    queued = asyncio.Queue()
    source = protocol.add_source(caps, avdtp.MediaPacketPump(queued_packets(queued)))
    stream = await protocol.create_stream(source, sink)

    loop = asyncio.get_running_loop()
    ag_dlc = loop.create_future()
    server = rfcomm.Server(gateway)
    channel = server.listen(ag_dlc.set_result)
    multiplexer = await rfcomm.Client(peer_acl).start()
    hf_dlc = await multiplexer.open_dlc(channel)
    gateway_hfp = hfp.AgProtocol(await ag_dlc, hfp.AgConfiguration(
        supported_ag_features=[],
        supported_ag_indicators=[hfp.AgIndicatorState.service(), hfp.AgIndicatorState.call(),
                                 hfp.AgIndicatorState.callsetup()],
        supported_hf_indicators=[],
        supported_ag_call_hold_operations=[],
        supported_audio_codecs=[hfp.AudioCodec.CVSD],
    ))
    headset_hfp = hfp.HfProtocol(hf_dlc, hfp.HfConfiguration([], [], [hfp.AudioCodec.CVSD]))
    await headset_hfp.initiate_slc()

    await stream.start()

    async def expect_media(sequence):
        packet = rtp.MediaPacket(2, 0, 0, 0, sequence, sequence * frames, 1, [], 96, b"\x01" + sbc)
        packet.timestamp_seconds = sequence * frames / 44100
        await queued.put(packet)
        taken = await received.get()
        if taken.sequence_number != sequence or taken.timestamp != sequence * frames:
            raise RuntimeError("Media sequence or source timestamp changed")
        with av.open(io.BytesIO(taken.payload[1:]), format="sbc") as audio:
            decoded = list(audio.decode(audio=0))
        if len(decoded) != 1 or decoded[0].samples != frames or len(decoded[0].layout.channels) != 2:
            raise RuntimeError("SBC media did not decode to one complete stereo frame")
        return decoded[0].samples

    before = await expect_media(0)
    gateway_voice = loop.create_future()
    headset_voice = loop.create_future()
    gateway.once("sco_connection", gateway_voice.set_result)
    headset.once("sco_connection", headset_voice.set_result)
    params = hfp.ESCO_PARAMETERS[hfp.DefaultCodecParameters.ESCO_CVSD_S1].asdict()

    async def accept_voice():
        await headset.send_command(hci.HCI_Enhanced_Accept_Synchronous_Connection_Request_Command(
            bd_addr=peer_acl.peer_address, **params,
        ))

    acceptance = loop.create_future()

    def on_voice_request(*_):
        acceptance.set_result(asyncio.create_task(accept_voice()))

    headset.once("sco_request", on_voice_request)
    await gateway.send_command(hci.HCI_Enhanced_Setup_Synchronous_Connection_Command(
        connection_handle=acl.handle, **params,
    ))
    await (await acceptance)
    gateway_link, headset_link = await asyncio.gather(gateway_voice, headset_voice)
    during = await expect_media(1)

    peer_closed = loop.create_future()
    headset_link.once("disconnection", peer_closed.set_result)
    await gateway_link.disconnect()
    await peer_closed
    after = await expect_media(2)

    await stream.stop()
    await stream.close()
    await acl.disconnect()
    # Keep the server protocol alive until the control and media tests finish.
    del gateway_hfp
    return before, during, after


async def main():
    async with asyncio.timeout(10):
        before, during, after = await virtual_classic()
    print("PASS: HFP service-level control and eSCO setup/teardown on LocalLink")
    print(f"Decoded SBC samples per stereo channel (before/during/after eSCO): {before}/{during}/{after}")


if __name__ == "__main__":
    asyncio.run(main())
