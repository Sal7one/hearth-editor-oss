"""Exercise the release packaging guard with small, synthetic APKs."""
import hashlib
from io import BytesIO
from pathlib import Path
import runpy
import unittest
import warnings
from zipfile import ZipFile

check_apk = runpy.run_path(str(Path(__file__).with_name("check-release-notices.py")))["check_apk"]
NAME = "assets/notices/hearth/engine-assets/font.txt"
DATA = b"Example font license"


def verify(entries):
    buf = BytesIO()
    with ZipFile(buf, "w") as apk, warnings.catch_warnings():
        warnings.filterwarnings("ignore", message="Duplicate name:.*", category=UserWarning)
        for name, data in entries:
            apk.writestr(name, data)
    check_apk(buf, {NAME: hashlib.sha256(DATA).hexdigest()})


class PackagingTest(unittest.TestCase):
    def test_exact(self):
        verify([(NAME, DATA)])

    def test_missing_changed_flattened_duplicate_or_stale(self):
        for entries in ([], [(NAME, b"changed")], [(NAME.replace("engine-assets/", ""), DATA)],
                        [(NAME, DATA)] * 2, [(NAME, DATA), (NAME + ".old", DATA)]):
            with self.subTest(entries=entries), self.assertRaises(SystemExit):
                verify(entries)


if __name__ == "__main__":
    unittest.main()
