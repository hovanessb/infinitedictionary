#!/usr/bin/env bash
# Reproduce the app's dictionary database from scratch on a Linux x86_64 computer.
#
#   tools/build.sh                    download what is missing, check it, set up Python, then build
#   tools/build.sh --hours 8          the same, stopping the long stages after 8 hours (run again to continue)
#   tools/build.sh --test             a small end-to-end build in $DATA/work/test
#   tools/build.sh --download-only    only fetch and verify the inputs
#   tools/build.sh --help             all build options (see tools/build_full_dictionary.py)
#
# Safe to stop with Ctrl+C and run again: downloads resume and every build stage continues where it stopped.
# Everything lands in $DATA (default ~/android-dev). Nothing large is stored in the repository.
#
# Needs: curl, sha256sum, uv (https://docs.astral.sh/uv/) or Python 3.10+, about 25 GB free,
# and ideally an NVIDIA GPU (use --backend cpu otherwise; much slower).
# Behind a proxy, set https_proxy. If a content filter blocks a download, the script stops and says which.
set -euo pipefail

DATA="${DATA:-$HOME/android-dev}"
TOOLS="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DL="$DATA/downloads"
MODELS="$DATA/models"
VENV="$DATA/venv"

# ------------------------------------------------------------------ pinned inputs
# name | url | sha256 | path under $DATA
HF_GEMMA="https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/2e12bfd869b2962984f97a1f2a26807316d534cc"
HF_EMBED="https://huggingface.co/litert-community/embeddinggemma-2-text-270m-litert-lm/resolve/9be6e8b90982095dc05c2bd162e4b954ee4dbac7"
# The Tensor G6 (Pixel 11) Gemma build appeared in a later commit of the same repository.
HF_GEMMA_G6="https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/0cf3bf1bda4b23e529296ca85ea8ba97807e027c"
INPUTS=(
  "Wiktionary English extract (kaikki.org, 2026-10-30, CC BY-SA 4.0)|https://kaikki.org/dictionary/English/kaikki.org-dictionary-English.jsonl|ce2b80e5ad1132f14cedd2f531a606e1f0c6aeab422d50515e88db13a16a59a7|downloads/wiktionary/kaikki.org-dictionary-English.jsonl"
  "Open English WordNet 2025 (CC BY 4.0)|https://github.com/globalwordnet/english-wordnet/releases/download/2025-edition/english-wordnet-2025.xml.gz|9ca6d1dcb75f822fdd66617f7d9da48142ace38dd544d6ad5e2feca1674ad3fe|downloads/oewn-2025/english-wordnet-2025.xml.gz"
  "Gemma 4 E2B, CPU/GPU build (Apache 2.0)|$HF_GEMMA/gemma-4-E2B-it.litertlm|181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c|models/gemma-4-E2B-it.litertlm"
  "EmbeddingGemma 2 text 270M, CPU/GPU build (Apache 2.0)|$HF_EMBED/embeddinggemma-2-text-270m.litertlm|2d079ee2f6f066b1f368e8d7c819f55214eaef1d0513b312321901f30ab286fb|models/embeddinggemma-2-text-270m.litertlm"
  "MAGPIE idiom corpus (CC BY 4.0; sentences from the British National Corpus)|https://raw.githubusercontent.com/hslh/magpie-corpus/7fa677b82b9a772dfa54bbdd0fb414412d73db3b/MAGPIE_filtered_split_random.jsonl|c08744eb74c7f435117bf31bf1ed3f9ff3a7d92e67ed152d28319c582331959b|downloads/magpie/MAGPIE_filtered_split_random.jsonl"
)
# Used on the phone, not by the build. --phone-models fetches the Tensor G6 builds (Pixel 11); --phone-models=G5
# the Tensor G5 builds (Pixel 10); --phone-models=all both.
PHONE_MODELS=(
  "Gemma 4 E2B for Tensor G5 (Pixel 10)|$HF_GEMMA/gemma-4-E2B-it_Google_Tensor_G5.litertlm|72d056066f34362adcecf6b76995de67ad899f6f33dfe9079593c1acd2984191|models/gemma-4-E2B-it_Google_Tensor_G5.litertlm"
  "EmbeddingGemma 2 270M for Tensor G5 (Pixel 10)|$HF_EMBED/embeddinggemma-2-text-270m_Google_Tensor_G5.litertlm|f066663433a31a8228b46f3271d2714a3b72a341ed4563cbc6d90f2e3dd0162d|models/embeddinggemma-2-text-270m_Google_Tensor_G5.litertlm"
)
PHONE_MODELS_G6=(
  "Gemma 4 E2B for Tensor G6 (Pixel 11)|$HF_GEMMA_G6/gemma-4-E2B-it_Google_Tensor_G6.litertlm|d6cbe8d625f4965a8c32565f65ae774d19598d0d967a4c2101a7e04988daaf58|models/gemma-4-E2B-it_Google_Tensor_G6.litertlm"
  "EmbeddingGemma 2 270M for Tensor G6 (Pixel 11)|$HF_EMBED/embeddinggemma-2-text-270m_Google_Tensor_G6.litertlm|4cd282395a7b611ec8dec95160cd31a1f471a7b1cde1fc71717aa539c2a29883|models/embeddinggemma-2-text-270m_Google_Tensor_G6.litertlm"
)
# Python packages: exact versions and hashes (fetched with curl, because some TLS-inspecting proxies break uv and pip).
WHEELS=(
  "litert-lm-api|0.19.2|litert_lm_api-0.19.2-py3-none-manylinux_2_27_x86_64.whl|e1f470487b9cac4870dc31c372921e8009ec62ca844b1d5ca55963330231791d"
  "tqdm|4.70.1|tqdm-4.70.1-py3-none-any.whl|c293e525e6fef9c20e8728fd4612df02a0aa31bb5fe91ecd93e123b1b7bffa73"
  # For tools/build_encyclopedia.py (Wikipedia ZIM -> encyclopedia.db)
  "libzim|4.1.0|libzim-4.1.0-cp311-abi3-manylinux_2_27_x86_64.manylinux_2_28_x86_64.whl|cd26c60e90a2d7f619a6db98e89892d1f429cdbb80d47a4318a659b1d985db1f"
  "lxml|6.2.1|lxml-6.2.1-cp311-cp311-manylinux_2_26_x86_64.manylinux_2_28_x86_64.whl|e00bf11565ee75e55d552e80bb59b9691bdaa91f7b9bf8d5bec2c41910c286bc"
)

