import json
import unittest

from media_diag import bluez_report, graph_report
from test_route import obj


class MediaDiagnosticTest(unittest.TestCase):
    def test_bluez_reports_transport_states_without_addresses_or_configuration(self):
        path = "/org/bluez/hci0/dev_AB_C1_23_AB_C1_23"
        transport = {"org.bluez.MediaTransport1": {
            "Device": {"type": "o", "data": path},
            "State": {"type": "s", "data": "pending"},
            "UUID": {"type": "s", "data": "0000110b-0000-1000-8000-00805f9b34fb"},
            "Codec": {"type": "y", "data": 0},
            "Configuration": {"type": "ay", "data": [15, 31]},
        }}
        payload = {"type": "a{oa{sa{sv}}}", "data": [{
            path: {"org.bluez.Device1": {"Address": {"type": "s", "data": "AB_C1_23_AB_C1_23"},
                   "Paired": {"type": "b", "data": True}, "Alias": {"type": "s", "data": "EXAMPLE ALIAS"}}},
            path + "/sep1/fd0": transport,
        }]}
        snapshot = bluez_report(payload, path)
        self.assertTrue(snapshot["enrolled_android"]["identity_matches_registration"])
        self.assertEqual(snapshot["transports"][0]["state"], "pending")
        self.assertEqual(snapshot["transports"][0]["codec"], "sbc")
        self.assertTrue(snapshot["transports"][0]["enrolled_peer"])
        text = json.dumps(snapshot)
        for private in ("AB_C1_23", "EXAMPLE ALIAS", "Configuration", "/sep1/fd0"):
            self.assertNotIn(private, text)

    def test_graph_reports_wrong_node_role_separately_from_missing_output(self):
        source = obj(1, "Node", **{"media.class": "Stream/Output/Audio", "node.name": "bluez_input.abc123abc123.2",
                                   "api.bluez5.profile": "a2dp-source", "api.bluez5.codec": "sbc",
                                   "factory.name": "api.bluez5.a2dp.source", "device.id": 4})
        sink = obj(2, "Node", **{"media.class": "Audio/Sink", "node.name": "alsa_output.analog", "alsa.card": 3})
        port = obj(3, "Port", **{"audio.channel": "FL", "node.id": 1})
        port["info"]["direction"] = "output"
        device = obj(4, "Device", **{"device.name": "bluez_card.abc123abc123", "api.bluez5.address": "AB_C1_23_AB_C1_23"})
        device["info"]["params"] = {"Profile": [{"index": 1, "name": "a2dp-source"}],
                                    "EnumProfile": [{"index": 0, "name": "off"}, {"index": 1, "name": "a2dp-source"}]}
        link = obj(5, "Link")
        link["info"].update({"output-node-id": 1, "output-port-id": 3, "input-node-id": 2,
                             "input-port-id": 8, "state": "active"})
        snapshot = graph_report([source, sink, port, device, link], "abc123abc123", "3")
        self.assertFalse(snapshot["routing"]["route_match"])
        self.assertEqual(snapshot["routing"]["enrolled_a2dp_stream_nodes"], [1])
        self.assertEqual(snapshot["routing"]["headphones_sink_nodes"], [2])
        self.assertEqual(snapshot["ports"][0]["channel"], "FL")
        self.assertEqual(snapshot["links"][0]["input_port_id"], 8)
        self.assertEqual(snapshot["devices"][0]["current_profiles"][0]["name"], "a2dp-source")
        self.assertNotIn("abc123abc123", json.dumps(snapshot))
