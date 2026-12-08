#!/usr/bin/env python3
"""Build the app's dictionary from Wiktionary and WordNet, on this computer.

    ~/android-dev/build-dictionary.sh              run every stage, resuming where it stopped
    ~/android-dev/build-dictionary.sh --stage plain --hours 6
    ~/android-dev/build-dictionary.sh --test       a small end-to-end run into a separate folder

Stages, in order. Each saves its progress as it goes, so Ctrl+C is safe and a rerun continues:
  import    read Wiktionary and WordNet, applying the subject exclusion and the content settings
  embed     score every meaning with EmbeddingGemma (also used for search by meaning in the app)
  merge     combine definitions that mean the same thing across dictionaries; Gemma decides close calls
  plain     write and check a plain-English definition for every merged meaning, most common words first
  assemble  write the final database for the app, then check it

The final database is usable after any amount of the plain stage: meanings without an accepted
plain definition simply show the dictionary's own wording.
"""
import argparse
import json
import os
import re
import signal
import sqlite3
import struct
import sys
import time
import unicodedata

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from exclusions import keep_examples, mentions  # noqa: E402
import plain_definitions as plain_lib  # noqa: E402

HOME = os.path.expanduser("~")
DEFAULTS = {
    "wiktionary": f"{HOME}/android-dev/downloads/wiktionary/kaikki.org-dictionary-English.jsonl",
    "wordnet": f"{HOME}/android-dev/downloads/oewn-2025/wordnet.db",
    "gemma": f"{HOME}/android-dev/models/gemma-4-E2B-it.litertlm",
    "embedder": f"{HOME}/android-dev/models/embeddinggemma-2-text-270m.litertlm",
    "magpie": f"{HOME}/android-dev/downloads/magpie/MAGPIE_filtered_split_random.jsonl",
    "webster": f"{HOME}/android-dev/downloads/webster",
    "work": f"{HOME}/android-dev/work",
}
DIMENSIONS = 256
# Gemma's input limit is about 1,024 tokens for these runs. Characters are a safe proxy: ~4 per token.
MAX_PROMPT_CHARS = 1600
MAX_SYNONYMS = 20
SCHEMA_VERSION = 1

POS_NAMES = {
    "noun": "noun", "verb": "verb", "adj": "adjective", "adv": "adverb", "pron": "pronoun",
    "prep": "preposition", "conj": "conjunction", "intj": "interjection", "det": "determiner",
    "article": "article", "num": "numeral", "particle": "particle", "contraction": "contraction",
    "prefix": "prefix", "suffix": "suffix", "phrase": "phrase", "prep_phrase": "phrase", "proverb": "proverb",
}
SKIP_SENSE_TAGS = {"form-of", "alt-of", "misspelling", "no-gloss"}
SENSITIVE_TAGS = {"vulgar", "offensive", "derogatory", "slur", "ethnic"}
LINEAGE_TEMPLATES = {"inh", "inh+", "bor", "bor+", "lbor", "der", "der+", "uder", "ubor", "slbor", "obor"}
LINEAGE_PREFIX = re.compile(r"^(Inherited|Borrowed|Learned borrowing|Derived|Semi-learned borrowing|Orthographic borrowing)"
                            r"\s+from\s+", re.I)

stop_requested = False


def request_stop(*_):
    global stop_requested
    if stop_requested:
        sys.exit("\nStopped immediately. Progress up to the last save is kept.")
    stop_requested = True
    print("\nFinishing the current item, then stopping. Press Ctrl+C again to stop at once.", flush=True)


def normalize(text):
    plain = "".join(c for c in unicodedata.normalize("NFD", text) if unicodedata.category(c) != "Mn")
    return " ".join(plain.lower().split())


def searchable(text):
    return " ".join("".join(c if c.isalnum() else " " for c in normalize(text)).split())


def progress(iterable=None, **kw):
    from tqdm import tqdm
    return tqdm(iterable, dynamic_ncols=True, smoothing=0.05, **kw)


def pack(vector):
    return struct.pack(f"{len(vector)}e", *vector)  # float16


def unpack(blob):
    return struct.unpack(f"{len(blob) // 2}e", blob)


def dot(a, b):
    return sum(x * y for x, y in zip(a, b))


# ---------------------------------------------------------------- work database

def open_work(path):
    db = sqlite3.connect(path)
    db.execute("PRAGMA journal_mode=WAL")
    db.executescript("""
    CREATE TABLE IF NOT EXISTS state(key TEXT PRIMARY KEY, value TEXT);
    CREATE TABLE IF NOT EXISTS entry(id INTEGER PRIMARY KEY, word TEXT NOT NULL, pos TEXT NOT NULL, source TEXT NOT NULL,
        ipa TEXT, etymology TEXT, steps TEXT, priority INTEGER NOT NULL DEFAULT 0);
    CREATE INDEX IF NOT EXISTS entry_word ON entry(word, pos);
    CREATE TABLE IF NOT EXISTS sense(id INTEGER PRIMARY KEY, entry_id INTEGER NOT NULL, position INTEGER NOT NULL,
        definition TEXT NOT NULL, labels TEXT, example TEXT, synonyms TEXT);
    CREATE INDEX IF NOT EXISTS sense_entry ON sense(entry_id);
    CREATE TABLE IF NOT EXISTS form(norm TEXT NOT NULL, word TEXT NOT NULL, PRIMARY KEY(norm, word)) WITHOUT ROWID;
    CREATE TABLE IF NOT EXISTS vec(sense_id INTEGER PRIMARY KEY, v BLOB NOT NULL);
    CREATE TABLE IF NOT EXISTS judged(a INTEGER, b INTEGER, same INTEGER, PRIMARY KEY(a, b)) WITHOUT ROWID;
    CREATE TABLE IF NOT EXISTS judged2(a INTEGER, b INTEGER, same INTEGER, PRIMARY KEY(a, b)) WITHOUT ROWID;
    CREATE TABLE IF NOT EXISTS meaning_of(sense_id INTEGER PRIMARY KEY, meaning INTEGER NOT NULL);
    CREATE INDEX IF NOT EXISTS meaning_of_meaning ON meaning_of(meaning);
    CREATE TABLE IF NOT EXISTS plain(meaning INTEGER PRIMARY KEY, text TEXT, similarity REAL, problems TEXT,
        accepted INTEGER, prompt_version INTEGER);
    """)
    return db


