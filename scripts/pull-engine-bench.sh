#!/bin/sh
# Copy the Engine bench report off a phone and compare it with the engine sources.
# Run "Settings → Engine bench → Run every … command" on the phone first.
# Usage: scripts/pull-engine-bench.sh [out-dir]   (ANDROID_SERIAL picks the phone when several are attached)
set -eu
cd "$(dirname "$0")/.."
out="${1:-build/engine-bench}"
mkdir -p "$out"
stamp="$(date +%Y%m%d-%H%M%S)"
adb exec-out run-as com.sal7one.heartheditor cat files/engine-bench/report.json > "$out/report-$stamp.json"
[ -s "$out/report-$stamp.json" ] || { echo "No report on the phone yet." >&2; exit 1; }
shasum -a 256 "$out/report-$stamp.json"
python3 scripts/engine-inventory.py --runtime "$out/report-$stamp.json" ${WRITE_INVENTORY:+--write}
