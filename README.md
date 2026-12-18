# Infinite Dictionary

An offline English dictionary for Android, built to be the only app on a locked-down phone with no network.
It shows plain-English definitions first, every part of speech, pronunciation, and where each word comes from.
On a Pixel 11 (or Pixel 10), Gemma runs on the phone's TPU to explain words and sentences; nothing leaves the device.

## What it does

- **Plain definitions first.** Each meaning has a short, non-circular definition in simple words, written by
  Gemma ahead of time and checked automatically. Each dictionary's own wording is one tap away, with its source.
- **Parts of speech as spines.** Every part of speech is a colored, cloth-bound spine; the open one shows all its
  meanings, with labels, examples and similar words.
- **Etymology after the definitions.** A line of descent from the oldest recorded form to English (dashed where
  scholars reconstructed a step), then the full etymology text, labeled with its source. Etymologies come only
  from sources, never from Gemma.
- **Usage notes.** Webster's 1913 discussions of near-synonyms, such as how *gallant*, *brave* and *courageous*
  differ.
- **Idioms and phrases.** Each word lists the idioms, phrases and proverbs that contain it, and idioms show
  real sentences using them figuratively and literally.
- **Tap any word to look it up.** Every word in a definition, example or etymology opens its entry (inflected forms
  lead to the base word). A trail of the words followed shows at the top, to work back through a chain of
  unclear words.
- **Reading levels.** *Kids*, *High school* or *College*, chosen on the home screen. Below College, each part of
  speech shows only its common meanings (3 or 6), leaving out old, rare and regional senses (Kids also slang and
  offensive ones) and meanings that repeat one already shown; Kids read plain definitions with a one-line origin.
  *Show all meanings* reveals the rest; nothing is removed from the dictionary.
- **Daily reading log.** Words looked up count automatically. Definitions cleared and derivations read count
  when you mark them, once per item per day. Tap a count to list that day's words and open them again. Earlier
  days are listed the same way, and the counts can be reset. Kept only on the device.
- **Search by meaning.** Type a description (*refusing to change your mind*, *a person who loves books*) and
  *Close in meaning* lists words whose definitions match it, even with no words in common, using EmbeddingGemma
  and vectors of every definition made ahead of time.
- **Gemma assistant.** *Ask Gemma about this word* on every entry; *Explain this sentence* and *Find a word for
  this* on the home screen. Gemma answers only from dictionary entries, which it lists as tappable sources, and
  never writes word histories. Conversations are kept in memory only.
- **About 650,000 words and 970,000 meanings,** including function words, idioms, phrases and proverbs, from
  Wiktionary and Open English WordNet with duplicate meanings merged.
- **Encyclopedia (optional).** With `encyclopedia.db` installed, entries end with the word's encyclopedia
  article, search also lists articles by subject, and articles open in the app with their pictures and links
  between them. Built on the laptop from a Wikipedia ZIM file (Kiwix) by `tools/build-encyclopedia.sh`, offline,
  in a few hours: any article mentioning an excluded subject anywhere on the page is dropped whole, with links,
  redirects and images that only it used, and a final pass checks everything kept.
- **Fully offline.** The app has no network permission and turns off cloud backup and device-to-device transfer.
- **Subject exclusion.** Terms in `tools/excluded_terms.txt` are removed from every source at build time, checked
  by tests, and declined by the assistant.

## Repository layout

| Path | What |
|---|---|
| `app/` | The Android app (Kotlin 2.4, Jetpack Compose) |
| `tools/build.sh` | Fetches every input at a pinned, hash-checked version and builds the dictionary database |
| `tools/build_full_dictionary.py` | The build stages: import, embed, merge, plain definitions, assemble |
| `tools/build_dictionary.py` | Converts Open English WordNet into an intermediate database |
| `tools/webster.py`, `tools/brewer.py` | Parsers for Webster's 1913 (used) and Brewer's 1895 (not used: the scan is too error-prone) |
| `tools/excluded_terms.txt` | Subject matter left out of every source |
| `tools/README.md` | Details of the build, its inputs and how long each stage takes |

Large files (the dictionary database, source data, models) are not stored in Git. `tools/build.sh` recreates them.

## Building

**App:** open the project in Android Studio (Rabbit 2 or newer), or run `./gradlew :app:assembleDebug`.
The app targets Android 17 (API 37).

**Dictionary:** on a Linux x86_64 computer, preferably with an NVIDIA GPU:

```
tools/build.sh            # Ctrl+C is safe; run again to continue
```

It writes `~/android-dev/work/dictionary.db`. The full run takes days, mostly writing plain definitions;
the database can be assembled at any point with `tools/build.sh --stage assemble`. Webster's 1913 is optional and
placed by hand; see `tools/README.md`.

**Install on a device.** `tools/install-on-device.sh` does everything for the connected phone (set
`ANDROID_SERIAL` when several are connected). By hand: the dictionary and models are too large to bundle in the
app, so copy them to the app's folder (uninstalling the app deletes them):

