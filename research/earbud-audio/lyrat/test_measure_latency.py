import unittest

from measure_latency import analyze


class LatencyTest(unittest.TestCase):
    def test_mixed_records(self):
        trace = [
            "I BT: OTD_TX age_est_us=12000 frame_ms=10 seq=65535",
            "I BT: OTD_DONE age_est_us=16500",
            "I BT: OTD_TX age_est_us=30000 frame_ms=10 seq=0",
            "I BT: OTD_TX age_est_us=31000 frame_ms=10 seq=1",
            "I BT: OTD_TX age_est_us=42000 frame_ms=40 seq=0",
            "I BT: otd_stop missed=2 pcm_drop=1 tx_drop=0 expired=3 encode_error=0",
            "I BT: otd_stop missed=2 pcm_drop=0 tx_drop=1 expired=1 encode_error=0",
        ]
        actual = analyze(trace)
        self.assertEqual(actual["submit_by_frame_ms"][10]["within_threshold"], 2)
        self.assertEqual(actual["submit_by_frame_ms"][10]["p95_us"], 31000)
        self.assertEqual(actual["submit_by_frame_ms"][40]["within_threshold"], 0)
        self.assertEqual(actual["spp_completion_estimate"]["max_us"], 16500)
        self.assertEqual(actual["closed_sessions"], 2)
        self.assertEqual(actual["session_counters"]["expired"], 4)

    def test_ignores_unrelated_log_text(self):
        result = analyze(["boot", "OTD_TX broken"])
        self.assertEqual(result["submit_by_frame_ms"], {})
        self.assertIsNone(result["spp_completion_estimate"])


if __name__ == "__main__":
    unittest.main()
