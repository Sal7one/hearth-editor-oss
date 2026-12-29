"""Host-only tests. Run python3 -m unittest discover -s scripts -p test_video_smoke.py."""
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import Mock
import xml.etree.ElementTree as ET

import video_smoke as smoke


def tree(*labels, package=smoke.APP):
    root = ET.Element("hierarchy")
    for label in labels:
        ET.SubElement(root, "node", text=label, package=package,
                      bounds="[10,20][50,60]", enabled="true", clickable="true")
    return root


class VideoSmokeTest(unittest.TestCase):
    def test_only_new_pid_filtered_playback_lines_are_measured(self):
        old = "1.000 D CraftTiming: playback ms=3200 frames=42"
        unrelated = "2.000 D CraftTiming: photo=false operation=PREPARING ms=300"
        current = "3.000 D CraftTiming: playback ms=3000 frames=80"
        self.assertIsNone(smoke.new_timing({old}, [old, unrelated]))
        result = smoke.new_timing({old}, [old, unrelated, current])
        self.assertEqual(result, {"playback_ms": 3000, "frame_callbacks": 80,
                                  "callbacks_per_second": 26.67})
        with self.assertRaises(RuntimeError):
            smoke.new_timing(set(), [old, current])
        with self.assertRaises(RuntimeError):
            smoke.new_timing(set(), ["playback ms=0 frames=0"])

    def test_no_taps_on_ambiguous_disabled_or_foreign_controls(self):
        phone = smoke.Phone("emulator-9999")
        phone.shell = Mock()
        with self.assertRaises(RuntimeError):
            smoke.find(tree("Play", "Play"), "Play")
        with self.assertRaises(RuntimeError):
            smoke.package(tree("Play", package="foreign"))
        with self.assertRaises(RuntimeError):
            phone.tap(tree("Play", package="foreign")[0])
        disabled = tree("Play")[0]
        disabled.set("enabled", "false")
        with self.assertRaises(RuntimeError):
            phone.tap(disabled)
        phone.shell.assert_not_called()

    def test_save_rejects_wrong_name_destination_or_dialog(self):
        picker = tree("Downloads", "QA.mp4", "SAVE", package="com.android.documentsui")
        picker[1].set("class", "android.widget.EditText")
        self.assertIs(smoke.save_button(picker, "QA.mp4"), picker[2])
        with self.assertRaises(RuntimeError):
            smoke.save_button(picker, "Another.mp4")
        picker[0].set("text", "Other")
        with self.assertRaises(RuntimeError):
            smoke.save_button(picker, "QA.mp4")
        with self.assertRaises(RuntimeError):
            smoke.save_button(tree("Replace", "Cancel", package="com.android.documentsui"), "QA.mp4")

    def test_bench_tap_and_log_read_do_not_clear_logs(self):
        phone = smoke.Phone("emulator-9999")
        phone.ui = Mock(return_value=tree("screen.craft.video", "QA.mp4", "0:00.00", "Play"))
        phone.shell = Mock(side_effect=["123", ""])
        phone.adb = Mock(side_effect=["", "2.000 D CraftTiming: playback ms=3110 frames=69"])
        self.assertEqual(phone.play("QA.mp4", True)["frame_callbacks"], 69)
        phone.shell.assert_called_with("input", "tap", "30", "40")
        phone.adb.assert_called_with("logcat", "--pid=123", "-d", "-v", "epoch", "-s", "CraftTiming:D")

    def test_export_taps_expected_destination_then_pulls_saved_file(self):
        phone = smoke.Phone("emulator-9999")
        editor = tree("screen.craft.video", "QA.mp4", "Play", "Export")
        export = tree("screen.craft.export", "craft.export.submit")
        picker = tree("Downloads", "QA.mp4", "Save", package="com.google.android.documentsui")
        picker[1].set("class", "android.widget.EditText")
        saved = tree("screen.craft.export", "Export saved")
        phone.ui = Mock(side_effect=[editor, export, picker, saved])
        phone.shell = Mock()
        phone.adb = Mock()
        phone.export("QA.mp4", Path("local"))
        self.assertEqual(phone.shell.call_count, 5)
        phone.adb.assert_called_once_with("pull", "/sdcard/Download/QA.mp4", "local/export.mp4")

    def test_fixture_decodes_and_missing_audio_is_refused(self):
        self.assertEqual(smoke.verify(smoke.CLIP)["video"]["nb_read_frames"], "90")
        with tempfile.TemporaryDirectory() as folder:
            silent = Path(folder) / "silent.mp4"
            subprocess.run(["ffmpeg", "-nostdin", "-v", "error", "-i", str(smoke.CLIP),
                            "-c:v", "copy", "-an", str(silent)], check=True)
            with self.assertRaisesRegex(RuntimeError, "AAC"):
                smoke.verify(silent)

    def test_blank_or_silent_tracks_are_refused_even_if_metadata_matches(self):
        with tempfile.TemporaryDirectory() as folder:
            for is_blank in (False, True):
                target = Path(folder) / ("blank.mp4" if is_blank else "quiet.mp4")
                flags = ["-vf", "drawbox=color=black:t=fill", "-c:a", "copy"] if is_blank else [
                    "-af", "volume=0", "-c:v", "copy",
                ]
                subprocess.run(["ffmpeg", "-nostdin", "-v", "error", "-i", str(smoke.CLIP),
                                *flags, str(target)], check=True)
                with self.assertRaisesRegex(RuntimeError, "pictures" if is_blank else "silence"):
                    smoke.verify(target)
