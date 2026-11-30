import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

from device_profiles import DUPLEX_BASE, ProbeReport, assess, load_profiles


class CompatibilityTest(unittest.TestCase):
    def setUp(self):
        self.profiles = load_profiles()

    def test_redmi_stock_withholds_concurrent_playback(self):
        report = ProbeReport(
            "M2349E1", "BES2600IHC3", "xiaomi-stock", "lab-fixture", "hardware",
            DUPLEX_BASE | {"hfp.uplink.8000"},
        )
        result = assess(self.profiles, report)
        self.assertEqual(result["status"], "matched")
        self.assertEqual(result["duplex"], "unverified")
        self.assertEqual(result["unrecognized_observations"], ["pcm.concurrent"])

    def test_wrong_soc_and_missing_revision_do_not_qualify(self):
        wrong_soc = ProbeReport("M2349E1", "BES2600WM", "xiaomi-stock", "r1", "hardware", DUPLEX_BASE)
        self.assertEqual(assess(self.profiles, wrong_soc)["status"], "unknown-device")
        lyrat = ProbeReport("ESP32-LyraT", "ESP32-WROVER-E", "esp-idf-lyrat", "4.2", "hardware", DUPLEX_BASE)
        self.assertEqual(assess(self.profiles, lyrat)["status"], "unverified-revision")
        absent_revision = ProbeReport("M2349E1", "BES2600IHC3", "xiaomi-stock", "", "hardware", DUPLEX_BASE)
        self.assertEqual(assess(self.profiles, absent_revision)["status"], "unverified-revision")

    def test_advertised_rates_do_not_stand_in_for_probe(self):
        report = ProbeReport("Overtooth Virtual Duplex", "SIM", "host-simulator", "1",
                             "synthetic", DUPLEX_BASE)
        result = assess(self.profiles, report)
        self.assertEqual(result["duplex"], "unverified")
        self.assertEqual(result["untested_declarations"], ["hfp.uplink.16000", "hfp.uplink.8000"])

    def test_explicit_plugin_enables_new_model_without_core_changes(self):
        with tempfile.TemporaryDirectory() as directory:
            plugin = Path(directory) / "new-earbud.toml"
            plugin.write_text(
                'schema = 1\nid = "new-earbud"\nmodel = "Test Model 2"\nsoc = "TESTSOC"\n'
                'backend = "adapter-v2"\nrevisions = ["a"]\n'
                'declared = ["a2dp.sink", "hfp.hf", "pcm.stereo", "pcm.concurrent", "hfp.uplink.8000"]\n'
                'update_path = "Synthetic fixture only."\n',
                encoding="utf-8",
            )
            report = ProbeReport("Test Model 2", "TESTSOC", "adapter-v2", "a", "synthetic",
                                 DUPLEX_BASE | {"hfp.uplink.8000"})
            self.assertEqual(assess(self.profiles, report)["status"], "unknown-device")
            self.assertEqual(assess(load_profiles([plugin]), report)["duplex"], "simulated")
            with self.assertRaisesRegex(ValueError, "duplicated"):
                load_profiles([plugin, plugin])

    def test_cli_labels_virtual_evidence(self):
        root = Path(__file__).resolve().parent
        completed = subprocess.run(
            [sys.executable, str(root / "device_profiles.py"),
             "--probe", str(root / "fixtures" / "virtual-duplex.toml")],
            check=True, capture_output=True, text=True,
        )
        report = json.loads(completed.stdout)
        self.assertEqual(report["profile"], "virtual-duplex")
        self.assertEqual(report["evidence"], "synthetic")
        self.assertEqual(report["duplex"], "simulated")


if __name__ == "__main__":
    unittest.main()