def get_state(db, key):
    row = db.execute("SELECT value FROM state WHERE key = ?", (key,)).fetchone()
    return row[0] if row else None


def set_state(db, key, value):
    db.execute("INSERT OR REPLACE INTO state VALUES(?, ?)", (key, str(value)))
    db.commit()


# ---------------------------------------------------------------- import

PLACEHOLDER = re.compile(r"^Used other than [^:]{1,60}: see ", re.I)


def is_placeholder(definition):
    """Wiktionary's "Used other than figuratively or idiomatically: see break, the, ice." points elsewhere; it is
    not a definition."""
    return bool(PLACEHOLDER.match(definition or ""))


def lineage(entry):
    """Etymology steps from Wiktionary's structured templates, oldest first. Only what the source states."""
    steps, seen = [], set()
    for t in entry.get("etymology_templates") or []:
        if t.get("name") not in LINEAGE_TEMPLATES:
            continue
        args = t.get("args") or {}
        term = (args.get("3") or "").strip()
        shown = (args.get("4") or args.get("alt") or term).strip()
        if not term or (args.get("2"), term) in seen:
            continue
        seen.add((args.get("2"), term))
        expansion = LINEAGE_PREFIX.sub("", t.get("expansion") or "")
        language = expansion.split(shown)[0].strip() if shown and shown in expansion else expansion.split(" ")[0]
        gloss = (args.get("5") or args.get("t") or args.get("gloss") or "").strip()
        note = language + (f", “{gloss}”" if gloss else "")
        steps.append({"form": shown, "note": note, "uncertain": term.startswith("*")})
    return list(reversed(steps))


def wiktionary_entries(path, limit, keep_sensitive):
    with open(path, "rb") as f:
        for n, raw in enumerate(f):
            if limit and n >= limit:
                return
            if not raw.endswith(b"\n"):
                return  # partly downloaded file: ignore the unfinished last line
            entry = json.loads(raw)
            pos = POS_NAMES.get(entry.get("pos"))
            word = entry.get("word") or ""
            forms_of = [w.get("word") for s in entry.get("senses", []) for w in s.get("form_of") or [] if w.get("word")]
            if not pos or mentions(word):
                yield None, word, forms_of
                continue
            senses = []
            for s in entry.get("senses", []):
                tags = set(s.get("tags") or [])
                if tags & SKIP_SENSE_TAGS or not s.get("glosses"):
                    continue
                if not keep_sensitive and tags & SENSITIVE_TAGS:
                    continue
                gloss = s["glosses"][-1].strip()
                if is_placeholder(gloss):
                    continue
                labels = [t for t in (s.get("tags") or []) if t not in {"countable", "uncountable", "transitive",
                                                                       "intransitive", "not-comparable"}]
                context = [gloss, *s.get("raw_glosses", []), *labels, s.get("qualifier") or "",
                           *(c.get("name", "") for c in s.get("categories") or []), *(s.get("topics") or [])]
                if any(mentions(text) for text in context):
                    continue
                examples = [e.get("text", "") for e in s.get("examples") or []
                            if e.get("type") == "example" and len(e.get("text", "")) < 200]
                synonyms = [re.sub(r"\[.*", "", x.get("word", "")).strip() for x in s.get("synonyms") or []]
                synonyms = [x for x in synonyms if x and x != word and not mentions(x)]
                senses.append((gloss, labels, (keep_examples(examples) or [None])[0], synonyms,
                               len(s.get("translations") or [])))
            etymology = entry.get("etymology_text") or None
            steps = lineage(entry)
            if etymology and mentions(etymology):
                etymology, steps = None, []
            steps = [s for s in steps if not mentions(s["form"] + " " + s["note"])]
            ipa = next((x["ipa"] for x in entry.get("sounds") or [] if x.get("ipa")), None)
            yield {"word": word, "pos": pos, "ipa": ipa, "etymology": etymology, "steps": steps, "senses": senses,
                   "forms": [f.get("form") for f in entry.get("forms") or [] if f.get("form")]}, word, forms_of


