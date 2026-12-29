#!/usr/bin/env bash
# =============================================================================
# run_media_engine_tests.sh — host test suite for the native media engine.
#
# What it does (repeatable, no gradle / no Android needed):
#   1. compiles media_engine.cpp + media_engine_host_test.cpp against the
#      system/Homebrew FFmpeg development libraries;
#   2. generates synthetic fixtures with the ffmpeg CLI (mismatched concat
#      legs, odd dimensions, 10-bit, mono 22.05 kHz, mp3-in-mp4, no-audio,
#      non-media and empty files);
#   3. runs the C++ op matrix (every op round-trips, progress file contract,
#      preview < final, error JSONs always parse, engine-v2 ops, defenses);
#   4. decode-verifies every produced output (ffmpeg -v error -f null -).
#
# Environment overrides:
#   FFMPEG_DIR      prefix with include/ + lib/ (default: auto-detect)
#   CXX             compiler (default: c++)
#   BUILD_DIR       keep everything under this dir (default: fresh mktemp)
#   KEEP=1          keep the temp build dir and print its path
# =============================================================================
set -euo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
CPP_DIR="$(cd -- "${SCRIPT_DIR}/../.." && pwd)"
ENGINE_SRC="${CPP_DIR}/media/media_engine.cpp"
TEST_SRC="${SCRIPT_DIR}/media_engine_host_test.cpp"

log() { printf '\033[1;36m[media-tests]\033[0m %s\n' "$*"; }
die() { printf '\033[1;31m[media-tests] FATAL:\033[0m %s\n' "$*" >&2; exit 1; }

[ -f "${ENGINE_SRC}" ] || die "engine source not found: ${ENGINE_SRC}"
[ -f "${TEST_SRC}" ]   || die "test source not found: ${TEST_SRC}"

CXX_BIN="${CXX:-c++}"

# ---- locate FFmpeg development libraries ------------------------------------
FFDIR="${FFMPEG_DIR:-}"
if [ -z "${FFDIR}" ]; then
    for candidate in /opt/homebrew/opt/ffmpeg /usr/local/opt/ffmpeg /usr/local; do
        if [ -f "${candidate}/include/libavformat/avformat.h" ]; then
            FFDIR="${candidate}"
            break
        fi
    done
fi
if [ -z "${FFDIR}" ] && command -v pkg-config >/dev/null 2>&1; then
    if pkg-config --exists libavformat libavcodec libavfilter libswscale libswresample libavutil; then
        FFDIR="$(pkg-config --variable=prefix libavformat)"
    fi
fi
[ -n "${FFDIR}" ] && [ -f "${FFDIR}/include/libavformat/avformat.h" ] \
    || die "FFmpeg dev headers not found; set FFMPEG_DIR=<prefix with include/ and lib/>"

FFMPEG_BIN="${FFDIR}/bin/ffmpeg"
FFPROBE_BIN="${FFDIR}/bin/ffprobe"
if [ ! -x "${FFMPEG_BIN}" ]; then
    FFMPEG_BIN="$(command -v ffmpeg || true)"
    FFPROBE_BIN="$(command -v ffprobe || true)"
fi
[ -n "${FFMPEG_BIN}" ] && [ -x "${FFMPEG_BIN}" ] || die "ffmpeg CLI not found (needed for fixtures)"
FFPROBE_BIN="${FFPROBE_BIN:-$(command -v ffprobe || true)}"

# ---- build -------------------------------------------------------------------
if [ -n "${BUILD_DIR:-}" ]; then
    mkdir -p "${BUILD_DIR}"
    FIXTURES="${BUILD_DIR}/fixtures"
else
    BUILD_DIR="$(mktemp -d "${TMPDIR:-/tmp}/media-engine-tests.XXXXXX")"
    FIXTURES="${BUILD_DIR}/fixtures"
fi
mkdir -p "${FIXTURES}"
if [ "${KEEP:-0}" = "1" ]; then trap 'echo "kept build dir: ${BUILD_DIR}"' EXIT; else trap 'rm -rf -- "${BUILD_DIR}"' EXIT; fi

log "FFmpeg dev: ${FFDIR}"
log "ffmpeg CLI: ${FFMPEG_BIN}"
log "build dir:  ${BUILD_DIR}"

