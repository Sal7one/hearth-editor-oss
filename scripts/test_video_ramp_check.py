"""The ramp acceptance check must detect both a no-op and unchanged linked sound."""
from pathlib import Path
import unittest
from unittest.mock import patch

import video_ramp_check as ramp


class RampOutputTest(unittest.TestCase):
    def setUp(self):
        self.clip = [bytes([i * 2]) for i in range(90)]
        # Ground truth at 0.3 s intervals, rounded to whole source frames.
        self.edited = list(self.clip)
        self.edited[::9] = [self.clip[i] for i in (0, 2, 6, 10, 16, 24, 34, 46, 60, 74)]

    def check(self, frames, speeds):
        pcm = bytearray([128]) * 24000
        for start, hz in zip((1200, 4400, 7800, 11200, 14500, 17800, 21000), speeds):
            for i in range(1600):
                pcm[start+i] = 140 if (i * hz) % 8000 >= 4000 else 116
        streams = {s: {"duration": "3.00"} for s in ("video", "audio")}
        with patch.object(ramp, "verify", return_value=streams), \
                patch.object(ramp, "frames", side_effect=[self.clip, frames]), \
                patch.object(ramp, "decode", return_value=pcm):
            return ramp.check_ramp(Path("export.mp4"))

    def test_rising_pitch_and_trajectory(self):
        pitches = [120, 200, 300, 440, 540, 640, 740]
        self.assertEqual(self.check(self.edited, pitches)["pitch_hz"], pitches)

    def test_linear_video_rejected(self):
        with self.assertRaisesRegex(RuntimeError, "speed curve"):
            self.check(self.clip, [440] * 7)

    def test_unretimed_audio_rejected(self):
        with self.assertRaisesRegex(RuntimeError, "rising pitch"):
            self.check(self.edited, [440] * 7)


if __name__ == "__main__":
    unittest.main()