def stage_import(db, args):
    if get_state(db, "import") == "done":
        print("import: already done")
        return
    db.executescript("DELETE FROM entry; DELETE FROM sense; DELETE FROM form;")
    size = os.path.getsize(args.wiktionary)
    kept = dropped = 0
    with progress(total=args.limit or size, unit="B" if not args.limit else " entries", unit_scale=not args.limit,
                  desc="import Wiktionary") as bar:
        for entry, word, forms_of in wiktionary_entries(args.wiktionary, args.limit, args.keep_sensitive):
            bar.update(1 if args.limit else len(json.dumps(word)) + 1)
            for base in forms_of:
                if word and base and not mentions(base):
                    db.execute("INSERT OR IGNORE INTO form VALUES(?, ?)", (normalize(word), base))
            if not entry or not entry["senses"]:
                dropped += 1
                continue
            kept += 1
            priority = sum(s[4] for s in entry["senses"]) + len(entry["senses"])
            eid = db.execute("INSERT INTO entry(word, pos, source, ipa, etymology, steps, priority) VALUES(?,?,?,?,?,?,?)",
                             (entry["word"], entry["pos"], "wiktionary", entry["ipa"], entry["etymology"],
                              json.dumps(entry["steps"], ensure_ascii=False) if entry["steps"] else None, priority)).lastrowid
            db.executemany("INSERT INTO sense(entry_id, position, definition, labels, example, synonyms) VALUES(?,?,?,?,?,?)",
                           [(eid, i, g, ", ".join(l) or None, ex, json.dumps(sy, ensure_ascii=False) if sy else None)
                            for i, (g, l, ex, sy, _) in enumerate(entry["senses"])])
            db.executemany("INSERT OR IGNORE INTO form VALUES(?, ?)",
                           [(normalize(f), entry["word"]) for f in entry["forms"] if not mentions(f)])
            if kept % 5000 == 0:
                db.commit()
        if not args.limit:
            bar.n = size
    db.commit()
    print(f"Wiktionary: {kept} entries kept, {dropped} skipped (names, forms, symbols, excluded or empty)")

    words = None
    if args.limit:  # a test run only needs WordNet for the same words
        words = {r[0] for r in db.execute("SELECT DISTINCT word FROM entry")}
    wn = sqlite3.connect(f"file:{args.wordnet}?mode=ro", uri=True)
    rows = wn.execute("""SELECT w.word, s.pos, s.id, s.definition, s.examples FROM word w JOIN sense x ON x.word_id = w.id
                         JOIN synset s ON s.id = x.synset_id ORDER BY w.word, s.pos, x.position""").fetchall()
    entries = {}
    for word, pos, synset, definition, examples in progress(rows, desc="import WordNet", unit=" senses"):
        if words is not None and word not in words:
            continue
        key = (word, pos)
        if key not in entries:
            entries[key] = db.execute("INSERT INTO entry(word, pos, source, priority) VALUES(?,?, 'wordnet', 0)",
                                      (word, pos)).lastrowid
        synonyms = [r[0] for r in wn.execute("""SELECT w.word FROM sense x JOIN word w ON w.id = x.word_id
                                                WHERE x.synset_id = ? AND w.word <> ?""", (synset, word))]
        example = next((e for e in examples.splitlines() if plain_lib.WORD.search(e) and word.lower() in e.lower()), None)
        position = db.execute("SELECT count(*) FROM sense WHERE entry_id = ?", (entries[key],)).fetchone()[0]
        db.execute("INSERT INTO sense(entry_id, position, definition, labels, example, synonyms) VALUES(?,?,?,?,?,?)",
                   (entries[key], position, definition, None, example, json.dumps(synonyms) if synonyms else None))
    db.execute("""UPDATE entry SET priority = priority + 50 WHERE source = 'wiktionary'
                  AND EXISTS (SELECT 1 FROM entry e WHERE e.source = 'wordnet' AND e.word = entry.word)""")
    db.commit()
    set_state(db, "import", "done")
    n = db.execute("SELECT count(*) FROM sense").fetchone()[0]
    print(f"import done: {n} definitions from both dictionaries")


# ---------------------------------------------------------------- embed

def stage_embed(db, args):
    import litert_lm as lm
    todo = db.execute("""SELECT s.id, s.definition FROM sense s JOIN entry e ON e.id = s.entry_id
                         WHERE s.id NOT IN (SELECT sense_id FROM vec)
                         ORDER BY (SELECT count(*) FROM entry o WHERE o.word = e.word AND o.pos = e.pos) > 1 DESC,
                                  e.priority DESC, s.id""").fetchall()
    if not todo:
        print("embed: already done")
        return
    engine = lm.EmbeddingEngine(model_path=args.embedder, backend=backend(lm, args.backend))
    options = lm.EmbeddingOptions(normalize=True, output_size=DIMENSIONS)
    deadline = time.time() + args.hours * 3600 if args.hours else None
    with progress(todo, desc="embed meanings", unit=" defs") as bar:
        for n, (sid, definition) in enumerate(bar, 1):
            db.execute("INSERT INTO vec VALUES(?, ?)", (sid, pack(engine.compute_embedding(definition, options).embedding)))
            if n % 500 == 0:
                db.commit()
            if stop_requested or (deadline and time.time() > deadline):
                break
    db.commit()
    engine.close()


def backend(lm, name):
    return lm.Backend.GPU() if name == "gpu" else lm.Backend.CPU()


# ---------------------------------------------------------------- merge

JUDGE_VERSION = 2
JUDGE = """You decide whether two dictionary definitions of the same word and part of speech are one meaning.
Answer YES only if a reader would use the word in exactly the same situations under both definitions.
Answer NO if:
- one is specialized (technical, scientific, legal, regional, historical) and the other is general;
- one is narrower or broader in a way that changes when the word is used;
- they describe related but different things, such as a person and a quality, or an act and its result.
If you are unsure, answer NO. Reply with YES or NO only."""
JUDGE_EXAMPLES = [
    ("worrying", "adjective", "Inducing worry.", "causing distress or worry or anxiety", "YES"),
    ("combinatory", "adjective", "conditioned on a combination of phonemes", "relating to or involving combinations", "NO"),
    ("solemnize", "verb", "To make solemn, or official, through ceremony or legal act.", "make solemn and grave", "NO"),
    ("blood", "noun", "A person or people related to one by birth.", "the hereditary derivation of an individual", "NO"),
]


