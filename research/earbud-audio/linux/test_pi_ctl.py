from contextlib import redirect_stdout
import io
import json
import os
from pathlib import Path
from subprocess import CompletedProcess
import tempfile
import unittest
from unittest.mock import patch

import pi_ctl
from test_route import obj


class LogTest(unittest.TestCase):
    def setUp(self):
        temporary = self.enterContext(tempfile.TemporaryDirectory())
        self.enterContext(patch.object(pi_ctl, "STATE", Path(temporary)))
        self.enterContext(patch.object(pi_ctl.os, "getuid", return_value=1000, create=True))
        self.run_subprocess = self.enterContext(patch.object(pi_ctl.subprocess, "run"))

    def test_legacy_unit_falls_back_to_readable_system_journal(self):
        self.run_subprocess.side_effect = [CompletedProcess([], 1, "", "No journal files were found."),
                                           CompletedProcess([], 0, "OTD_MEDIA_ROUTE codec=sbc\n", "")]
        media = pi_ctl.MEDIA_UNIT
        self.assertEqual(pi_ctl.collect_logs((media,)), ("OTD_MEDIA_ROUTE codec=sbc\n", []))
        first, second = (call.args[0] for call in self.run_subprocess.call_args_list)
        self.assertIn(f"--user-unit={media}", first)
        self.assertNotIn("--user", second)
        self.assertIn(f"_SYSTEMD_USER_UNIT={media}", second)
        self.assertIn("_UID=1000", second)

    def test_empty_journal_preserves_the_reason(self):
        self.run_subprocess.side_effect = [CompletedProcess([], 1, "", "No journal files were found.\n"),
                                           CompletedProcess([], 0, "-- No entries --\n", "")]
        records, missing = pi_ctl.collect_logs((pi_ctl.MEDIA_UNIT,))
        self.assertFalse(records)
        self.assertIn("No journal files were found.", missing[0])

    def test_file_tail_and_measurement_offset_share_the_same_private_log(self):
        unit = pi_ctl.MIC_UNIT
        path = pi_ctl.unit_log(unit)
        path.parent.mkdir()
        path.write_bytes(b"OTD_READY\n" * 7000)
        offset = pi_ctl.log_offset(unit)
        with path.open("ab") as log:
            log.write(b"OTD_OPEN peer=AA_BB_CC_DD_EE_FF\n")
        self.assertEqual(len(pi_ctl.collect_logs((unit,))[0].splitlines()), 80)
        self.assertEqual(pi_ctl.collect_logs((unit,), "today", {unit: offset}),
                         ("OTD_OPEN peer=[address]\n", []))
        self.run_subprocess.assert_not_called()

    def test_start_uses_local_log_and_leaves_an_active_unit_alone(self):
        unit = pi_ctl.MIC_UNIT
        with patch.object(pi_ctl, "unit_active", side_effect=[False, True]), redirect_stdout(io.StringIO()):
            self.assertEqual(pi_ctl.start_unit(unit, "_uplink"), 0)
            self.assertIsNone(pi_ctl.start_unit(unit, "_uplink"))
        path = pi_ctl.unit_log(unit)
        self.assertTrue(path.is_file())
        self.run_subprocess.assert_called_once()
        self.assertIn(f"--property=StandardOutput=append:{path}", self.run_subprocess.call_args.args[0])

    def test_wait_mic_ignores_ready_from_an_earlier_invocation(self):
        path = pi_ctl.unit_log(pi_ctl.MIC_UNIT)
        path.parent.mkdir()
        path.write_bytes(b"OTD_READY old\n")

        def append_ready(_duration):
            with path.open("ab") as log:
                log.write(b"OTD_READY draft=1 wire_version=0\n")

        stdout = io.StringIO()
        with (patch.object(pi_ctl, "unit_active", return_value=True),
              patch.object(pi_ctl.time, "sleep", side_effect=append_ready) as sleep, redirect_stdout(stdout)):
            pi_ctl.wait_mic_ready(pi_ctl.log_offset(pi_ctl.MIC_UNIT))
        sleep.assert_called_once()
        self.assertEqual(stdout.getvalue(), "OTD_READY draft=1 wire_version=0\n")

    def test_wait_mic_reports_registration_error_and_exit(self):
        failure = "OTD_REGISTER_FAILED AlreadyExists"
        with patch.object(pi_ctl, "read_unit_log", return_value=failure + "\n"):
            with self.assertRaisesRegex(RuntimeError, failure):
                pi_ctl.wait_mic_ready(0)
        with patch.object(pi_ctl, "unit_active", return_value=False):
            with self.assertRaisesRegex(RuntimeError, "exited before it was ready"):
                pi_ctl.wait_mic_ready(0)