CXXFLAGS_COMMON=(
    -std=c++17 -O1 -g -pthread
    -Wall -Wextra
    -Wno-unused-parameter -Wno-deprecated-declarations
    -DFFMPEG_AVAILABLE=1
    -I"${CPP_DIR}"
    -I"${CPP_DIR}/media"
    -I"${CPP_DIR}/ffmpeg"
    -I"${CPP_DIR}/common"
    -I"${FFDIR}/include"
)
LIBS=(
    -L"${FFDIR}/lib"
    -lavformat -lavcodec -lavfilter -lswscale -lswresample -lavutil
)

log "compiling engine + runner..."
# ../common/json_utils.cpp + engine_interface.cpp are pulled in by
# media/media_session.h → common/pipe_progress.h (JsonUtils::escape).
# shellcheck disable=SC2086
"${CXX_BIN}" "${CXXFLAGS_COMMON[@]}" \
    "${ENGINE_SRC}" "${TEST_SRC}" \
    "${CPP_DIR}/common/json_utils.cpp" "${CPP_DIR}/common/engine_interface.cpp" \
    "${LIBS[@]}" \
    -o "${BUILD_DIR}/media_engine_host_test" 2>&1 | tee "${BUILD_DIR}/build.log" || {
        die "compile failed (see ${BUILD_DIR}/build.log)"
    }
log "compiled ${BUILD_DIR}/media_engine_host_test"

# ---- fixtures ----------------------------------------------------------------
gen() { # name, then ffmpeg args
    local out="$1"; shift
    if [ ! -s "${FIXTURES}/${out}" ]; then
        "${FFMPEG_BIN}" -y -hide_banner -loglevel error "$@" "${FIXTURES}/${out}"
    fi
}

log "generating fixtures in ${FIXTURES} ..."
# Primary clip: 640x360 30fps h264 + aac 44.1 kHz stereo, 4 s.
gen src.mp4 -f lavfi -i testsrc2=size=640x360:rate=30 \
    -f lavfi -i "sine=frequency=440:sample_rate=44100" \
    -t 4 -c:v libx264 -preset ultrafast -crf 23 -pix_fmt yuv420p \
    -c:a aac -b:a 128k -ac 2 -shortest
# Mismatched concat leg: 512x288 24fps + 22.05 kHz mono, 3 s.
gen src2.mp4 -f lavfi -i testsrc2=size=512x288:rate=24 \
    -f lavfi -i "sine=frequency=600:sample_rate=22050" \
    -t 3 -c:v libx264 -preset ultrafast -crf 23 -pix_fmt yuv420p \
    -c:a aac -b:a 96k -ac 1 -shortest
# Odd geometry (301x201): yuv420p encoders must not see odd w/h.
gen odd.mp4 -f lavfi -i testsrc2=size=301x201:rate=25 \
    -f lavfi -i "sine=frequency=330:sample_rate=48000" \
    -t 2 -c:v libx264 -preset ultrafast -crf 23 -pix_fmt yuv420p \
    -c:a aac -b:a 96k -shortest
# 10-bit source: exercises the yuv420p forcing on the sink.
gen tenbit.mp4 -f lavfi -i testsrc2=size=640x360:rate=30 \
    -f lavfi -i "sine=frequency=500:sample_rate=48000" \
    -t 2 -c:v libx264 -preset ultrafast -crf 23 -pix_fmt yuv420p10le \
    -c:a aac -b:a 96k -shortest
# Video-only clip (beep must synthesize an audio track).
gen noaudio.mp4 -f lavfi -i testsrc2=size=480x270:rate=25 \
    -t 2 -c:v libx264 -preset ultrafast -crf 23 -pix_fmt yuv420p
# mp3 audio inside mp4: proves untouched audio stream-copies (stays mp3).
gen mp3inmp4.mp4 -f lavfi -i testsrc2=size=480x270:rate=25 \
    -f lavfi -i "sine=frequency=700:sample_rate=44100" \
    -t 3 -c:v libx264 -preset ultrafast -crf 23 -pix_fmt yuv420p \
    -c:a libmp3lame -b:a 128k -shortest
# Audio-only music bed, shorter than the video (loop/cut modes).
gen music.m4a -f lavfi -i "sine=frequency=880:sample_rate=44100" \
    -t 2.5 -c:a aac -b:a 128k -ac 2
