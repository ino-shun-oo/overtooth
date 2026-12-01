import json
from pathlib import Path
import struct
import tempfile
import unittest
from unittest.mock import patch
import wave

from stereo_probe import (channel_measurements, graph_links, recorder, recording_rate, stimulus,
                          tap_matches, topology, transport_modes)


class StereoProbeTest(unittest.TestCase):
    def test_source_recorder_uses_native_rate_and_only_sink_requests_monitor(self):
        source = {"formats": [{"rate": 44100}]}
        self.assertEqual(recording_rate(source), 44100)
        self.assertEqual(recording_rate({"formats": [{"rate": None}]}), 48000)
        with patch("stereo_probe.subprocess.Popen") as spawn:
            recorder({}, "source", "source-tap", False, recording_rate(source), None)
            recorder({}, "sink", "sink-tap", True, 48000, None)
        src_args, sink_args = (call.args[0] for call in spawn.call_args_list)
        self.assertEqual(src_args[src_args.index("--rate") + 1], "44100")
        self.assertNotIn("stream.capture.sink", json.loads(src_args[src_args.index("--properties") + 1]))
        self.assertTrue(json.loads(sink_args[sink_args.index("--properties") + 1])["stream.capture.sink"])

    def test_isolated_test_file_mono_and_reversed_channels(self):
        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary) / "test.wav"
            stimulus(path)
            with wave.open(str(path), "rb") as wav:
                self.assertEqual((wav.getnchannels(), wav.getsampwidth(), wav.getframerate()), (2, 2, 48000))
                sample = wav.readframes(48000 * 11)
        clean = channel_measurements(sample)
        averaged = bytearray()
        reversed_pcm = bytearray()
        for left, right in struct.iter_unpack("<hh", sample):
            mono = (left + right) // 2
            averaged.extend(struct.pack("<hh", mono, mono))
            reversed_pcm.extend(struct.pack("<hh", right, left))
        mixed = channel_measurements(averaged)
        reversed_result = channel_measurements(reversed_pcm)
        for channel in ("FL", "FR"):
            self.assertGreater(clean[channel]["separation_db_p10"], 100)
            self.assertEqual(mixed[channel]["separation_db_p10"], 0.0)
            self.assertLess(reversed_result[channel]["separation_db_p10"], -100)

    def test_codec_configuration_reports_mode_only_for_the_enrolled_peer(self):
        peer = "/org/bluez/hci0/dev_AB_C1_23_AB_C1_23"

        def transport(device, configuration, codec=0):
            return {"org.bluez.MediaTransport1": {
                "Device": {"type": "o", "data": device}, "Codec": {"type": "y", "data": codec},
                "Configuration": {"type": "ay", "data": configuration},
                "State": {"type": "s", "data": "active"},
            }}

        data = {"data": [{"one": transport(peer, [0x11, 0x15, 2, 53]),
                          "two": transport(peer, [0x18, 0x15, 2, 53]),
                          "three": transport("another", [0x12, 0x15, 2, 53]),
                          "lc": transport(peer, [0x80, 0x01, 0x04, 0, 0, 0], 2),
                          "eld": transport(peer, [0x02, 0x01, 0x08, 0, 0, 0], 2),
                          "ambiguous": transport(peer, [0xc0, 0x01, 0x0c, 0, 0, 0], 2),
                          "truncated": transport(peer, [0x40], 2)}]}
        report = transport_modes(data, peer)
        self.assertEqual([entry["sbc_channel_mode"] for entry in report[:2]], ["joint-stereo", "mono"])
        self.assertEqual([entry["aac_object_type"] for entry in report[2:]],
                         ["MPEG-2 AAC-LC", "MPEG-4 AAC-ELD", "unknown", "unknown"])
        self.assertEqual([entry["aac_channels"] for entry in report[2:]], [2, 1, None, None])
        self.assertNotIn(peer, json.dumps(report))

    def test_links_distinguish_channel_swap_and_duplicate_sink_inputs(self):
        def port(number, channel):
            return {"id": number, "type": "PipeWire:Interface:Port", "info": {"props": {"audio.channel": channel}}}

        def link(source, out, sink, inside):
            return {"type": "PipeWire:Interface:Link", "info": {"output-node-id": source, "output-port-id": out,
                    "input-node-id": sink, "input-port-id": inside, "state": "active"}}

        ports = [port(i, channel) for i, channel in enumerate(("FL", "FR", "FL", "FR", "FL", "FR"), start=1)]
        correct = [link(10, 1, 30, 3), link(10, 2, 30, 4)]
        self.assertTrue(tap_matches(graph_links(ports + correct), 10, 30))
        self.assertFalse(tap_matches(graph_links(ports + correct), 10, 30, monitor=True))
        for item in ports[:2]:
            item["info"]["props"]["port.monitor"] = True
        self.assertTrue(tap_matches(graph_links(ports + correct), 10, 30, monitor=True))
        swapped = [link(10, 1, 30, 4), link(10, 2, 30, 3)]
        self.assertFalse(tap_matches(graph_links(ports + swapped), 10, 30, monitor=True))
        duplicate = [link(30, 3, 40, 5), link(30, 4, 40, 6), link(31, 3, 40, 5)]
        graph = topology(ports + correct + duplicate, 10, 40)
        self.assertEqual(graph["headphones_ports_with_multiple_inputs"], [5])
        self.assertEqual(graph["active_sources_to_headphones"], [30, 31])
