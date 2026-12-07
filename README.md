# Infinite Dictionary

An offline English dictionary for Android, built to be the only app on a locked-down phone with no network.
It shows plain-English definitions first, every part of speech, pronunciation, and where each word comes from.
On a Pixel 10, Gemma models run on the phone's TPU for search by meaning and explanations; nothing leaves the device.

## What it does

- **Plain definitions first.** Each meaning has a short, non-circular definition in simple words, written by
  Gemma ahead of time and checked automatically. The dictionaries' own wording is one tap away, with its source.
- **Parts of speech as spines.** Every part of speech is a colored, cloth-bound spine; the open one shows all its
  meanings, with labels, examples and similar words.
- **Etymology after the definitions.** A line of descent from the oldest recorded form to English (dashed where
  scholars reconstructed a step), then the full etymology text. Etymologies come only from sources, never from Gemma.
- **About 650,000 words and 970,000 meanings,** including function words, idioms, phrases and proverbs, from
  Wiktionary and Open English WordNet with duplicate meanings merged.
- **Fully offline.** The app has no network permission and turns off cloud backup and device-to-device transfer.

## Repository layout

| Path | What |
|---|---|
| `app/` | The Android app (Kotlin, Jetpack Compose) |
| `tools/build.sh` | Downloads every input at a pinned, hash-checked version and builds the dictionary database |
| `tools/build_full_dictionary.py` | The build stages: import, embed, merge, plain definitions, assemble |
| `tools/build_dictionary.py` | Converts Open English WordNet into an intermediate database |
| `tools/excluded_terms.txt` | Subject matter left out of every source; enforced at build time and by tests |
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
the database can be assembled at any point with `tools/build.sh --stage assemble`. See `tools/README.md`.

**Install the dictionary on a device** (it is not bundled in the app, because of its size):

```
adb push ~/android-dev/work/dictionary.db /sdcard/Android/data/com.hb.infinitedictionary/files/dictionary.db
```

Uninstalling the app deletes it. Without it, the app explains where to copy it.

## Tests

```
./gradlew :app:testDebugUnitTest                      # includes a scan of every bundled file for excluded terms
python3 -B tools/test_exclusions.py
~/android-dev/venv/bin/python -B tools/test_build.py
```

On-device tests read the real dictionary, so run them with `adb` rather than Gradle, which uninstalls the app
(and with it the dictionary) afterwards:

```
./gradlew :app:assembleDebugAndroidTest
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w com.hb.infinitedictionary.test/androidx.test.runner.AndroidJUnitRunner
```

## Data and licenses

| Source | License |
|---|---|
| [Wiktionary](https://en.wiktionary.org), via the [kaikki.org](https://kaikki.org) English extract | CC BY-SA 4.0 |
| [Open English WordNet](https://github.com/globalwordnet/english-wordnet) 2025, based on Princeton WordNet 3.1 | CC BY 4.0, WordNet License |
| [MAGPIE](https://github.com/hslh/magpie-corpus) idiom corpus (sentences from the British National Corpus) | CC BY 4.0; BNC terms apply to the sentences |
| [Gentium Book Plus](https://software.sil.org/gentium/) typeface | SIL Open Font License 1.1 |
| Gemma 4 E2B and EmbeddingGemma 2 models (LiteRT-LM builds) | Apache 2.0 |

Because the dictionary contains Wiktionary text, the built database is shared under CC BY-SA 4.0.
The full license texts are in `app/src/main/assets/` and shown in the app. Plain definitions are machine-written
and may be wrong; the sources' own wording is always shown alongside.

A license for this project's own code has not been chosen yet.
