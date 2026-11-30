from array import array
import math
from pathlib import Path
import sys
import tempfile
import unittest
import wave

from trial_audio import create_stimulus, score


def fixture(path, rate, channels, samples):
    data = array("h", samples)
    if sys.byteorder != "little":
        data.byteswap()
    with wave.open(str(path), "wb") as wav:
        wav.setparams((channels, 2, rate, len(samples) // channels, "NONE", ""))
        wav.writeframes(data.tobytes())


class OfflineAudioTest(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        root = Path(work.name)
        self.playback = root / "stereo.wav"
        self.mic = root / "mic.wav"
        create_stimulus(self.playback, "stereo", 1)
        rate = 8000
        fixture(self.mic, rate, 1, [round(1900 * math.sin(math.tau * 1230 * n / rate)) for n in range(rate)])

    def test_independent_stereo_and_voice_pass(self):
        result = score(self.playback, self.mic, 0.1, 0, 8, -52, 12)
        self.assertTrue(result["all_windows_passed"])
        self.assertEqual(result["simultaneous"], 8)

    def test_mono_does_not_pass(self):
        with wave.open(str(self.playback), "rb") as playback:
            pcm = array("h", playback.readframes(48000))
            if sys.byteorder != "little":
                pcm.byteswap()
        mono = [(left + right) // 2 for left, right in zip(pcm[::2], pcm[1::2])]
        fixture(self.playback, 48000, 2, [sample for value in mono for sample in (value, value)])
        result = score(self.playback, self.mic, 0, 0, 8, -52, 12)
        self.assertEqual(result["stereo"], 0)
        self.assertEqual(result["mic"], 8)
        self.assertFalse(result["all_windows_passed"])

    def test_mic_dropout_is_separate_from_stereo(self):
        rate = 8000
        fixture(self.mic, rate, 1, [0] * rate)
        result = score(self.playback, self.mic, 0, 0, 8, -52, 12)
        self.assertEqual(result["stereo"], 8)
        self.assertEqual(result["longest_gap_windows"], 8)

    def test_short_capture_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "common interval"):
            score(self.playback, self.mic, 0.5, 0, 8, -52, 12)

    def test_generator_does_not_overwrite(self):
        with self.assertRaises(FileExistsError):
            create_stimulus(self.playback, "stereo", 1)


if __name__ == "__main__":
    unittest.main()
