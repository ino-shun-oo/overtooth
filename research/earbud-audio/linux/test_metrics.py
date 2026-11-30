import unittest

from metrics import android_metrics, pi_metrics, telemetry
from radio import count


class MetricsTest(unittest.TestCase):
    def test_submit_and_closed_stats(self):
        out = pi_metrics([
            "OTD_OPEN session=1",
            "OTD_TX session=1 stream=1 frame_ms=10 seq=0 age_us=13000 interval_us=0 queue=0",
            "OTD_TX session=1 stream=1 frame_ms=10 seq=1 age_us=18000 interval_us=10000 queue=1",
            "OTD_CLOSE session=1 reason=done submit=2 duration_us=100000 "
            "capture_gap=0 pcm_drop=1 tx_drop=0 expired=2 encode_err=0 xrun=1 blocked=6",
            "OTD_MEDIA_ROUTE codec=sbc",
        ])
        self.assertEqual(out["pi_submit_estimate_by_frame_ms"][10]["capture_to_kernel_submit_ms"]["max"], 18)
        self.assertEqual(out["pi_submit_estimate_by_frame_ms"][10]["at_most_30_ms"], 2)
        self.assertEqual(out["closed_session_counters"]["expired"], 2)
        self.assertEqual(out["a2dp_reported_codecs"], ["sbc"])

    def test_android_receive_and_reconnect(self):
        report = {
            "sessions": 1, "codec": {"frame_ms": 10}, "packets": 2, "missing_by_sequence": 1,
            "series_seq_sample_arrivalms": [[0, 0, 22, 1], [1, 160, 32, 1]],
            "pings_rtt_mid_pos": [[2, 50, 800]],
            "capture_to_speaker_s_ms": [[0.050, 45], [0.060, 45]],
            "link_losses": [{"audio_back_after_ms": 700}],
        }
        result = android_metrics(report)
        self.assertEqual(result["sequence_loss_pct"], 33.3333)
        self.assertEqual(result["android_receive_to_playout_estimate_ms"]["max"], 28)
        self.assertEqual(result["reconnect_ms"]["p95"], 700)
        report["sessions"] = 2
        self.assertIsNone(android_metrics(report)["android_receive_to_playout_estimate_ms"])

    def test_resource_units_and_hci_summary(self):
        rows = [
            {"seconds": 0, "temperature_c": 42, "throttled": "0x0",
             "units": {"unit": {"CPUUsageNSec": 0}}},
            {"seconds": 5, "temperature_c": 46, "throttled": "0x0",
             "units": {"unit": {"CPUUsageNSec": 1_000_000_000, "MemoryCurrent": 1_048_576}}},
        ]
        self.assertEqual(telemetry(rows)["cpu_pct_of_one_core"]["unit"]["max"], 20)
        self.assertEqual(telemetry(rows)["cgroup_memory_mib"]["unit"]["max"], 1)
        raw = ["> ACL Data RX:", "< HCI Command: Enhanced Setup Synchronous Connection (0x01)"]
        stats = count(raw)
        self.assertEqual(stats["acl_data"], 1)
        self.assertEqual(stats["sync_request"], 1)
        self.assertEqual(stats["sco_data"], 0)