def stage_merge(db, args):
    if get_state(db, "merge") == "done":
        print("merge: already done")
        return
    missing = db.execute("SELECT count(*) FROM sense WHERE id NOT IN (SELECT sense_id FROM vec)").fetchone()[0]
    if missing:
        sys.exit(f"merge needs every definition scored first; {missing} still to do. Run the embed stage.")
    groups = db.execute("""SELECT e.word, e.pos FROM entry e GROUP BY e.word, e.pos HAVING count(*) > 1""").fetchall()
    engine = None
    db.execute("DELETE FROM meaning_of")
    next_meaning = 1
    # single-entry words: every sense is its own meaning
    for (sid,) in db.execute("""SELECT s.id FROM sense s JOIN entry e ON e.id = s.entry_id
                               WHERE (SELECT count(*) FROM entry o WHERE o.word = e.word AND o.pos = e.pos) = 1
                               ORDER BY s.id""").fetchall():
        db.execute("INSERT INTO meaning_of VALUES(?, ?)", (sid, next_meaning))
        next_meaning += 1
    merged = judged = 0
    for word, pos in progress(groups, desc="merge dictionaries", unit=" words"):
        senses = db.execute("""SELECT s.id, s.definition, v.v, e.source FROM sense s JOIN entry e ON e.id = s.entry_id
                               JOIN vec v ON v.sense_id = s.id WHERE e.word = ? AND e.pos = ?
                               ORDER BY e.source = 'wiktionary' DESC, e.id, s.position""", (word, pos)).fetchall()
        parent = {s[0]: s[0] for s in senses}

        def root(x):
            while parent[x] != x:
                parent[x] = parent[parent[x]]
                x = parent[x]
            return x

        vectors = {s[0]: unpack(s[2]) for s in senses}
        for i, a in enumerate(senses):
            for b in senses[i + 1:]:
                if root(a[0]) == root(b[0]):
                    continue
                score = dot(vectors[a[0]], vectors[b[0]])
                same = score >= args.merge_above
                # A dictionary's own editors split its senses on purpose, so within one source only near-identical
                # wording merges. Gemma only judges close calls between different dictionaries.
                if a[3] == b[3]:
                    same = score >= args.same_source_above
                elif not same and score >= args.judge_above:
                    row = db.execute("SELECT same FROM judged2 WHERE a = ? AND b = ?", (a[0], b[0])).fetchone()
                    if row is None:  # a NO under the older, looser instructions stays a NO under stricter ones
                        old = db.execute("SELECT same FROM judged WHERE a = ? AND b = ?", (a[0], b[0])).fetchone()
                        row = (0,) if old and old[0] == 0 else None
                    if row is None:
                        if engine is None:
                            import litert_lm as lm
                            engine = lm.Engine(model_path=args.gemma, backend=backend(lm, args.backend), max_num_tokens=1024)
                            sampler = lm.SamplerConfig(temperature=0.0, top_k=1, seed=1)
                        shots = []
                        for w, p_, da, db_, ans in JUDGE_EXAMPLES:
                            shots += [{"role": "user", "content": f"Word: {w} ({p_})\nA: {da}\nB: {db_}"},
                                      {"role": "assistant", "content": ans}]
                        conv = engine.create_conversation(system_message=JUDGE, messages=shots, sampler_config=sampler,
                                                          max_output_tokens=3)
                        try:
                            reply = reply_text(conv.send_message(f"Word: {word} ({pos})\nA: {a[1][:700]}\nB: {b[1][:700]}"))
                        except RuntimeError:
                            reply = "NO"  # when in doubt, keep both definitions
                        finally:
                            conv.close()
                        row = (int(reply.strip().upper().startswith("YES")),)
                        db.execute("INSERT INTO judged2 VALUES(?, ?, ?)", (a[0], b[0], row[0]))
                        judged += 1
                    same = bool(row[0])
                if same:
                    parent[root(b[0])] = root(a[0])
                    merged += 1
        meaning_ids = {}
        for sid, *_ in senses:
            r = root(sid)
            if r not in meaning_ids:
                meaning_ids[r] = next_meaning
                next_meaning += 1
            db.execute("INSERT INTO meaning_of VALUES(?, ?)", (sid, meaning_ids[r]))
        db.commit()
        if stop_requested:
            sys.exit("merge stopped; it restarts from the beginning next time (judgements are kept).")
    set_state(db, "merge", "done")
    total = db.execute("SELECT count(DISTINCT meaning) FROM meaning_of").fetchone()[0]
    print(f"merge done: {total} distinct meanings, {merged} duplicates combined, {judged} close calls judged by Gemma")


def reply_text(reply):
    content = reply.get("content") if isinstance(reply, dict) else getattr(reply, "content", reply)
    if isinstance(content, list):
        content = " ".join(c.get("text", "") for c in content if isinstance(c, dict))
    return str(content or "")


# ---------------------------------------------------------------- plain

def representative(db, meaning):
    """The definition shown for a merged meaning: Wiktionary's wording first, then WordNet's."""
    return db.execute("""SELECT e.word, e.pos, s.definition, s.synonyms FROM meaning_of m JOIN sense s ON s.id = m.sense_id
                         JOIN entry e ON e.id = s.entry_id WHERE m.meaning = ?
                         ORDER BY e.source = 'wiktionary' DESC, s.id LIMIT 1""", (meaning,)).fetchone()


def make_request(word, pos, definition, synonyms, feedback=None):
    """The text sent to Gemma, trimmed so that no entry can exceed its input limit."""
    synonyms = ", ".join(synonyms[:MAX_SYNONYMS]) or "none"
    ask = f"Headword: {word} ({pos})\nSynonyms to avoid: {synonyms}\nDefinition: {definition[:900]}"
    if feedback:
        ask += f"\nYour last answer failed: {'; '.join(feedback)[:300]}. Try again."
    return ask[:MAX_PROMPT_CHARS]


def stage_plain(db, args):
    if get_state(db, "merge") != "done":
        sys.exit("plain needs the merge stage first.")
    import litert_lm as lm
    todo = [r[0] for r in db.execute(f"""
        SELECT m.meaning FROM meaning_of m JOIN sense s ON s.id = m.sense_id JOIN entry e ON e.id = s.entry_id
        WHERE m.meaning NOT IN (SELECT meaning FROM plain WHERE prompt_version = {plain_lib.PROMPT_VERSION})
        GROUP BY m.meaning ORDER BY max(e.priority) DESC, m.meaning""")]
    if not todo:
        print("plain: already done")
        return
    vocabulary = vocabulary_of(db)
    engine = lm.Engine(model_path=args.gemma, backend=backend(lm, args.backend), max_num_tokens=2048)
    sampler = lm.SamplerConfig(temperature=0.3, top_k=40, seed=11)
    shots = []
    for w, pos, syn, d, ans in plain_lib.EXAMPLES:
        shots += [{"role": "user", "content": f"Headword: {w} ({pos})\nSynonyms to avoid: {syn or 'none'}\nDefinition: {d}"},
                  {"role": "assistant", "content": ans}]
    embedder = lm.EmbeddingEngine(model_path=args.embedder, backend=lm.Backend.CPU())
    options = lm.EmbeddingOptions(normalize=True, output_size=DIMENSIONS)
    deadline = time.time() + args.hours * 3600 if args.hours else None
    accepted = 0
    with progress(todo, desc="plain definitions", unit=" meanings") as bar:
        for n, meaning in enumerate(bar, 1):
            word, pos, definition, synonyms_json = representative(db, meaning)
            synonyms = sorted({w for (j,) in db.execute(
                "SELECT s.synonyms FROM meaning_of m JOIN sense s ON s.id = m.sense_id WHERE m.meaning = ?", (meaning,))
                for w in json.loads(j or "[]")})
            original = embedder.compute_embedding(definition, options).embedding
            best = None
            for attempt in range(3):
                conv = engine.create_conversation(system_message=plain_lib.SYSTEM, messages=shots, sampler_config=sampler,
                                                  max_output_tokens=60)
                try:
                    text = reply_text(conv.send_message(make_request(word, pos, definition, synonyms,
                                                                     best[2] if best else None)))
                except RuntimeError as error:  # one bad item must not stop a run of many hours
                    text = ""
                    print(f"\nskipped '{word}': {str(error)[:120]}", file=sys.stderr)
                finally:
                    conv.close()
                text = re.sub(r"\s+", " ", (text.strip().strip('"').splitlines() or [""])[0]).strip()
                similarity = dot(original, embedder.compute_embedding(text or ".", options).embedding)
                issues = plain_lib.problems(word, synonyms, text, vocabulary)
                if similarity < args.min_similarity:
                    issues.append(f"meaning drifted ({similarity:.2f})")
                if best is None or len(issues) < len(best[2]):
                    best = (text, similarity, issues)
                if not issues:
                    break
            text, similarity, issues = best
            accepted += not issues
            db.execute("INSERT OR REPLACE INTO plain VALUES(?,?,?,?,?,?)", (meaning, text, similarity, "; ".join(issues),
                                                                         int(not issues), plain_lib.PROMPT_VERSION))
            db.commit()  # every item, so a crash or power cut loses at most one
            if n % 20 == 0:
                bar.set_postfix(accepted=f"{accepted * 100 // n}%")
            if stop_requested or (deadline and time.time() > deadline):
                break
    db.commit()


