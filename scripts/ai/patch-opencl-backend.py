#!/usr/bin/env python3
"""Generate an exception-safe build copy of ggml-opencl.cpp without touching upstream.

Upstream ggml-opencl calls GGML_ASSERT(0) / exit(1) on driver or kernel-compile
errors, which kills an Android app process instead of letting the JNI layer catch
the failure and fall back to Vulkan or CPU. This writes a build-directory copy
with catchable std::runtime_error throws and noexcept-safe destructor cleanup.
"""
import argparse
from pathlib import Path
import re


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--source", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--expected-exits", type=int, default=10)
    args = parser.parse_args()

    source = args.source.read_text(encoding="utf-8")
    assert_count = source.count("GGML_ASSERT(0);")
    exit_count = source.count("exit(1);")
    if assert_count != 1 or exit_count != args.expected_exits:
        raise SystemExit(
            f"Unexpected ggml-opencl.cpp error anchors: GGML_ASSERT(0)={assert_count}, exit(1)={exit_count} "
            f"(expected 1 and {args.expected_exits})"
        )

    cleanup_macro = (
        '#include <stdexcept>\n'
        '#define HEARTH_CL_CLEANUP(expression) do { '
        'try { const auto cleanup_error = (expression); '
        'if (cleanup_error != CL_SUCCESS) '
        'GGML_LOG_ERROR("OpenCL cleanup error %d: %s\\n", cleanup_error, #expression); '
        '} catch (const std::exception &cleanup_error) { '
        'GGML_LOG_ERROR("OpenCL cleanup error: %s\\n", cleanup_error.what()); '
        '} } while (0)\n'
    )
    source = source.replace("#include <CL/cl.h>", "#include <CL/cl.h>\n" + cleanup_macro, 1)
    source = source.replace(
        "GGML_ASSERT(0);",
        'throw std::runtime_error(std::string("OpenCL ") + #err + " failed (" + std::to_string(err_) + "). Falling back to Vulkan or CPU.");',
    )
    source = source.replace(
        "exit(1);",
        'throw std::runtime_error(std::string("OpenCL backend failed at line ") + std::to_string(__LINE__) + ". Falling back to Vulkan or CPU.");',
    )

    fa_e17_target = (
        "            // The E17 compilers segfault while building FA kernels, skip E17 for now\n"
        "            if (adreno_e17_compiler_quirks(backend_ctx)) {\n"
        "                return false;\n"
        "            }"
    )
    if source.count(fa_e17_target) != 1:
        raise SystemExit(
            f"Unexpected ggml-opencl.cpp FA E17 anchor count: {source.count(fa_e17_target)} (expected 1)"
        )
    source = source.replace(
        fa_e17_target,
        (
            "            // Allow independent Flash Attention E17 guard (GGML_OPENCL_ADRENO_E17_FA_QUIRKS=1)\n"
            "            // so Adreno 8xx can keep full OpenCL MoE offload even on older E17 FA compilers.\n"
            "            {\n"
            "                const char * fa_env = getenv(\"GGML_OPENCL_ADRENO_E17_FA_QUIRKS\");\n"
            "                if (adreno_e17_compiler_quirks(backend_ctx) || (fa_env && fa_env[0] == '1')) {\n"
            "                    return false;\n"
            "                }\n"
            "            }"
        ),
        1,
    )

    for match in reversed(list(re.finditer(r"~\w+\s*\([^)]*\)\s*\{", source))):
        depth = 1
        end = match.end()
        while depth and end < len(source):
            ch = source[end]
            if ch == "{":
                depth += 1
            elif ch == "}":
                depth -= 1
            end += 1
        if depth != 0:
            raise SystemExit("Unbalanced destructor brace in ggml-opencl.cpp")
        body = source[match.end():end].replace("CL_CHECK(", "HEARTH_CL_CLEANUP(")
        source = source[:match.end()] + body + source[end:]

    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(source, encoding="utf-8")
    print(f"Patched exception-safe OpenCL backend -> {args.output}")


if __name__ == "__main__":
    main()
