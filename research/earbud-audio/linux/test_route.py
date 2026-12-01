import unittest

from route import find_route, route_identity


def obj(index, kind, **props):
    return {"id": index, "type": f"PipeWire:Interface:{kind}", "info": {"props": props}}


class RouteTest(unittest.TestCase):
    def test_enrolled_peer_wired_card_and_static_alias(self):
        source = obj(1, "Node", **{"media.class": "Audio/Source", "node.name": "bluez_input.other.0",
                                  "device.id": "5", "api.bluez5.codec": "aac"})
        sink = obj(2, "Node", **{"media.class": "Audio/Sink", "node.name": "alsa_output.headphone",
                                "alsa.card": "8"})
        device = obj(5, "Device", **{"api.bluez5.address": "abc123abc123"})
        self.assertEqual(find_route([source, sink, device], "abc123abc123", "Headphones", "8"),
                         ("bluez_input.other.0", "alsa_output.headphone", "aac"))
        self.assertIsNone(find_route([source, sink, device], "abc123abc122", "Headphones", "8"))

    def test_reject_duplicate_output_and_wrong_codec(self):
        source = obj(1, "Node", **{"media.class": "Audio/Source", "node.name": "bluez_input.abc123abc123",
                                  "api.bluez5.codec": "sbc"})
        sink_props = {"media.class": "Audio/Sink", "node.name": "alsa_output.analog",
                      "alsa.card_name": "Headphones"}
        sink = obj(2, "Node", **sink_props)
        self.assertEqual(find_route([source, sink], "abc123abc123", "Headphones"),
                         ("bluez_input.abc123abc123", "alsa_output.analog", "sbc"))
        self.assertIsNone(find_route([source, sink, obj(3, "Node", **sink_props)], "abc123abc123", "Headphones"))
        source["info"]["props"]["api.bluez5.codec"] = "msbc"
        self.assertIsNone(find_route([source, sink], "abc123abc123", "Headphones"))

    def test_a2dp_factory_and_enrolled_identity(self):
        source = obj(1, "Node", **{"media.class": "Stream/Output/Audio", "node.name": "bluez_input.abc123abc123.2",
                                  "api.bluez5.profile": "a2dp-source", "api.bluez5.codec": "sbc",
                                  "factory.name": "api.bluez5.a2dp.source", "device.id": 3})
        sink = obj(2, "Node", **{"media.class": "Audio/Sink", "node.name": "alsa_output.analog",
                                "api.alsa.pcm.card": 3})
        device = obj(3, "Device", **{"api.bluez5.address": "AB_C1_23_AB_C1_23"})
        graph = [source, sink, device]
        peer = "abc123abc123"
        self.assertIsNone(find_route(graph, peer, "Headphones", "3"))
        source["info"]["props"]["media.class"] = "Audio/Source"
        route = find_route(graph, peer, "Headphones", "3")
        self.assertEqual(route, ("bluez_input.abc123abc123.2", "alsa_output.analog", "sbc"))
        self.assertEqual(route_identity(graph, route), (1, 2))
        source["info"]["props"]["object.serial"] = 22
        self.assertEqual(route_identity(graph, route), (22, 2))
        source["info"]["props"]["api.bluez5.address"] = "AB_C1_23_AB_C1_24"
        self.assertIsNone(find_route(graph, peer, "Headphones", "3"))
        del source["info"]["props"]["api.bluez5.address"]
        source["info"]["props"]["factory.name"] = "api.bluez5.sco.source"
        self.assertIsNone(find_route(graph, peer, "Headphones", "3"))
