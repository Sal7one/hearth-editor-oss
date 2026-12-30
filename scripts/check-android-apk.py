#!/usr/bin/env python3
"""Check the packaged ARM64 release against the revision that CI checked out."""
import argparse
from hashlib import sha256
from pathlib import Path
import re
import struct
from zipfile import ZipFile

LITERT_SHA256 = "2f37163c08df483c34d20b5f1e4d352f6238005e71760b600fb18929f94361a5"


ROOT = Path(__file__).resolve().parents[1]
MODELS = ROOT / "core-ai-models/src/main/kotlin/dev/hearth/core/ai/models"
D3_LIBRARIES = (
    "libhearth_d3.so", "libllama.so", "libllama-common.so", "libmtmd.so",
    "libggml-base.so", "libggml.so", "libggml-opencl.so", "libggml-vulkan.so",
    *(f"libggml-cpu-android_armv{isa}.so" for isa in
      ("8.0_1", "8.2_1", "8.2_2", "8.6_1", "9.0_1", "9.2_1", "9.2_2")),
)


def verify_d3_jni(data):
    """Check the exported entry points of the D3 library against the local adapters."""
    table = struct.unpack_from("<Q", data, 40)[0]
    stride, count = struct.unpack_from("<HH", data, 58)
    sections = [struct.unpack_from("<IIQQQQIIQQ", data, table + i * stride) for i in range(count)]
    symbols = next(s for s in sections if s[1] == 11)  # SHT_DYNSYM
    names = sections[symbols[6]][4]
    exports = {}
    for offset in range(symbols[4], symbols[4] + symbols[5], symbols[9]):
        name, info, _, section, address, size = struct.unpack_from("<IBBHQQ", data, offset)
        if section == 0 or info != 0x12:  # Defined global functions
            continue
        start = names + name
        symbol = data[start:data.index(b"\0", start)].decode("ascii")
        text = sections[section]
        pos = text[4] + address - text[3]
        exports[symbol] = data[pos:pos + size]
    for source, owner in (("D3Session", "D3SessionNative"),
                          ("UnlimitedSvgLocalSession", "UnlimitedSvgNative"),
                          ("EmbeddingSimilarity", "HearthEmbeddingNative")):
        kotlin = (MODELS / f"{source}.kt").read_text()
        prefix = "Java_dev_hearth_core_ai_models_" + owner + "_"
        expected = set(re.findall(r"external fun (\w+)\(", kotlin))
        found = {name[len(prefix):] for name in exports if name.startswith(prefix)}
        if not expected or expected != found:
            raise SystemExit(f"JNI mismatch in {source}: {sorted(expected ^ found)}")
        if "protocolVersion" in expected:
            # Both getters in the optimized ARM64 build are AArch64 MOV W0, #version followed by RET.
            version = re.search(r"const val PROTOCOL = (\d+)", kotlin)
            if not version or exports[prefix + "protocolVersion"] != struct.pack(
                    "<II", 0x52800000 | (int(version[1]) << 5), 0xD65F03C0):
                raise SystemExit(f"JNI protocol mismatch in {source}")


def check(apk, revision):
    with ZipFile(apk) as archive:
        metadata = archive.read("META-INF/version-control-info.textproto").decode()
        if not re.fullmatch("[0-9a-f]{40}", revision) or f'revision: "{revision}"' not in metadata:
            raise SystemExit(f"Missing or incorrect APK revision, expected {revision}")
        libs = {name for name in archive.namelist() if name.startswith("lib/") and name.endswith(".so")}
        arm = "lib/arm64-v8a/"
        required = {arm + name for name in (
            "libhearth_craft.so", "libhearth_craft_extras.so", *D3_LIBRARIES,
            "libhearth_photo.so", "libhearth_photo_binding.so",
        )}
        if required - libs:
            raise SystemExit(f"Missing libraries: {sorted(required - libs)}")
        # Verify the reviewed Google Maven artifact after NDK symbol stripping.
        jni = arm + "liblitertlm_jni.so"
        if archive.namelist().count(jni) != 1 or sha256(archive.read(jni)).hexdigest() != LITERT_SHA256:
            raise SystemExit("Review the LiteRT-LM ARM64 library and supplier notices before shipping")
        if len(libs) != sum(name.startswith("lib/") and name.endswith(".so") for name in archive.namelist()):
            raise SystemExit("Duplicate native library in APK")
        for name in sorted(libs):
            with archive.open(name) as stream:
                header = stream.read(20)
            if not (name.startswith(arm) and header[:6] == b"\x7fELF\x02\x01"
                    and header[16:20] == b"\x03\x00\xb7\x00"):
                raise SystemExit(f"Unexpected ABI or invalid shared library: {name}")
            print(sha256(archive.read(name)).hexdigest(), name)
        verify_d3_jni(archive.read(arm + "libhearth_d3.so"))
        print(f"Verified {len(libs)} ARM64 libraries and revision {revision}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk")
    parser.add_argument("revision")
    args = parser.parse_args()
    check(args.apk, args.revision)