# ------------------------------------------------------------------ helpers
say() { printf '\n== %s\n' "$*"; }
die() { printf '\nERROR: %s\n' "$*" >&2; exit 1; }

verified() { [ -f "$1" ] && echo "$2  $1" | sha256sum -c --status; }

# fetch URL SHA256 DEST: resumable, verified, stops on a content-filter block.
fetch() {
  local url=$1 sha=$2 dest=$3 headers attempt
  verified "$dest" "$sha" && { echo "  ok (already downloaded and verified)"; return; }
  mkdir -p "$(dirname "$dest")"
  headers=$(mktemp)
  for attempt in $(seq 1 100); do
    : >"$headers"
    curl -q -fsSL -C - --retry 3 --connect-timeout 20 --speed-limit 10000 --speed-time 60 \
         -D "$headers" -o "$dest.part" "$url" || true
    if grep -qi '^x-dg-blocked' "$headers"; then
      rm -f "$headers"; die "a content filter blocked $url. Ask your administrator to allow it; do not work around it."
    fi
    if grep -qE '^HTTP/[0-9.]+ (403|404|410)' "$headers"; then
      rm -f "$headers"; die "the server refused $url (it may have moved or changed; see tools/README.md)."
    fi
    if verified "$dest.part" "$sha"; then
      mv "$dest.part" "$dest"; rm -f "$headers"; echo "  downloaded and verified"; return
    fi
    # A complete file with the wrong hash means the source changed: stop rather than build from something else.
    local size_now; size_now=$(stat -c %s "$dest.part" 2>/dev/null || echo 0)
    local size_remote; size_remote=$(curl -q -fsSI "$url" 2>/dev/null | tr -d '\r' | awk 'tolower($1)=="content-length:"{v=$2} END{print v+0}')
    if [ "$size_remote" -gt 0 ] && [ "$size_now" -ge "$size_remote" ]; then
      rm -f "$headers"
      die "$dest.part is complete but its checksum differs from the pinned one: the source has changed. See tools/README.md."
    fi
    echo "  interrupted at $size_now bytes; retrying ($attempt)"; sleep 15
  done
  rm -f "$headers"; die "could not download $url after many attempts"
}

fetch_list() {
  local item name url sha path
  for item in "$@"; do
    IFS='|' read -r name url sha path <<<"$item"
    echo "- $name"
    fetch "$url" "$sha" "$DATA/$path"
  done
}

