#!/usr/bin/env bash
# Builds encyclopedia.db from a Wikipedia ZIM file, offline, with progress bars. Takes a few hours.
#
#   tools/build-encyclopedia.sh [path/to/file.zim]      (default: ~/android-dev/work/bigdata.zim)
#
# Ctrl-C stops it after the current batch; run the same command again to carry on where it stopped.
# Any article that mentions the excluded subject anywhere is dropped whole; only counts are shown, never content.
# Result: ~/android-dev/work/encyclopedia.db. Copy it to the phone next to dictionary.db:
#   adb push ~/android-dev/work/encyclopedia.db /sdcard/Android/data/com.hb.infinitedictionary/files/
set -euo pipefail
DATA="${DATA:-$HOME/android-dev}"
ZIM="${1:-$DATA/work/bigdata.zim}"
PY="$DATA/venv/bin/python"
TOOLS="$(cd "$(dirname "$0")" && pwd)"

[ -f "$ZIM" ] || { echo "No ZIM file at $ZIM"; exit 1; }
"$PY" -I -c 'import libzim, lxml, tqdm' 2>/dev/null || {
  echo "Python packages missing: run  tools/build.sh --download-only  once (online) to fetch them."; exit 1; }
free_gb=$(df -Pk "$DATA/work" | awk 'NR==2 {print int($4/1048576)}')
[ "$free_gb" -ge 15 ] || { echo "Only ${free_gb} GB free in $DATA/work; about 15 GB is needed."; exit 1; }

# Each worker needs about 1 GB of memory; leave room for the rest of the computer.
mem_gb=$(awk '/MemAvailable/ {print int($2/1048576)}' /proc/meminfo)
workers=$(( mem_gb > 2 ? mem_gb - 2 : 1 )); cpus=$(nproc); [ $workers -gt $((cpus - 2)) ] && workers=$((cpus - 2))
[ $workers -gt 8 ] && workers=8; [ $workers -lt 1 ] && workers=1

cat <<EOF
Building the encyclopedia from $(basename "$ZIM") with $workers workers.
Four steps, each with its own progress bar and time left:
  1/4 scan      read every entry; pages mentioning the subject are marked for removal   (about 1 hour)
  2/4 clean     clean and compress the remaining articles                              (1-3 hours)
  3/4 images    copy the images the remaining articles use                             (about 30 minutes)
  4/4 finish    search index, a final check of everything kept, compacting             (10-20 minutes)
Ctrl-C to pause; run this again to continue.

EOF
cd "$DATA/work"
exec "$PY" -B "$TOOLS/build_encyclopedia.py" "$ZIM" --workers "$workers"
