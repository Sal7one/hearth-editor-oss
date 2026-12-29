#!/usr/bin/env python3
"""Generate typed OpenCL C API forwarding thunks for ggml-opencl.

Only Khronos CL/cl.h supplies function signatures. No vendor libOpenCL.so is
linked at build time (zero DT_NEEDED on libOpenCL.so). Every OpenCL call
resolves dynamically through hearth::opencl::resolve() at runtime.
"""
import argparse
from pathlib import Path
import re


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--headers", type=Path, required=True)
    parser.add_argument("--source", type=Path, action="append", required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()

    source = "\n".join(path.read_text(encoding="utf-8", errors="replace") for path in args.source)
    required = set(re.findall(r"\b(cl[A-Z][A-Za-z0-9_]+)\s*\(", source))

    cl_h_text = (args.headers / "CL" / "cl.h").read_text(encoding="utf-8", errors="replace")
    cl_ext_path = args.headers / "CL" / "cl_ext.h"
    if cl_ext_path.exists():
        cl_h_text += "\n" + cl_ext_path.read_text(encoding="utf-8", errors="replace")
    header = re.sub(r"/\*.*?\*/", "", cl_h_text, flags=re.S)

    prototypes: dict[str, tuple[str, str]] = {}
    pattern = re.compile(
        r"extern\s+CL_API_ENTRY\s+(?:CL_API_PREFIX\w+\s+)?([\w\s\*]+?)\s+CL_API_CALL\s+(cl\w+)\s*\((.*?)\)\s*CL_API_SUFFIX[^;]*;",
        re.S,
    )
    for match in pattern.finditer(header):
        result, name, signature = match.groups()
        result = re.sub(r"\s+", " ", result).strip()
        signature = re.sub(r"\s+", " ", signature).strip()
        prototypes[name] = (result, signature)

    missing = required - prototypes.keys()
    if missing:
        raise SystemExit("OpenCL API signatures missing: " + ", ".join(sorted(missing)))

    lines = [
        "// Auto-generated from Khronos CL/cl.h for dynamic zero-DT_NEEDED OpenCL dispatch.",
        '#include "opencl_loader.h"',
        "",
    ]
    for name in sorted(required):
        result, signature = prototypes[name]
        parameters: list[str] = []
        start = 0
        depth = 0
        for i, ch in enumerate(signature):
            if ch == "(":
                depth += 1
            elif ch == ")":
                depth -= 1
            elif ch == "," and depth == 0:
                parameters.append(signature[start:i].strip())
                start = i + 1
        parameters.append(signature[start:].strip())

        arg_names: list[str] = []
        for idx, param in enumerate(parameters):
            if param == "void" or not param:
                continue
            cb = re.search(r"\*\s*(\w+)\s*\)", param)
            ordinary = re.search(r"(\w+)\s*(?:\[[^\]]*\])?$", param)
            if cb:
                arg_names.append(cb.group(1))
            elif ordinary:
                arg_names.append(ordinary.group(1))
            else:
                raise SystemExit(f"Cannot parse OpenCL parameter '{param}' in {name}")

        lines.extend(
            [
                f'extern "C" CL_API_ENTRY {result} CL_API_CALL {name}({signature}) {{',
                f'    static const auto fn = hearth::opencl::resolve<decltype(&::{name})>("{name}");',
                f'    return fn({", ".join(arg_names)});',
                "}",
            ]
        )

    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"Generated {len(required)} typed OpenCL forwards -> {args.output}")


if __name__ == "__main__":
    main()