def recheck_plain(db, args):
    """Apply the current checks to rewrites already written, without asking Gemma again. Fast."""
    vocabulary = vocabulary_of(db)
    rows = db.execute("SELECT meaning, text, similarity FROM plain WHERE accepted = 0").fetchall()
    now_ok = 0
    for meaning, text, similarity in progress(rows, desc="recheck rejected", unit=" meanings"):
        word, _, _, _ = representative(db, meaning)
        synonyms = sorted({w for (j,) in db.execute(
            "SELECT s.synonyms FROM meaning_of m JOIN sense s ON s.id = m.sense_id WHERE m.meaning = ?", (meaning,))
            for w in json.loads(j or "[]")})
        issues = plain_lib.problems(word, synonyms, text or "", vocabulary)
        if similarity is not None and similarity < args.min_similarity:
            issues.append(f"meaning drifted ({similarity:.2f})")
        if not issues:
            now_ok += 1
        db.execute("UPDATE plain SET problems = ?, accepted = ? WHERE meaning = ?", ("; ".join(issues), int(not issues), meaning))
    db.commit()
    print(f"recheck: {now_ok} of {len(rows)} rejected rewrites pass the current checks")


def forget_rejected(db, which):
    """Let the plain stage rewrite rejected meanings again: all of them, or only multi-word headwords."""
    condition = "" if which == "all" else "AND e.word LIKE '% %'"
    n = db.execute(f"""DELETE FROM plain WHERE accepted = 0 AND meaning IN (
        SELECT m.meaning FROM meaning_of m JOIN sense s ON s.id = m.sense_id JOIN entry e ON e.id = s.entry_id
        WHERE 1 {condition})""").rowcount
    db.commit()
    print(f"cleared {n} rejected rewrites; the plain stage will write them again")


def vocabulary_of(db, size=3000):
    import collections
    counts = collections.Counter()
    for (text,) in db.execute("SELECT definition FROM sense"):
        counts.update(plain_lib.WORD.findall(text.lower()))
    return {w for w, _ in counts.most_common(size)}


# ---------------------------------------------------------------- assemble

def phrase_links(word_ids):
    """(word_id, phrase_id) for each meaningful word inside a multi-word entry, e.g. ice -> break the ice."""
    by_norm = {}
    for word, wid in word_ids.items():
        if " " not in word:
            norm = normalize(word)
            if word == norm or norm not in by_norm:  # the plain lowercase word beats ICE, Ice, etc.
                by_norm[norm] = wid
    for phrase, pid in word_ids.items():
        if " " not in phrase:
            continue
        seen = set()
        for part in plain_lib.WORD.findall(normalize(phrase)):
            if len(part) < 3 or part in plain_lib.FUNCTION_WORDS or part in seen:
                continue
            seen.add(part)
            if part in by_norm:
                yield by_norm[part], pid


def detokenize(text):
    """MAGPIE sentences are tokenized ("comfort ."); put them back into ordinary prose."""
    text = re.sub(r" ([.,;:!?%)\]}])", r"\1", text)
    text = re.sub(r"([(\[{]) ", r"\1", text)
    text = re.sub(r" (n't|'s|'re|'ve|'ll|'d|'m)\b", r"\1", text)
    text = re.sub(r'" (.*?) "', r'"\1"', text)
    text = text.strip()
    for quote in ("'", "‘", "’", '"', "“", "”"):  # a quote mark left over from the surrounding context
        if text.count(quote) == 1 and (text.startswith(quote) or text.endswith(quote)):
            text = text.strip(quote).strip()
    return text


MAGPIE_FIGURATIVE, MAGPIE_LITERAL, MAGPIE_MAX_CHARS = 3, 1, 200


