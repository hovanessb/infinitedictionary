#!/usr/bin/env bash
# Installs the dictionary-only app (branch lite-android7, for Android 7 phones such as the Moto G 2014) and an
# encyclopedia without pictures, which fits in about 2.5 GB. Works offline. Run with the phone plugged in:
#
#   tools/install-moto.sh
#
# Several phones connected: ANDROID_SERIAL=ZX1D52562C tools/install-moto.sh
# Each step is skipped when already done, so it is safe to run again after an interruption (e.g. a USB drop).
#
# Steps:
#   1. build the Android 7 app as a production build (checked: production key, not debuggable) in a separate folder, ~/android-dev/lite-build, so your own
#      checkout is never switched to another branch                                  (2-4 minutes)
#   2. make encyclopedia-text.db from encyclopedia.db: every article, pictures taken out, checked again for the
#      excluded subject                                                             (10-20 minutes, once)
#   3. install the app; copy the dictionary and the encyclopedia to the phone          (5-10 minutes)
set -euo pipefail

REPO="$(cd "$(dirname "$0")/.." && pwd)"
DATA="${DATA:-$HOME/android-dev}"
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
ADB="$SDK/platform-tools/adb"
PY="$DATA/venv/bin/python"
WORK="$DATA/work"
BUILD="$DATA/lite-build"
APP=com.hb.infinitedictionary
# SHA-256 of the production signing certificate (~/android-dev/keys); public, safe to publish.
RELEASE_CERT=1501364b32f0477c7dd19640ad63398d9709f09b9798754fe0693bc77077b259
PHONE_DIR="/sdcard/Android/data/$APP/files"

say() { printf '\n== %s\n' "$*"; }
die() { printf '\nERROR: %s\n' "$*" >&2; exit 1; }

# ------------------------------------------------------------------ the phone
serial="${ANDROID_SERIAL:-}"
if [ -z "$serial" ]; then
  mapfile -t phones < <("$ADB" devices | awk 'NR > 1 && $2 == "device" { print $1 }')
  [ ${#phones[@]} -gt 0 ] || die "no phone connected (check the cable and allow USB debugging on the phone)"
  [ ${#phones[@]} -eq 1 ] || die "several phones connected (${phones[*]}); choose one: ANDROID_SERIAL=<serial> $0"
  serial=${phones[0]}
fi
A=("$ADB" -s "$serial")
model=$("${A[@]}" shell getprop ro.product.model | tr -d '\r')
sdk=$("${A[@]}" shell getprop ro.build.version.sdk | tr -d '\r')
say "Phone: $model ($serial), Android API $sdk"
[ "$sdk" -ge 25 ] || die "this build needs Android 7.1 (API 25) or newer"

# ------------------------------------------------------------------ 1. build
say "1/3 Building the Android 7 app"
git -C "$REPO" rev-parse --verify -q lite-android7 >/dev/null || die "branch lite-android7 not found in $REPO"
if [ ! -d "$BUILD/.git" ] && [ ! -f "$BUILD/.git" ]; then
  git -C "$REPO" worktree add --detach "$BUILD" lite-android7
else
  git -C "$BUILD" checkout -q --detach lite-android7
fi
cp -n "$REPO/local.properties" "$BUILD/" 2>/dev/null || true
[ -f "$DATA/env.sh" ] && source "$DATA/env.sh"
(cd "$BUILD" && ./gradlew --offline -q :app:assembleRelease) || die "the build failed (see above)"
APK="$BUILD/app/build/outputs/apk/release/app-release.apk"
[ -f "$APK" ] || die "no APK at $APK"
# A production build: signed with the release key, not debuggable.
check_production() {
  local apk=$1 tools cert
  tools=$(ls -d "$SDK"/build-tools/*/ | sort -V | tail -1)
  "$tools/apksigner" verify "$apk" >/dev/null 2>&1 || die "the app is not signed (are the release keys in $DATA/keys?)"
  cert=$("$tools/apksigner" verify --print-certs "$apk" 2>/dev/null | awk '/Signer #1 certificate SHA-256 digest/ { print $NF }')
  [ "$cert" = "$RELEASE_CERT" ] || die "the app is signed with another key ($cert), not the production key"
  ! "$tools/aapt2" dump badging "$apk" | grep -q application-debuggable || die "the app is a debug build"
}
check_production "$APK"
echo "  production build: signed with the release key, not debuggable, $(du -h "$APK" | cut -f1)"

# ------------------------------------------------------------------ 2. text-only encyclopedia
say "2/3 Encyclopedia without pictures"
FULL="$WORK/encyclopedia.db"
TEXT="$WORK/encyclopedia-text.db"
if [ ! -f "$FULL" ]; then
  echo "  no $FULL (build it first with tools/build-encyclopedia.sh): installing the dictionary only"
  TEXT=
elif [ -f "$TEXT" ] && [ "$TEXT" -nt "$FULL" ]; then
  echo "  up to date: $(du -h "$TEXT" | cut -f1)"
else
  rm -f "$TEXT"
  "$PY" -B "$REPO/tools/encyclopedia_text_only.py" "$FULL" "$TEXT.part" || die "making the text-only encyclopedia failed"
  mv "$TEXT.part" "$TEXT"
fi

# ------------------------------------------------------------------ 3. install
say "3/3 Installing on the phone"
if ! out=$("${A[@]}" install -r "$APK" 2>&1); then
  echo "$out" | tail -2
  if echo "$out" | grep -q INSTALL_FAILED_UPDATE_INCOMPATIBLE; then
    die "the phone has a copy signed with a different key. Uninstalling it deletes the dictionary on the phone too;
       if that is fine:  ${A[*]} uninstall $APP   then run this again."
  fi
  die "installing the app failed"
fi
echo "  app installed"
"${A[@]}" shell mkdir -p "$PHONE_DIR"

phone_size() { "${A[@]}" shell "stat -c %s '$1' 2>/dev/null" | tr -d '\r'; }
free_kb() { "${A[@]}" shell df -k /data | tail -1 | awk '{ print $4 }' | tr -d '\r'; }

copy() {  # copy LOCAL to the phone as NAME, unless already there at the same size; checks free space first
  local src=$1 name=$2 here there need
  here=$(stat -c %s "$src"); there=$(phone_size "$PHONE_DIR/$name")
  if [ "$here" = "$there" ]; then echo "  up to date: $name"; return; fi
  need=$(( (here - ${there:-0}) / 1024 + 300 * 1024 ))   # plus 300 MB to spare
  [ "$(free_kb)" -ge "$need" ] || die "not enough space on the phone for $name: needs $((need / 1024)) MB, has $(( $(free_kb) / 1024 )) MB"
  echo "  copying $name ($(du -h "$src" | cut -f1)); the progress shows below"
  "${A[@]}" push "$src" "$PHONE_DIR/$name.part"
  "${A[@]}" shell mv "$PHONE_DIR/$name.part" "$PHONE_DIR/$name"
  [ "$(phone_size "$PHONE_DIR/$name")" = "$here" ] || die "$name did not arrive whole; run this again"
}
copy "$WORK/dictionary.db" dictionary.db
[ -n "$TEXT" ] && copy "$TEXT" encyclopedia.db

say "Opening the app"
"${A[@]}" shell am force-stop "$APP"
"${A[@]}" shell monkey -p "$APP" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true
echo "Done. Free space left on the phone: $(( $(free_kb) / 1024 )) MB."
echo "Try: search a word, tap Article; or type a subject under Search articles on the home screen."
