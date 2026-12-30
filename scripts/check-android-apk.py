#!/usr/bin/env python3
"""Check the packaged ARM64 release against the revision that CI checked out."""
import argparse
from hashlib import sha256
import re
from zipfile import ZipFile

LITERT_SHA256 = "2f37163c08df483c34d20b5f1e4d352f6238005e71760b600fb18929f94361a5"


def check(apk, revision):
    with ZipFile(apk) as archive:
        metadata = archive.read("META-INF/version-control-info.textproto").decode()
        if not re.fullmatch("[0-9a-f]{40}", revision) or f'revision: "{revision}"' not in metadata:
            raise SystemExit(f"Missing or incorrect APK revision, expected {revision}")
        libs = {name for name in archive.namelist() if name.startswith("lib/") and name.endswith(".so")}
        arm = "lib/arm64-v8a/"
        required = {arm + name for name in (
            "libhearth_craft.so", "libhearth_craft_extras.so", "libhearth_d3.so",
            "libhearth_photo.so", "libhearth_photo_binding.so", "libllama.so", "libmtmd.so",
        )}
        if required - libs:
            raise SystemExit(f"Missing libraries: {sorted(required - libs)}")
        # Verify the reviewed Google Maven artifact after NDK symbol stripping.
        # This covers the two historical inputs as well as new release outputs.
        jni = arm + "liblitertlm_jni.so"
        if archive.namelist().count(jni) != 1 or sha256(archive.read(jni)).hexdigest() != LITERT_SHA256:
            raise SystemExit("Review the LiteRT-LM ARM64 library and supplier notices before shipping")
        for name in sorted(libs):
            with archive.open(name) as stream:
                header = stream.read(20)
            if not (name.startswith(arm) and header[:6] == b"\x7fELF\x02\x01"
                    and header[16:20] == b"\x03\x00\xb7\x00"):
                raise SystemExit(f"Unexpected ABI or invalid shared library: {name}")
        print(f"Verified {len(libs)} ARM64 libraries and revision {revision}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk")
    parser.add_argument("revision")
    args = parser.parse_args()
    check(args.apk, args.revision)
