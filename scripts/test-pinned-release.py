#!/usr/bin/env python3
"""Offline checks for the prebuilt Android route. Run python3 scripts/test-pinned-release.py."""
from contextlib import redirect_stdout
import hashlib
import io
import json
import os
from pathlib import Path
import re
import runpy
import shlex
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch
from zipfile import ZipFile


ROOT = Path(__file__).resolve().parents[1]
SCRIPTS = ROOT / "scripts"

# Independent evidence for v0.1.4-arm64. These are the published APK digest, the
# APK's version-control-info.textproto revision, and the engine pins at that commit.
APK_HASH = "22a10c0970bd6a2e4e6c212f085f1b2c7b6c504d2ce8d3a88c5f9fef67216f3e"
REVISION = "0229650a921fbbcc4b786262fbbf938b5af4a3a4"
ENGINES = {
    "filmcraft": "036b331dd0c43831a0eb3bd59912b883eaa4396c",
    "photocraft": "958f3b26c061b8512b6425cbbeb0fd0fee932d94",
}


class PinnedReleaseTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.work = Path(temporary.name) / "work"
        self.apk = self.work.parent / "fixture.apk"
        self.helper = runpy.run_path(str(SCRIPTS / "github-craft-debug.py"))
        self.release = self.helper["release_library"]
        override = patch.dict(os.environ, HEARTH_PINNED_APK=str(self.apk))
        override.start()
        self.addCleanup(override.stop)
        # Run the real local checker in process. Reject any download or build command.
        checker = runpy.run_path(str(SCRIPTS / "check-android-apk.py"))["check"]

        self.checker = checker

        def local_check(*command):
            self.assertEqual(command, (sys.executable, SCRIPTS / "check-android-apk.py", self.apk.resolve(), REVISION))
            with redirect_stdout(io.StringIO()):
                checker(*command[-2:])

        self.check = Mock(side_effect=local_check)
        isolated = patch.dict(self.release.__globals__, WORK=self.work, run=self.check)
        isolated.start()
        self.addCleanup(isolated.stop)

    def test_workflow_and_debug_helper_use_the_same_release(self):
        self.assertEqual(self.helper["TAG"], "v0.1.4-arm64")
        self.assertEqual(self.helper["ASSET"], "hearth-editor-v0.1.4-arm64-release.apk")
        self.assertEqual(self.helper["SHA256"], APK_HASH)
        self.assertEqual(self.helper["SOURCE_REVISION"], REVISION)
        self.assertEqual(self.helper["REPO"], "Sal7one/hearth-editor-oss")
        workflow = (ROOT / ".github/workflows/build-android.yml").read_text()
        commands = re.findall(r"^\s*gh release download (.+)$", workflow.replace("\\\n", " "), re.M)
        self.assertEqual(len(commands), 1)
        args = shlex.split(commands[0])
        self.assertEqual(args[0], self.helper["TAG"])
        self.assertEqual(args[args.index("--repo") + 1], self.helper["REPO"])
        self.assertEqual(args[args.index("--pattern") + 1], self.helper["ASSET"])
        self.assertIn("HEARTH_PINNED_APK=" + args[args.index("--output") + 1], workflow)
        self.assertIn("python3 scripts/prepare-pinned-release.py", workflow)

    def test_release_preparation_uses_the_same_verifier_with_d3(self):
        load = runpy.run_path
        extract = Mock(return_value=self.work / "libhearth_craft.so")
        generate = Mock()
        with patch("runpy.run_path", return_value={"release_library": extract, "generate_bindings": generate}) as source:
            with redirect_stdout(io.StringIO()):
                load(str(SCRIPTS / "prepare-pinned-release.py"), run_name="__main__")
        source.assert_called_once_with(str(SCRIPTS / "github-craft-debug.py"))
        extract.assert_called_once_with(True)
        generate.assert_called_once_with(extract.return_value)

    def test_pinned_engine_revisions_are_distinct_from_the_source_build_path(self):
        lock = json.loads((ROOT / "backends/craft/sources.lock.json").read_text())
        app = (ROOT / "app/build.gradle.kts").read_text()
        self.assertIn('if (project.extra.has("hearthPinnedCraft")) "release014Revision" else "revision"', app)
        self.assertIn("source[key]", app)
        for engine, revision in ENGINES.items():
            with self.subTest(engine=engine):
                sources = [row for row in lock["sources"] if row["id"] == engine]
                self.assertEqual([row["release014Revision"] for row in sources], [revision])
                self.assertIn(f'buildConfigField("String", "{engine.upper()}_REVISION", craftRevision("{engine}"))', app)
        for init in (SCRIPTS / "pinned-release.gradle", self.helper["write_init"](), self.helper["write_init"](True)):
            self.assertIn("if (p.path in [':app', ':core-craft']) p.ext.hearthPinnedCraft = true", init.read_text())

    def fixture(self, revision=REVISION, abi="arm64-v8a"):
        # Minimal ZIP headers understood by check-android-apk.py. No binaries are executed.
        with ZipFile(self.apk, "w") as archive:
            archive.writestr("META-INF/version-control-info.textproto", f'revision: "{revision}"')
            for name in ("hearth_craft", "hearth_craft_extras", "hearth_d3", "hearth_photo",
                         "hearth_photo_binding", "llama", "mtmd", "litertlm_jni"):
                archive.writestr(f"lib/{abi}/lib{name}.so", b"\x7fELF\x02\x01" + bytes(10) + b"\x03\x00\xb7\x00")
        return hashlib.sha256(self.apk.read_bytes()).hexdigest()

    def test_wrong_hash_fails_before_inspection_or_extraction(self):
        self.fixture()
        with self.assertRaisesRegex(SystemExit, "Unexpected SHA-256"):
            self.release(True)
        self.check.assert_not_called()
        self.assertEqual(list(self.work.iterdir()), [])

    def test_matching_fixture_hash_does_not_bypass_revision_or_abi_checks(self):
        for revision, abi, reason in (("0" * 40, "arm64-v8a", "incorrect APK revision"),
                                      (REVISION, "x86_64", "Missing libraries")):
            with self.subTest(revision=revision, abi=abi):
                digest = self.fixture(revision, abi)
                with patch.dict(self.release.__globals__, SHA256=digest), self.assertRaisesRegex(SystemExit, reason):
                    self.release()
                self.assertEqual(list(self.work.iterdir()), [])

    def test_unreviewed_litert_library_rejected_even_with_matching_apk_hash(self):
        with patch.dict(self.release.__globals__, SHA256=self.fixture()), self.assertRaisesRegex(SystemExit, "LiteRT-LM"):
            self.release()
        self.assertEqual(list(self.work.iterdir()), [])

    def test_validated_debug_fixture_extracts_only_craft(self):
        apk_hash = self.fixture()
        with ZipFile(self.apk) as archive:
            digest = hashlib.sha256(archive.read("lib/arm64-v8a/liblitertlm_jni.so")).hexdigest()
        with patch.dict(self.release.__globals__, SHA256=apk_hash), patch.dict(self.checker.__globals__, LITERT_SHA256=digest):
            craft = self.release()
        self.check.assert_called_once()
        self.assertEqual(craft, self.work / "lib/arm64-v8a/libhearth_craft.so")
        self.assertEqual(list(self.work.rglob("*.so")), [craft])


if __name__ == "__main__":
    unittest.main()
