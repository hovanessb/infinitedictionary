# Building the dictionary

The app's dictionary is built on a computer, not on the phone, by `tools/build.sh`.
It downloads every input at a pinned version, checks each against a recorded SHA-256 hash,
sets up a Python environment, and runs the build. Nothing large is stored in this repository.

```
tools/build.sh                  # everything; Ctrl+C is safe, run again to continue
tools/build.sh --hours 8        # stop the long stages after 8 hours
tools/build.sh --test           # small end-to-end run in ~/android-dev/work/test
tools/build.sh --download-only  # only fetch and verify inputs
tools/build.sh --phone-models   # also fetch the Tensor G6 models used on a Pixel 11 (=G5: Pixel 10; =all)
tools/build.sh --stage assemble # rewrite the final database from whatever is done so far
tools/build.sh --redo merge     # redo a stage and everything after it
```

The result is `~/android-dev/work/dictionary.db`. Copy it to a device with:

```
adb push ~/android-dev/work/dictionary.db /sdcard/Android/data/com.hb.infinitedictionary/files/dictionary.db
```

## Inputs

| Input | License | Used for |
|---|---|---|
| Wiktionary English extract, kaikki.org, 2026-10-30 | CC BY-SA 4.0 | Definitions, parts of speech, pronunciation, etymology, idioms |
| Open English WordNet 2025 | CC BY 4.0 (with the Princeton WordNet License) | Definitions and synonyms |
| Gemma 4 E2B (LiteRT-LM) | Apache 2.0 | Plain definitions; judging close merge calls |
| EmbeddingGemma 2 text 270M (LiteRT-LM) | Apache 2.0 | Meaning similarity; search by meaning |
| Webster's Revised Unabridged Dictionary, 1913 (Project Gutenberg #660–#670), placed by hand in `~/android-dev/downloads/webster`, checked against `tools/webster.sha256` | Public domain | Etymologies for words with none, and usage notes |
| MAGPIE corpus (Haagsma et al. 2020) | CC BY 4.0; sentences from the British National Corpus, whose own license limits use to non-commercial purposes | Example sentences for idioms, figurative and literal |

The built dictionary contains Wiktionary text, so it is shared under CC BY-SA 4.0. The app shows each license.

If a source changes (kaikki.org regenerates its extracts), the download stops with a checksum error instead of
building from different data. To move to a new version deliberately, update its URL and hash in `tools/build.sh`.

## Stages

`build_full_dictionary.py` runs `import`, `embed`, `merge`, `plain`, then `assemble`. Each saves progress
in `~/android-dev/work/work.db`. On a laptop GTX 1650 Ti: import about an hour, embedding about 10 hours,
merging a few hours, plain definitions about 11 days for all ~970,000 meanings (most common words first),
assembly a few minutes.

## Rules the build enforces

- Subject exclusion: every term in `excluded_terms.txt` is removed from every field of every source, and
  assembly refuses to finish if any remains. The owner keeps a separate dictionary for that subject.
- Gemma never writes etymologies or definitions that replace the sources. Its plain definitions are checked
  (not circular, simple words, same meaning) and each dictionary's own wording is kept alongside.
- Vulgar, offensive and derogatory senses are left out unless `--keep-sensitive` is given.

## Tests

```
python3 -B tools/test_exclusions.py
~/android-dev/venv/bin/python -B tools/test_build.py
```