def magpie_examples(rows, word_ids):
    """(word_id, sentence, figurative) for idioms in the dictionary: up to three figurative uses and one literal use,
    shortest first, only from sentences the annotators agreed on."""
    by_idiom = {}
    for row in rows:
        wid = word_ids.get(row["idiom"])
        if wid is None or row["label"] not in ("i", "l") or row["confidence"] < 0.9:
            continue
        context = row["context"]
        sentence = detokenize(context[len(context) // 2])
        if len(sentence) > MAGPIE_MAX_CHARS or mentions(sentence):
            continue
        by_idiom.setdefault((wid, row["label"] == "i"), set()).add(sentence)
    picked = []
    for (wid, figurative), sentences in sorted(by_idiom.items()):
        limit = MAGPIE_FIGURATIVE if figurative else MAGPIE_LITERAL
        # Sentences long enough to show the idiom in context come first, then the rest, shortest first.
        ranked = sorted(sentences, key=lambda s: (not 40 <= len(s) <= 160, len(s), s))
        picked += [(wid, s, int(figurative)) for s in ranked[:limit]]
    return picked


def webster_additions(webster_entries, word_ids, has_etymology):
    """From Webster's 1913: (word_id, etymology) for words with none yet, and (word_id, usage note) pairs.
    Each goes to the plain lowercase word when there is one, never to an acronym like PET."""
    from webster import useful_etymology
    by_norm = {}
    for word, wid in word_ids.items():
        norm = normalize(word)
        if word == norm or norm not in by_norm:
            by_norm[norm] = wid
    etymologies, notes = {}, {}
    for e in webster_entries:
        if mentions(" ".join(e.headwords) + " " + (e.etymology or "") + " " + (e.usage or "")):
            continue
        for head in e.headwords:
            wid = by_norm.get(normalize(head))
            if wid is None:
                continue
            text = useful_etymology(e.etymology)
            if text and wid not in has_etymology:
                etymologies.setdefault(wid, text)
            if e.usage:
                notes.setdefault(wid, e.usage)
    return sorted(etymologies.items()), sorted(notes.items())


def read_webster(folder):
    import glob
    from webster import entries, paragraphs_from_html, paragraphs_from_text
    found = []
    for path in sorted(glob.glob(os.path.join(folder, "pg*"))):
        if not path.endswith((".txt", ".html")):
            continue
        raw = open(path, encoding="utf-8", errors="replace").read()
        found += list(entries(paragraphs_from_html(raw) if path.endswith(".html") else paragraphs_from_text(raw)))
    return found


def quantize(vector):
    """One byte per dimension: round(x * 127) + 128, clamped. The app reads them back the same way."""
    return bytes(max(0, min(255, int(round(x * 127)) + 128)) for x in vector)


class VectorFile:
    """dictionary.vec, next to the database: "IDVEC001", int32 dims, int32 count (little-endian), then per meaning
    an int32 meaning id and `dims` quantized bytes. The phone maps it into memory and scans it for search by meaning."""
    MAGIC = b"IDVEC001"

    def __init__(self, path, dims=DIMENSIONS):
        self.path, self.dims, self.count = path, dims, 0
        self.file = open(path, "wb")
        self.file.write(self.MAGIC + struct.pack("<ii", dims, 0))

    def add(self, meaning_id, quantized):
        assert len(quantized) == self.dims
        self.file.write(struct.pack("<i", meaning_id) + quantized)
        self.count += 1

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        self.file.seek(len(self.MAGIC))
        self.file.write(struct.pack("<ii", self.dims, self.count))
        self.file.close()


def clean_etymology(text, word):
    """Drop Wiktionary's "Etymology tree" block, which ends with a line naming the English word itself."""
    if not text or not text.startswith("Etymology tree"):
        return text
    lines = text.split("\n")
    end = next((i for i, line in enumerate(lines) if line.strip() == f"English {word}"), None)
    if end is None:  # fall back to the first line that reads like prose
        end = next((i - 1 for i, line in enumerate(lines[1:], 1) if len(line.split()) >= 6), len(lines) - 1)
    rest = "\n".join(lines[end + 1:]).strip()
    return rest or None


def stage_assemble(db, args):
    if get_state(db, "merge") != "done":
        sys.exit("assemble needs the merge stage first.")
    target = args.output
    temp = target + ".tmp"
    if os.path.exists(temp):
        os.remove(temp)
    out = sqlite3.connect(temp)
    out.executescript("""
    CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT);
    CREATE TABLE word(id INTEGER PRIMARY KEY, word TEXT NOT NULL UNIQUE, norm TEXT NOT NULL, ipa TEXT, priority INTEGER);
    CREATE INDEX word_norm ON word(norm);
    CREATE TABLE form(norm TEXT NOT NULL, word_id INTEGER NOT NULL, PRIMARY KEY(norm, word_id)) WITHOUT ROWID;
    CREATE TABLE etymology(id INTEGER PRIMARY KEY, word_id INTEGER NOT NULL, text TEXT, steps TEXT,
        source TEXT NOT NULL DEFAULT 'wiktionary');
    CREATE TABLE usage_note(word_id INTEGER NOT NULL, text TEXT NOT NULL, source TEXT NOT NULL);
    CREATE INDEX usage_note_word ON usage_note(word_id);
    CREATE TABLE meaning(id INTEGER PRIMARY KEY, word_id INTEGER NOT NULL, pos TEXT NOT NULL, position INTEGER NOT NULL,
        plain TEXT, definition TEXT NOT NULL, labels TEXT, example TEXT, synonyms TEXT, sources TEXT NOT NULL,
        etymology_id INTEGER);
    CREATE INDEX meaning_word ON meaning(word_id, position);
    CREATE TABLE meaning_source(meaning_id INTEGER NOT NULL, source TEXT NOT NULL, definition TEXT NOT NULL,
        labels TEXT, example TEXT);
    CREATE INDEX meaning_source_meaning ON meaning_source(meaning_id);
    CREATE TABLE phrase(word_id INTEGER NOT NULL, phrase_id INTEGER NOT NULL, PRIMARY KEY(word_id, phrase_id)) WITHOUT ROWID;
    CREATE TABLE phrase_example(word_id INTEGER NOT NULL, sentence TEXT NOT NULL, figurative INTEGER NOT NULL);
    CREATE INDEX phrase_example_word ON phrase_example(word_id);
    CREATE VIRTUAL TABLE meaning_fts USING fts4(content="", text, tokenize=porter);
    """)
    words = {}
    entries = db.execute("SELECT word, max(priority) FROM entry GROUP BY word ORDER BY word").fetchall()
    for word, priority in progress(sorted(entries, key=lambda r: (normalize(r[0]), r[0])), desc="assemble words", unit=" words"):
        ipa = db.execute("SELECT ipa FROM entry WHERE word = ? AND ipa IS NOT NULL LIMIT 1", (word,)).fetchone()
        words[word] = out.execute("INSERT INTO word(word, norm, ipa, priority) VALUES(?,?,?,?)",
                                  (word, normalize(word), ipa[0] if ipa else None, priority)).lastrowid
    out.executemany("INSERT OR IGNORE INTO phrase VALUES(?, ?)", phrase_links(words))
    if os.path.exists(args.magpie):
        with open(args.magpie, encoding="utf-8") as f:
            examples = magpie_examples((json.loads(line) for line in f), words)
        out.executemany("INSERT INTO phrase_example VALUES(?, ?, ?)", examples)
        print(f"MAGPIE: {len(examples)} example sentences for {len({e[0] for e in examples})} idioms")
    for norm, word in db.execute("SELECT norm, word FROM form"):
        if word in words and norm != normalize(word):
            out.execute("INSERT OR IGNORE INTO form VALUES(?, ?)", (norm, words[word]))

    etymologies = {}
    for eid, word, raw_text, steps in db.execute("""SELECT id, word, etymology, steps FROM entry
                                                 WHERE source = 'wiktionary' AND (etymology IS NOT NULL OR steps IS NOT NULL)"""):
        text = clean_etymology(raw_text, word)
        if not text and not steps:
            continue
        key = (word, text, steps)
        if key not in etymologies:
            etymologies[key] = out.execute("INSERT INTO etymology(word_id, text, steps) VALUES(?,?,?)",
                                           (words[word], text, steps)).lastrowid
        etymologies[eid] = etymologies[key]

    meanings = db.execute("""SELECT m.meaning, min(s.id) FROM meaning_of m JOIN sense s ON s.id = m.sense_id
                             GROUP BY m.meaning ORDER BY min(s.id)""").fetchall()
    positions = {}
    with_plain = 0
    vec_target = os.path.splitext(target)[0] + ".vec"
    vectors = VectorFile(vec_target + ".tmp")
    for meaning, _ in progress(meanings, desc="assemble meanings", unit=" meanings"):
        rows = db.execute("""SELECT e.id, e.word, e.pos, e.source, s.definition, s.labels, s.example, s.synonyms, s.id
                             FROM meaning_of m JOIN sense s ON s.id = m.sense_id JOIN entry e ON e.id = s.entry_id
                             WHERE m.meaning = ? ORDER BY e.source = 'wiktionary' DESC, s.id""", (meaning,)).fetchall()
        rows = [r for r in rows if not is_placeholder(r[4])]
        if not rows:
            continue
        first = rows[0]
        word_id = words[first[1]]
        key = (word_id, first[2])
        positions[key] = positions.get(key, -1) + 1
        synonyms = sorted({w for r in rows for w in json.loads(r[7] or "[]")})
        example = next((r[6] for r in rows if r[6]), None)
        plain = db.execute("SELECT text FROM plain WHERE meaning = ? AND accepted = 1", (meaning,)).fetchone()
        with_plain += bool(plain)
        mid = out.execute("""INSERT INTO meaning(word_id, pos, position, plain, definition, labels, example, synonyms, sources,
                             etymology_id) VALUES(?,?,?,?,?,?,?,?,?,?)""",
                          (word_id, first[2], positions[key], plain[0] if plain else None, first[4], first[5], example,
                           json.dumps(synonyms, ensure_ascii=False) if synonyms else None,
                           ",".join(sorted({r[3] for r in rows})),
                           next((etymologies.get(r[0]) for r in rows if etymologies.get(r[0])), None))).lastrowid
        # Every dictionary's own wording stays available behind the plain definition, with its source.
        seen = set()
        for r in rows:
            if (r[3], r[4]) not in seen:
                seen.add((r[3], r[4]))
                out.execute("INSERT INTO meaning_source VALUES(?,?,?,?,?)", (mid, r[3], r[4], r[5], r[6]))
        vec = db.execute("SELECT v FROM vec WHERE sense_id = ?", (first[8],)).fetchone()
        if vec:
            vectors.add(mid, quantize(unpack(vec[0])))
        out.execute("INSERT INTO meaning_fts(docid, text) VALUES(?, ?)",
                    (mid, searchable(" ".join(filter(None, [plain[0] if plain else None, first[4]])))))
    if os.path.isdir(args.webster):
        has_etymology = {wid for (wid,) in out.execute("SELECT DISTINCT word_id FROM meaning WHERE etymology_id IS NOT NULL")}
        webster_etymologies, notes = webster_additions(read_webster(args.webster), words, has_etymology)
        for wid, text in webster_etymologies:
            eid = out.execute("INSERT INTO etymology(word_id, text, steps, source) VALUES(?, ?, NULL, 'webster1913')",
                              (wid, text)).lastrowid
            out.execute("UPDATE meaning SET etymology_id = ? WHERE word_id = ? AND etymology_id IS NULL", (eid, wid))
        out.executemany("INSERT INTO usage_note VALUES(?, ?, 'webster1913')", notes)
        print(f"Webster's 1913: {len(webster_etymologies)} etymologies filled, {len(notes)} usage notes")
    vectors.__exit__(None, None, None)
    stamp = time.strftime("%Y-%m-%d")
    out.executemany("INSERT INTO meta VALUES(?, ?)", [
        ("schema_version", str(SCHEMA_VERSION)), ("built", stamp), ("vectors", f"dictionary.vec: {DIMENSIONS} dims per meaning, uint8 = round(x*127)+128"),
        ("sources", "Wiktionary English extract via kaikki.org (CC BY-SA 4.0); Open English WordNet 2025 (CC BY 4.0) "
                    "and Princeton WordNet 3.1 (WordNet License); MAGPIE corpus example sentences (CC BY 4.0), "
                    "drawn from the British National Corpus; Webster's Revised Unabridged Dictionary (1913, public domain) "
                    "for some etymologies and usage notes"),
        ("plain_definitions", "written by Gemma 4 E2B and checked automatically; may be wrong")])
    out.commit()
    out.execute("INSERT INTO meaning_fts(meaning_fts) VALUES('optimize')")
    out.commit()
    out.execute("VACUUM")
    verify(out)
    out.close()
    os.replace(temp, target)
    os.replace(vec_target + ".tmp", vec_target)
    print(f"assemble done: {target} and {os.path.basename(vec_target)} ({vectors.count} meaning vectors)")
    print(f"  {len(words)} words, {len(meanings)} meanings, {with_plain} with an accepted plain definition, "
          f"{len(set(v for k, v in etymologies.items() if isinstance(k, int)))} etymologies")


# SQLite 3.44+ cannot validate a contentless FTS4 index and always reports this for it; it is not damage.
CONTENTLESS_FTS_NOTICE = re.compile(r"^unable to validate the inverted index for FTS4 table main\.meaning_fts: SQL logic error$")


def verify(out):
    problems = [r[0] for r in out.execute("PRAGMA integrity_check") if r[0] != "ok" and not CONTENTLESS_FTS_NOTICE.match(r[0])]
    if problems:
        sys.exit("integrity check failed:\n  " + "\n  ".join(problems[:20]))
    # Since SQLite cannot check the search index itself, check that it answers a search.
    probe = out.execute("SELECT id, word FROM word ORDER BY id LIMIT 1").fetchone()
    if probe and not out.execute("SELECT count(*) FROM meaning_fts WHERE meaning_fts MATCH ?",
                                 (searchable(out.execute("SELECT definition FROM meaning LIMIT 1").fetchone()[0]).split()[0],)
                                 ).fetchone()[0]:
        sys.exit("integrity check failed: the search index returns nothing")
    text_columns = [("word", "word"), ("form", "norm"), ("etymology", "text"), ("etymology", "steps"), ("meaning", "plain"),
                    ("meaning", "definition"), ("meaning_source", "definition"), ("phrase_example", "sentence"), ("usage_note", "text"), ("meaning_source", "example"), ("meaning", "labels"), ("meaning", "example"), ("meaning", "synonyms")]
    for table, column in text_columns:
        for (value,) in out.execute(f"SELECT {column} FROM {table} WHERE {column} IS NOT NULL"):
            if mentions(value):
                sys.exit(f"excluded subject found in {table}.{column}: refusing to finish. Value starts: {value[:60]!r}")
    print("checked: no excluded subject in any text field; database integrity ok")


# ---------------------------------------------------------------- main

STAGES = ["import", "embed", "merge", "plain", "assemble"]


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--stage", choices=STAGES + ["all"], default="all")
    p.add_argument("--redo", choices=STAGES, help="clear this stage and everything after it, then run")
    p.add_argument("--recheck", action="store_true", help="apply the current checks to existing plain rewrites, then stop")
    p.add_argument("--retry-rejected", choices=["multiword", "all"],
                   help="before running, clear rejected rewrites so the plain stage writes them again")
    p.add_argument("--hours", type=float, help="stop the long stages (embed, plain) after this many hours")
    p.add_argument("--backend", choices=["gpu", "cpu"], default="gpu")
    p.add_argument("--test", action="store_true", help="small run (first 3000 Wiktionary lines) in work/test")
    p.add_argument("--limit", type=int, default=0, help=argparse.SUPPRESS)
    p.add_argument("--keep-sensitive", action="store_true", help="keep vulgar, offensive and derogatory senses")
    p.add_argument("--merge-above", type=float, default=0.92, help="similarity at which definitions merge automatically")
    p.add_argument("--judge-above", type=float, default=0.85, help="similarity from which Gemma judges close calls")
    p.add_argument("--same-source-above", type=float, default=0.97,
                   help="within one dictionary, merge only definitions at least this similar")
    p.add_argument("--min-similarity", type=float, default=0.80, help="a plain definition must stay this close in meaning")
    for name, value in DEFAULTS.items():
        p.add_argument(f"--{name}", default=value)
    p.add_argument("--output", help="final database (default: <work>/dictionary.db)")
    args = p.parse_args()
    if args.test:
        args.work = os.path.join(args.work, "test")
        args.limit = args.limit or 3000
    os.makedirs(args.work, exist_ok=True)
    args.output = args.output or os.path.join(args.work, "dictionary.db")
    for need in ("wiktionary", "wordnet", "gemma", "embedder"):  # MAGPIE is optional
        if not os.path.exists(getattr(args, need)):
            sys.exit(f"missing {need}: {getattr(args, need)}")
    os.environ.setdefault("GLOG_minloglevel", "2")  # quiet the runtime's harmless warnings
    try:
        import litert_lm as lm
        lm.set_min_log_severity(lm.LogSeverity.ERROR)
    except Exception:
        pass
    signal.signal(signal.SIGINT, request_stop)
    signal.signal(signal.SIGTERM, request_stop)
    import fcntl
    lock = open(os.path.join(args.work, ".build.lock"), "w")
    try:  # two builds at once would corrupt the shared files
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except BlockingIOError:
        sys.exit("Another build is already running in this folder. Wait for it to finish, or stop it first.")
    db = open_work(os.path.join(args.work, "work.db"))
    if args.redo:
        # Later stages depend on earlier ones, so redoing a stage clears what came after it.
        # Gemma's merge judgements survive a redo of merge (they don't depend on the thresholds),
        # but not a redo of import, which renumbers every definition.
        later = STAGES[STAGES.index(args.redo):]
        if "import" in later:
            db.execute("DELETE FROM judged")
            db.execute("DELETE FROM judged2")
        if "embed" in later:
            db.execute("DELETE FROM vec")
        if "merge" in later:
            db.execute("DELETE FROM meaning_of")
        if "plain" in later:
            db.execute("DELETE FROM plain")
        for stage in later:
            db.execute("DELETE FROM state WHERE key = ?", (stage,))
        db.commit()
        print(f"redoing from {args.redo}: cleared {', '.join(later)}")
    if args.recheck:
        recheck_plain(db, args)
        return
    if args.retry_rejected:
        forget_rejected(db, args.retry_rejected)
    for stage in STAGES if args.stage == "all" else [args.stage]:
        if stop_requested:
            break
        print(f"\n== {stage} ==", flush=True)
        globals()[f"stage_{stage}"](db, args)
        if stage in ("embed", "plain") and args.stage == "all" and remaining(db, stage):
            print(f"{stage} is not finished yet; run the script again to continue.")
            break
    print("\nStopped. Run again to continue." if stop_requested else "\nFinished the requested stages.")


def remaining(db, stage):
    if stage == "embed":
        return db.execute("SELECT count(*) FROM sense WHERE id NOT IN (SELECT sense_id FROM vec)").fetchone()[0]
    return db.execute(f"""SELECT count(DISTINCT meaning) FROM meaning_of WHERE meaning NOT IN
                          (SELECT meaning FROM plain WHERE prompt_version = {plain_lib.PROMPT_VERSION})""").fetchone()[0]


if __name__ == "__main__":
    main()