class MediaInspectTest(unittest.TestCase):
    def test_aac_restart_keeps_sbc_running_when_the_private_plugin_is_stale(self):
        with tempfile.TemporaryDirectory() as temporary:
            state = Path(temporary)
            aac = state / "aac"
            plugin = aac / "spa" / "bluez5" / pi_ctl.AAC_LIBRARY
            plugin.parent.mkdir(parents=True)
            plugin.touch()
            (aac / "ready").write_text("1.4.2-1\n", encoding="ascii")
            with (patch.object(pi_ctl, "STATE", state),
                  patch.object(pi_ctl, "stock_aac", return_value=None),
                  patch.object(pi_ctl, "installed_pipewire_version", return_value="1.4.2-1+rpt5"),
                  patch.object(pi_ctl.sys, "argv", ["pi_ctl.py", "restart", "duplex", "--codec", "aac"]),
                  patch.object(pi_ctl, "stop_units") as stop_units,
                  patch.object(pi_ctl, "start") as start,
                  patch.object(pi_ctl.sys, "stderr", io.StringIO())):
                self.assertEqual(pi_ctl.main(), 1)
                stop_units.assert_not_called()
                start.assert_not_called()
                (aac / "ready").write_text("1.4.2-1+rpt5\n", encoding="ascii")
                self.assertEqual(pi_ctl.main(), 0)
                stop_units.assert_called_once_with(resume_existing=False)
                start.assert_called_once_with("duplex", "aac", False, False)

    def test_a2dp_sink_roles_do_not_register_a_headset_profile(self):
        for codec, choices in (("sbc", "sbc"), ("aac", "sbc aac")):
            config = pi_ctl.wireplumber_config(codec)
            self.assertIn("bluez5.roles = [ a2dp_sink ]", config)
            self.assertIn(f"bluez5.codecs = [ {choices} ]", config)
            self.assertIn('factory.name = "api.bluez5.a2dp.source"', config)
            self.assertIn('api.bluez5.profile = "a2dp-source"', config)
            self.assertIn('bluez5.media-source-role = "input"', config)

    @staticmethod
    def snapshot():
        source = obj(1, "Node", **{"media.class": "Audio/Source", "node.name": "bluez_input.abc123abc123",
                                  "api.bluez5.codec": "sbc"})
        sink = obj(2, "Node", **{"media.class": "Audio/Sink", "node.name": "alsa_output.analog",
                                "alsa.card_name": "Headphones"})
        return [source, sink] + [
            {"type": "PipeWire:Interface:Link", "info": {
                "output-node-id": start, "input-node-id": end, "state": state}}
            for start, end, state in [(1, 5, "active"), (1, 5, "active"), (1, 5, "paused"),
                                      (6, 2, "active"), (6, 2, "active"), (6, 3, "active")]
        ]

    def test_graph_counts_active_links_for_the_enrolled_phone_and_named_output(self):
        self.assertEqual(pi_ctl.active_media_links(self.snapshot(), "abc123abc123"), ("sbc", 2, 2))
        self.assertEqual(pi_ctl.active_media_links(self.snapshot(), "abc123abc124"), ("unknown", 0, 0))

    def test_inspect_targets_the_private_socket_and_normalizes_the_enrolled_peer(self):
        with tempfile.TemporaryDirectory() as runtime:
            private = Path(runtime) / "otd-p4-test"
            private.mkdir()
            result = CompletedProcess([], 0, "MainPID=123\nActiveState=active\nStandardOutput=journal\n", "")
            graph = CompletedProcess([], 0, json.dumps(self.snapshot()), "")
            stdout = io.StringIO()
            with (patch.dict(os.environ, {"XDG_RUNTIME_DIR": runtime, "PIPEWIRE_RUNTIME_DIR": runtime,
                                          "PIPEWIRE_REMOTE": "pipewire-0"}),
                  patch.object(Path, "is_socket", return_value=True),
                  patch.object(pi_ctl, "systemctl", return_value=result),
                  patch.object(pi_ctl, "enrolled", return_value="/org/bluez/hci0/dev_AB_C1_23_AB_C1_23"),
                  patch.object(pi_ctl, "command", return_value=graph) as command,
                  redirect_stdout(stdout)):
                (private / "pipewire-0").touch()
                pi_ctl.inspect_media()
            self.assertEqual(command.call_args.kwargs["env"]["PIPEWIRE_RUNTIME_DIR"], str(private))
            self.assertIn("shell_targets_overtooth=no", stdout.getvalue())
            self.assertIn("codec=sbc bt_output_links=2 headphones_input_links=2", stdout.getvalue())
            self.assertNotIn("AB_C1_23", stdout.getvalue())