setup_python() {
  local item name version file sha url
  mkdir -p "$DL/wheels"
  for item in "${WHEELS[@]}"; do
    IFS='|' read -r name version file sha <<<"$item"
    echo "- $name $version"
    if ! verified "$DL/wheels/$file" "$sha"; then
      url=$(curl -q -fsSL "https://pypi.org/pypi/$name/$version/json" |
            python3 -c "import json,sys; print(next(u['url'] for u in json.load(sys.stdin)['urls'] if u['filename']=='$file'))")
      fetch "$url" "$sha" "$DL/wheels/$file"
    else
      echo "  ok (already downloaded and verified)"
    fi
  done
  if [ ! -x "$VENV/bin/python" ]; then
    if command -v uv >/dev/null; then uv venv --python 3.11 "$VENV"
    else python3 -c 'import sys; assert sys.version_info >= (3, 10), "Python 3.10+ needed"' && python3 -m venv "$VENV"; fi
  fi
  if command -v uv >/dev/null; then
    uv pip install --python "$VENV/bin/python" --offline --no-deps --quiet "$DL"/wheels/*.whl
  else
    "$VENV/bin/python" -m pip install --no-index --no-deps --quiet "$DL"/wheels/*.whl
  fi
}

# ------------------------------------------------------------------ main
download_only=0; phone=; build_args=()
for arg in "$@"; do
  case "$arg" in
    --download-only) download_only=1 ;;
    --phone-models|--phone-models=G6|--phone-models=g6) phone=G6 ;;
    --phone-models=G5|--phone-models=g5) phone=G5 ;;
    --phone-models=all) phone=all ;;
    *) build_args+=("$arg") ;;
  esac
done

for tool in curl sha256sum python3; do command -v $tool >/dev/null || die "$tool is required"; done
[ "$(uname -m)" = x86_64 ] || die "the Gemma runtime wheel pinned here is for Linux x86_64"
mkdir -p "$DATA/work"

say "Downloading and verifying inputs into $DATA"
fetch_list "${INPUTS[@]}"
case "$phone" in
  G6) fetch_list "${PHONE_MODELS_G6[@]}" ;;
  G5) fetch_list "${PHONE_MODELS[@]}" ;;
  all) fetch_list "${PHONE_MODELS[@]}" "${PHONE_MODELS_G6[@]}" ;;
esac

say "Python environment ($VENV)"
setup_python

[ $download_only = 1 ] && { say "Inputs ready."; exit 0; }

# Webster's 1913 (Project Gutenberg #660-#670, public domain) is optional and placed by hand in
# $DL/webster, because some sections cannot be fetched behind every content filter. Each file must match
# tools/webster.sha256; without them the build simply skips Webster's etymologies and usage notes.
if [ -d "$DL/webster" ]; then
  say "Checking Webster's 1913 sections"
  (cd "$DL/webster" && sha256sum --quiet -c "$TOOLS/webster.sha256") || die "a Webster's file in $DL/webster differs from tools/webster.sha256"
  echo "  all sections verified"
fi

WORDNET_DB="$DL/oewn-2025/wordnet.db"
if [ ! -f "$WORDNET_DB" ]; then
  say "Converting WordNet"
  python3 -I -B "$TOOLS/build_dictionary.py" "$DL/oewn-2025/english-wordnet-2025.xml.gz" "$WORDNET_DB"
fi

say "Building the dictionary (Ctrl+C is safe; run again to continue)"
log="$DATA/work/build-$(date +%Y%m%d-%H%M).log"
echo "Log: $log"
if [ "$(cat /sys/class/power_supply/AC*/online 2>/dev/null | head -1)" = 0 ]; then
  echo "Note: running on battery. Plug in for long runs."
fi
run=("$VENV/bin/python" -u -B "$TOOLS/build_full_dictionary.py"
     --wiktionary "$DL/wiktionary/kaikki.org-dictionary-English.jsonl" --wordnet "$WORDNET_DB"
     --gemma "$MODELS/gemma-4-E2B-it.litertlm" --embedder "$MODELS/embeddinggemma-2-text-270m.litertlm"
     --magpie "$DL/magpie/MAGPIE_filtered_split_random.jsonl" --webster "$DL/webster"
     --work "$DATA/work" "${build_args[@]}")
if command -v systemd-inhibit >/dev/null; then  # keep the computer awake while it runs
  run=(systemd-inhibit --what=sleep:idle --who="dictionary build" --why="building the dictionary database" "${run[@]}")
fi
exec "${run[@]}" 2> >(tee -a "$log" >&2)
