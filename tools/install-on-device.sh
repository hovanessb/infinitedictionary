#!/usr/bin/env bash
# Build the app, copy the dictionary and models to a connected device or emulator, run the on-device tests,
# then open the app. Works offline once the build inputs are on this computer.
#
#   tools/install-on-device.sh                  everything: dictionary, meaning vectors, EmbeddingGemma (search by
#                                               meaning) and Gemma (the assistant); about 4.6 GB on a Pixel 11
#   tools/install-on-device.sh --without-gemma  everything except the large Gemma chat model
#   tools/install-on-device.sh --skip-tests     install and open only
#
# On a Pixel 11 (Tensor G6) or Pixel 10 (Tensor G5) it copies that chip's TPU builds of the models; elsewhere
# the CPU builds. Fetch the TPU builds first with tools/build.sh --download-only --phone-models (G6) or =G5.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DATA="${DATA:-$HOME/android-dev}"
APP=com.hb.infinitedictionary
ADB="${ANDROID_HOME:-$HOME/Android/Sdk}/platform-tools/adb"
with_gemma=1; skip_tests=0
for arg in "$@"; do
  case "$arg" in
    --without-gemma) with_gemma=0 ;;
    --with-gemma) with_gemma=1 ;;  # the default; kept so older instructions still work
    --skip-tests) skip_tests=1 ;;
    *) echo "unknown option: $arg"; exit 2 ;;
  esac
done
say() { printf '\n== %s\n' "$*"; }
die() { printf '\nERROR: %s\n' "$*" >&2; exit 1; }

say "Waiting for any dictionary build to finish"
lock="$DATA/work/.build.lock"
if [ -f "$lock" ]; then
  # The build holds this lock while it runs; taking it ourselves means it has finished.
  flock "$lock" true
fi
[ -f "$DATA/work/dictionary.db" ] || die "no dictionary at $DATA/work/dictionary.db; run tools/build.sh first"
[ -f "$DATA/work/dictionary.vec" ] || echo "Note: no dictionary.vec yet; search by meaning will be off. Run: tools/build.sh --stage assemble"
ls -l "$DATA/work/dictionary.db" "$DATA/work/dictionary.vec" 2>/dev/null || true

say "Device"
"$ADB" start-server >/dev/null
# With several devices connected, choose one: ANDROID_SERIAL=<serial from "adb devices"> tools/install-on-device.sh
device=${ANDROID_SERIAL:-$("$ADB" devices | awk 'NR>1 && $2=="device" {print $1; exit}')}
[ -n "$device" ] || die "no device or emulator connected. Start one, e.g.: ~/Android/Sdk/emulator/emulator -avd Medium_Phone_API_37.0 &"
A=("$ADB" -s "$device")
until [ "$("${A[@]}" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do sleep 2; done
soc=$("${A[@]}" shell getprop ro.soc.model | tr -d '\r')
echo "Using $device ($soc)"
chip=$(echo "$soc" | grep -oiE 'Tensor[ _]?G[0-9]+' | grep -oiE 'G[0-9]+' | tr g G || true)
if [[ "$chip" == G5 || "$chip" == G6 ]]; then
  embed=embeddinggemma-2-text-270m_Google_Tensor_$chip.litertlm; gemma=gemma-4-E2B-it_Google_Tensor_$chip.litertlm
  [ -f "$DATA/models/$gemma" ] || echo "  note: $DATA/models/$gemma is missing; run tools/build.sh --download-only --phone-models$([ "$chip" = G5 ] && echo =G5)"
else
  embed=embeddinggemma-2-text-270m.litertlm; gemma=gemma-4-E2B-it.litertlm
fi

say "Building the app and its tests"
cd "$ROOT"
[ -f "$DATA/env.sh" ] && source "$DATA/env.sh"
./gradlew --offline -q :app:assembleDebug :app:assembleDebugAndroidTest

say "Installing"
"${A[@]}" install -r app/build/outputs/apk/debug/app-debug.apk
"${A[@]}" shell am force-stop "$APP"
FILES="/sdcard/Android/data/$APP/files"
"${A[@]}" shell mkdir -p "$FILES"
# Models go next to the dictionary: the app cannot read a subfolder that adb created. Remove one left by older runs.
"${A[@]}" shell rm -rf "$FILES/models"

push() {  # copy a file unless the device already has one of the same size
  local src=$1 dest=$2
  [ -f "$src" ] || { echo "  missing on this computer: $src (skipped)"; return; }
  local here there
  here=$(stat -c %s "$src"); there=$("${A[@]}" shell stat -c %s "$dest" 2>/dev/null | tr -d '\r' || true)
  if [ "$here" = "$there" ]; then echo "  up to date: $(basename "$dest")"; else "${A[@]}" push "$src" "$dest" | tail -1; fi
}
push "$DATA/work/dictionary.db" "$FILES/dictionary.db"
push "$DATA/work/dictionary.vec" "$FILES/dictionary.vec"
push_internal() {  # copy into the app's internal storage (debug builds only), unless already there at the same size
  local src=$1 name; name=$(basename "$1")
  [ -f "$src" ] || { echo "  missing on this computer: $src (skipped)"; return; }
  local here there
  here=$(stat -c %s "$src"); there=$("${A[@]}" shell "run-as $APP stat -c %s no_backup/$name" 2>/dev/null | tr -d '\r' || true)
  if [ "$here" = "$there" ]; then echo "  up to date (internal): $name"; return; fi
  "${A[@]}" push "$src" "/data/local/tmp/$name" | tail -1
  "${A[@]}" shell chmod 644 "/data/local/tmp/$name"
  "${A[@]}" shell "run-as $APP mkdir -p no_backup"
  "${A[@]}" shell "run-as $APP sh -c 'cat /data/local/tmp/$name > no_backup/$name'"
  "${A[@]}" shell rm -f "/data/local/tmp/$name"
  echo "  copied to internal storage: $name"
}
push "$DATA/models/$embed" "$FILES/$embed"
if [ $with_gemma = 1 ]; then
  if [ -n "$chip" ]; then
    # The TPU loader reads Gemma's weights with preadv2, which shared storage (FUSE) does not support, so the TPU
    # build goes into the app's internal storage instead; the app looks there first.
    push_internal "$DATA/models/$gemma"
    "${A[@]}" shell rm -f "$FILES/$gemma"
  else
    push "$DATA/models/$gemma" "$FILES/$gemma"
  fi
fi
if [ -n "$chip" ]; then
  # If the TPU refuses or fails, the app falls back to these CPU builds.
  push "$DATA/models/embeddinggemma-2-text-270m.litertlm" "$FILES/embeddinggemma-2-text-270m.litertlm"
  if [ $with_gemma = 1 ]; then push "$DATA/models/gemma-4-E2B-it.litertlm" "$FILES/gemma-4-E2B-it.litertlm"; fi
fi

if [ $skip_tests = 0 ]; then
  say "On-device tests"
  "${A[@]}" install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk >/dev/null
  "${A[@]}" logcat -c
  "${A[@]}" shell am instrument -w "$APP.test/androidx.test.runner.AndroidJUnitRunner" | tail -12
  "${A[@]}" logcat -d -s System.out:I | grep -o 'semantic search took.*' | tail -1 ||
    echo "  (no timing for search by meaning: see the SemanticSearchTest result above)"
fi

say "Opening the app"
"${A[@]}" shell am start -W -n "$APP/.MainActivity" | grep -E 'Status|TotalTime'
echo
echo "Done. Try typing several words in search, e.g. \"someone who refuses to change their mind\","
echo "and look for the \"Close in meaning\" section."