```
adb push ~/android-dev/work/dictionary.db /sdcard/Android/data/com.hb.infinitedictionary/files/dictionary.db

adb push ~/android-dev/work/dictionary.vec /sdcard/Android/data/com.hb.infinitedictionary/files/dictionary.vec
adb push ~/android-dev/work/encyclopedia.db /sdcard/Android/data/com.hb.infinitedictionary/files/   # optional

# Pixel 11 (Tensor G6): runs on the TPU. On a Pixel 10 (Tensor G5), the same with _G5.
adb push ~/android-dev/models/gemma-4-E2B-it_Google_Tensor_G6.litertlm /sdcard/Android/data/com.hb.infinitedictionary/files/
adb push ~/android-dev/models/embeddinggemma-2-text-270m_Google_Tensor_G6.litertlm /sdcard/Android/data/com.hb.infinitedictionary/files/
# Any phone, and the fallback on Tensor phones: the CPU builds
adb push ~/android-dev/models/gemma-4-E2B-it.litertlm /sdcard/Android/data/com.hb.infinitedictionary/files/
adb push ~/android-dev/models/embeddinggemma-2-text-270m.litertlm /sdcard/Android/data/com.hb.infinitedictionary/files/
```

The TPU build of Gemma has to be read from the app's internal storage: the TPU loader's reads (`preadv2`) fail on
shared storage. The first time Gemma starts, the app moves it in from the shared folder (about half a minute,
once). For debug builds, `tools/install-on-device.sh` copies it straight there with `run-as`.

Without the dictionary the app says where to copy it; without a model the assistant says it is not installed.
The app picks the TPU build for its own chip (read from `Build.SOC_MODEL`), otherwise the CPU build.
`tools/build.sh --download-only --phone-models` downloads the Tensor G6 builds (`--phone-models=G5` for a
Pixel 10). `tools/install-on-device.sh` does all of the above for whichever phone is connected.

## Status

- Tested on the Android 17 emulator: dictionary, search, tapped words and trail, idioms, reading log.
- Tested on a Pixel 11 Pro (Tensor G6, Android 17), all 14 on-device tests passing: search by meaning (about
  1 s) and the Gemma assistant run on the TPU (Gemma answers a word question in about 2 s, against about 7 s on
  the CPU). What that needed:
  - the manifest declares `android.hardware.npu`: Android 17 blocks apps that target it from the NPU otherwise;
  - the TPU build of Gemma in the app's internal storage (see above);
  - Google's Tensor runtime 2.4.x, matching LiteRT-LM 0.19.1;
  - queries labelled `task: question answering | query:` for EmbeddingGemma (9 of 9 test descriptions found an
    expected word in the top 30, against 5 of 9 unlabelled).
- The phone's TPU service also has an allowlist, but only for compiling models on the phone. The models used
  here come precompiled, so the app works without it; the log shows a harmless "not in the EdgeTPU allowed
  list" line. If the TPU fails, both models fall back to their CPU builds.
- Branch `lite-android7`: a dictionary-only build (no Gemma) for Android 7.1 and 32-bit phones, tested on a
  Moto G 2014 running LineageOS.

## Tests

```
./gradlew :app:testDebugUnitTest                      # includes a scan of every bundled file for excluded terms
python3 -B tools/test_exclusions.py
~/android-dev/venv/bin/python -B tools/test_encyclopedia.py
python3 -B tools/test_webster.py
python3 -B tools/test_brewer.py
~/android-dev/venv/bin/python -B tools/test_build.py
~/android-dev/venv/bin/python -B tools/test_plain.py
```

On-device tests read the real dictionary, so run them with `adb` rather than Gradle, which uninstalls the app
(and with it the dictionary) afterwards:

```
./gradlew :app:assembleDebugAndroidTest
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w com.hb.infinitedictionary.test/androidx.test.runner.AndroidJUnitRunner
```

`SemanticSearchTest` and `GemmaAssistantTest` skip themselves when the models are not on the device; on a phone
with them they report whether the TPU was used and how long each step took.

## Data and licenses

| Source | License |
|---|---|
| [Wiktionary](https://en.wiktionary.org), via the [kaikki.org](https://kaikki.org) English extract | CC BY-SA 4.0 |
| [Open English WordNet](https://github.com/globalwordnet/english-wordnet) 2025, based on Princeton WordNet 3.1 | CC BY 4.0, WordNet License |
| Webster's Revised Unabridged Dictionary (1913), [Project Gutenberg](https://www.gutenberg.org) #660–#670 | Public domain |
| [MAGPIE](https://github.com/hslh/magpie-corpus) idiom corpus (sentences from the British National Corpus) | CC BY 4.0; BNC terms apply to the sentences |
| [Gentium Book Plus](https://software.sil.org/gentium/) typeface | SIL Open Font License 1.1 |
| Gemma 4 E2B and EmbeddingGemma 2 models, LiteRT-LM runtime and Google Tensor dispatch library | Apache 2.0 |

Because the dictionary contains Wiktionary text, the built database is shared under CC BY-SA 4.0.
The license texts are in `app/src/main/assets/` and shown in the app. Plain definitions are machine-written
and may be wrong; the sources' own wording is always shown alongside. The MAGPIE sentences come from the
British National Corpus, whose terms limit use to non-commercial purposes.

A license for this project's own code has not been chosen yet.