# Longer clip for the progress-file contract (reverse takes a while).
gen long.mp4 -f lavfi -i testsrc2=size=640x360:rate=30 \
    -f lavfi -i "sine=frequency=440:sample_rate=44100" \
    -t 6 -c:v libx264 -preset ultrafast -crf 23 -pix_fmt yuv420p \
    -c:a aac -b:a 128k -shortest
printf 'this is definitely not a media container\n' > "${FIXTURES}/notmedia.txt"
: > "${FIXTURES}/empty.bin"
for f in src.mp4 src2.mp4 odd.mp4 tenbit.mp4 noaudio.mp4 mp3inmp4.mp4 music.m4a long.mp4; do
    [ -s "${FIXTURES}/${f}" ] || die "fixture ${f} was not generated"
done

# ---- run the matrix ----------------------------------------------------------
log "running the op matrix..."
set +e
"${BUILD_DIR}/media_engine_host_test" "${FIXTURES}" 2>&1 | tee "${BUILD_DIR}/run.log"
RUN_RC="${PIPESTATUS[0]}"
set -e

# ---- decode verification of every produced output ----------------------------
log "decode-verifying outputs (ffmpeg -v error -f null -)..."
DECODE_ISSUES=0
shopt -s nullglob
for f in "${FIXTURES}"/out_* "${FIXTURES}"/pv_* "${FIXTURES}"/*.part2; do
    case "$f" in
        *.graph.log|*.concat.list) continue ;;
    esac
    OUT="$("${FFMPEG_BIN}" -v error -i "$f" -f null - 2>&1 || true)"
    if [ -n "${OUT}" ]; then
        DECODE_ISSUES=$((DECODE_ISSUES+1))
        printf '     decode errors in %s:\n%s\n' "$(basename "$f")" "${OUT}"
    fi
done

if [ -n "${FFPROBE_BIN}" ] && [ -x "${FFPROBE_BIN}" ]; then
    log "spot-checking a few outputs with ffprobe..."
    for f in out_trim.mp4 out_concat_fade.mp4 out_beep.mp4 out_odd_gray.mp4; do
        if [ -s "${FIXTURES}/${f}" ]; then
            DUR="$("${FFPROBE_BIN}" -v error -show_entries format=duration -of csv=p=0 "${FIXTURES}/${f}")"
            printf '     %-24s %ss\n' "${f}" "${DUR}"
        fi
    done
fi

log "runner exit: ${RUN_RC}; decode issues: ${DECODE_ISSUES}"
if [ "${RUN_RC}" -ne 0 ] || [ "${DECODE_ISSUES}" -ne 0 ]; then
    die "media engine host tests FAILED (runner rc=${RUN_RC}, decode issues=${DECODE_ISSUES})"
fi

# ---- golden filter-string test (op_specs builders vs engine literals) ------
log "compiling golden_filters_test..."
"${CXX_BIN}" "${CXXFLAGS_COMMON[@]}" \
    "${SCRIPT_DIR}/golden_filters_test.cpp" "${LIBS[@]}" \
    -o "${BUILD_DIR}/golden_filters_test" 2>&1 | tee -a "${BUILD_DIR}/build.log" || {
        die "golden test compile failed (see ${BUILD_DIR}/build.log)"
    }
log "running golden_filters_test..."
"${BUILD_DIR}/golden_filters_test" || die "golden filter tests FAILED"

# ---- runJsonV2 session completion (must NOT deadlock without a cancel) -----
log "compiling session_v2_test..."
"${CXX_BIN}" "${CXXFLAGS_COMMON[@]}" \
    "${ENGINE_SRC}" "${SCRIPT_DIR}/session_v2_test.cpp" \
    "${CPP_DIR}/common/json_utils.cpp" "${CPP_DIR}/common/engine_interface.cpp" \
    "${LIBS[@]}" \
    -o "${BUILD_DIR}/session_v2_test" 2>&1 | tee -a "${BUILD_DIR}/build.log" || {
        die "session_v2_test compile failed (see ${BUILD_DIR}/build.log)"
    }
log "running session_v2_test..."
"${BUILD_DIR}/session_v2_test" "${FIXTURES}/odd.mp4" "${FIXTURES}/out_session_v2.mp4" \
    || die "session_v2_test FAILED (completion deadlock or wrong result)"

log "ALL GREEN"
