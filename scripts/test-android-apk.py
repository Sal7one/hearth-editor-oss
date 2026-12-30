#!/usr/bin/env python3
"""Offline checks for the full Android release verifier."""
from contextlib import redirect_stdout
from hashlib import sha256
from io import BytesIO, StringIO
from pathlib import Path
import runpy
import unittest
from unittest.mock import patch
from zipfile import ZipFile

CHECK = runpy.run_path(str(Path(__file__).with_name("check-android-apk.py")))["check"]
REVISION = "a" * 40
ARM64 = b"\x7fELF\x02\x01" + bytes(10) + b"\x03\x00\xb7\x00"


class ReleaseTest(unittest.TestCase):
    def fixture(self, abi="arm64-v8a", missing=None, litert=ARM64, header=ARM64):
        result = BytesIO()
        with ZipFile(result, "w") as z:
            z.writestr("META-INF/version-control-info.textproto", f'revision: "{REVISION}"')
            for name in ("hearth_craft", "hearth_craft_extras", "hearth_photo", "hearth_photo_binding",
                         "hearth_d3", "llama", "llama-common", "mtmd", "ggml-base", "ggml",
                         "ggml-opencl", "ggml-vulkan", "litertlm_jni",
                         *(f"ggml-cpu-android_armv{x}" for x in ("8.0_1", "8.2_1", "8.2_2", "8.6_1", "9.0_1", "9.2_1", "9.2_2"))):
                if name != missing:
                    z.writestr(f"lib/{abi}/lib{name}.so", litert if name == "litertlm_jni" else header)
        return result

    def verify(self, apk, revision=REVISION):
        # Synthetic ELF headers exercise the package checks. CI inspects real D3 symbols.
        with patch.dict(CHECK.__globals__, LITERT_SHA256=sha256(ARM64).hexdigest(),
                        verify_d3_jni=lambda data: self.assertEqual(data, ARM64)), redirect_stdout(StringIO()):
            CHECK(apk, revision)

    def test_full_release(self):
        self.verify(self.fixture())

    def test_wrong_revision(self):
        for revision in ("0" * 40, REVISION[:-1]):
            with self.assertRaisesRegex(SystemExit, "incorrect APK revision"):
                self.verify(self.fixture(), revision)

    def test_wrong_abi(self):
        with self.assertRaisesRegex(SystemExit, "Missing libraries"):
            self.verify(self.fixture(abi="x86_64"))

    def test_incorrect_elf_header(self):
        with self.assertRaisesRegex(SystemExit, "Unexpected ABI"):
            self.verify(self.fixture(header=b"invalid"))

    def test_missing_engine_or_gpu(self):
        for name in ("hearth_craft", "hearth_photo", "ggml-opencl", "ggml-vulkan", "ggml-cpu-android_armv9.2_2"):
            with self.subTest(name=name), self.assertRaisesRegex(SystemExit, "Missing libraries"):
                self.verify(self.fixture(missing=name))

    def test_missing_litert(self):
        with self.assertRaisesRegex(SystemExit, "LiteRT-LM"):
            self.verify(self.fixture(missing="litertlm_jni"))

    def test_unreviewed_litert(self):
        with self.assertRaisesRegex(SystemExit, "LiteRT-LM"):
            self.verify(self.fixture(litert=ARM64 + b"changed"))


if __name__ == "__main__":
    unittest.main()
