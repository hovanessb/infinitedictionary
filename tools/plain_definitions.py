#!/usr/bin/env python3
"""Write plain-English versions of dictionary definitions with Gemma, on this computer, and check each one.

usage: plain_definitions.py DICTIONARY_DB OUTPUT_DB --model GEMMA.litertlm --embedder EMBED.litertlm
                            [--sample N | --all] [--backend gpu|cpu] [--report review.html]

Resumable: results are saved one by one in OUTPUT_DB, and a rerun skips what is already done.
A rewrite ships only if it passes every check; otherwise the original definition is shown instead.
Run with the venv in ~/android-dev/venv (Python 3.11 + litert-lm-api).
"""
import argparse
import collections
import html
import math
import os
import random
import re
import sqlite3
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from exclusions import mentions  # noqa: E402

PROMPT_VERSION = 2
SYSTEM = """You write the plain-English line of a learner's dictionary.
Rules:
- Explain the idea in simple, everyday words a 12-year-old knows.
- Never use the headword, any word from its family, or any listed synonym.
- Do not swap in another hard synonym. Explain what it is or does.
- Keep every part of the meaning, including limits such as "of language" or "in law". Add nothing.
- Write it the way a dictionary does, matching the part of speech:
  noun: "a ...", "the ...", "something that ..."
  verb: "to ..."
  adjective: "not willing to ...", "easy to ...", or "used about ... that ..."
  adverb: "in a way that ..."
- Never begin with "It means", "This means", "This describes" or "It is".
- One line, at most 20 words. Reply with the line only."""

EXAMPLES = [
    ("lucid", "adjective", "", "(of language) transparently clear; easily understandable",
     "used about words or writing that are clear and easy to understand"),
    ("mitigate", "verb", "extenuate, palliate", "lessen or to try to lessen the seriousness or extent of",
     "to make something bad less harmful or serious"),
    ("obstinate", "adjective", "stubborn, unregenerate", "tenaciously unwilling or marked by tenacious unwillingness to yield",
     "refusing to change your mind or give way, even when you should"),
]

BAD_START = re.compile(r"^(it|this|that)\s+(means|is|describes|refers)\b", re.I)
WORD = re.compile(r"[a-z]+(?:'[a-z]+)?")
MAX_WORDS = 22
MIN_SIMILARITY = 0.80  # calibrated on the sample; see report


def family_stem(word):
    w = word.lower()
    return w[: max(4, len(w) - 3)] if len(w) > 5 else w


# Words too common to make a definition circular when a multi-word headword contains them.
FUNCTION_WORDS = set("""a an the of in on at to for from by with as and or nor but not no is are was were be been am
it its it's they them their there this that these those you your yours he she his her him we our us i me my
can can't cannot will won't would should could may might must shall do does did has have had one ones some any
all every each more most less than then when what who whom whose which where why how up down out off over own
way so too very just only also""".split())


def circular(headword, words):
    """A single word: its family may not appear. A multi-word headword: reusing most of its meaningful words is
    circular, but sharing one ("a person who pretends to be a friend" for "false friend") is not."""
    parts = [p for p in WORD.findall(headword.lower())]
    if len(parts) == 1:
        stem = family_stem(parts[0])
        return len(stem) >= 3 and any(w.startswith(stem) for w in words)
    content = [p for p in parts if p not in FUNCTION_WORDS and len(p) >= 3]
    if not content:
        return False
    reused = [p for p in content if any(w.startswith(family_stem(p)) for w in words if w not in FUNCTION_WORDS)]
    return len(reused) * 2 > len(content) or (len(content) == 1 and reused)


def problems(word, synonyms, plain, vocabulary):
    found = []
    text = plain.lower()
    words = WORD.findall(text)
    if not words:
        return ["empty"]
    if circular(word, words):
        found.append("uses the headword or its family")
    for s in synonyms:
        if re.search(rf"(?<![a-z]){re.escape(s.lower())}(?![a-z])", text):
            found.append(f"uses synonym '{s}'")
    if BAD_START.search(plain):
        found.append("filler opening")
    if len(words) > MAX_WORDS:
        found.append("too long")
    hard = [w for w in words if w not in vocabulary]
    if len(hard) > 1:
        found.append("hard words: " + ", ".join(sorted(set(hard))))
    if mentions(plain):
        found.append("excluded subject")
    return found


def common_vocabulary(db, size=3000):
    """The most frequent words across all definitions: a defining vocabulary built from our own data."""
    counts = collections.Counter()
    for (text,) in db.execute("SELECT definition FROM synset"):
        counts.update(WORD.findall(text.lower()))
    return {w for w, _ in counts.most_common(size)}


def cosine(a, b):
    return sum(x * y for x, y in zip(a, b)) / (math.sqrt(sum(x * x for x in a)) * math.sqrt(sum(y * y for y in b)))


def main():
    p = argparse.ArgumentParser()
    p.add_argument("dictionary"); p.add_argument("output")
    p.add_argument("--model", required=True); p.add_argument("--embedder", required=True)
    group = p.add_mutually_exclusive_group(required=True)
    group.add_argument("--sample", type=int); group.add_argument("--all", action="store_true")
    p.add_argument("--backend", default="gpu", choices=["gpu", "cpu"])
    p.add_argument("--report")
    args = p.parse_args()

    import litert_lm as lm
    src = sqlite3.connect(f"file:{args.dictionary}?mode=ro", uri=True)
    out = sqlite3.connect(args.output)
    out.execute("""CREATE TABLE IF NOT EXISTS plain(synset_id INTEGER PRIMARY KEY, word TEXT, pos TEXT, original TEXT,
                   plain TEXT, attempts INTEGER, similarity REAL, problems TEXT, accepted INTEGER, prompt_version INTEGER)""")
    done = {r[0] for r in out.execute("SELECT synset_id FROM plain WHERE prompt_version = ?", (PROMPT_VERSION,))}

    rows = src.execute("""SELECT s.id, s.pos, s.definition,
                                 (SELECT w.word FROM sense x JOIN word w ON w.id = x.word_id
                                  WHERE x.synset_id = s.id ORDER BY x.position, w.id LIMIT 1)
                          FROM synset s ORDER BY s.id""").fetchall()
    if args.sample:
        rows = random.Random(7).sample(rows, args.sample)
    todo = [r for r in rows if r[0] not in done]
    print(f"{len(rows)} selected, {len(todo)} to do", flush=True)
    vocabulary = common_vocabulary(src)

    backend = lm.Backend.GPU() if args.backend == "gpu" else lm.Backend.CPU()
    engine = lm.Engine(model_path=args.model, backend=backend, max_num_tokens=1024)
    embedder = lm.EmbeddingEngine(model_path=args.embedder, backend=lm.Backend.CPU())
    embed_opts = lm.EmbeddingOptions(normalize=True, output_size=256)
    sampler = lm.SamplerConfig(temperature=0.3, top_k=40, seed=11)
    shots = []
    for w, pos, syn, d, ans in EXAMPLES:
        shots += [{"role": "user", "content": f"Headword: {w} ({pos})\nSynonyms to avoid: {syn or 'none'}\nDefinition: {d}"},
                  {"role": "assistant", "content": ans}]

    start = time.time()
    for n, (sid, pos, definition, word) in enumerate(todo, 1):
        synonyms = [r[0] for r in src.execute(
            "SELECT w.word FROM sense x JOIN word w ON w.id = x.word_id WHERE x.synset_id = ? AND w.word <> ?", (sid, word))]
        ask = f"Headword: {word} ({pos})\nSynonyms to avoid: {', '.join(synonyms) or 'none'}\nDefinition: {definition}"
        original_vec = embedder.compute_embedding(definition, embed_opts).embedding
        best = None
        for attempt in range(1, 4):
            conv = engine.create_conversation(system_message=SYSTEM, messages=shots, sampler_config=sampler, max_output_tokens=60)
            reply = conv.send_message(ask if attempt == 1 else ask + f"\nYour last answer failed: {'; '.join(best[2])}. Try again.")
            conv.close()
            content = reply["content"] if isinstance(reply, dict) else getattr(reply, "content", reply)
            if isinstance(content, list):
                content = " ".join(c.get("text", "") for c in content if isinstance(c, dict))
            plain = str(content).strip().strip('"').splitlines()[0].strip() if str(content).strip() else ""
            plain = re.sub(r"\s+", " ", plain)
            sim = cosine(original_vec, embedder.compute_embedding(plain or ".", embed_opts).embedding)
            issues = problems(word, synonyms, plain, vocabulary)
            if sim < MIN_SIMILARITY:
                issues.append(f"meaning drifted ({sim:.2f})")
            if best is None or len(issues) < len(best[2]):
                best = (plain, sim, issues, attempt)
            if not issues:
                break
        plain, sim, issues, attempts = best
        out.execute("INSERT OR REPLACE INTO plain VALUES(?,?,?,?,?,?,?,?,?,?)",
                    (sid, word, pos, definition, plain, attempts, sim, "; ".join(issues), int(not issues), PROMPT_VERSION))
        out.commit()
        if n % 25 == 0 or n == len(todo):
            rate = n / (time.time() - start)
            print(f"{n}/{len(todo)} done, {rate:.2f}/s, about {(len(todo) - n) / rate / 3600:.1f} h left", flush=True)

    if args.report:
        write_report(out, [r[0] for r in rows], args.report)


def write_report(out, ids, path):
    marks = ",".join("?" * len(ids))
    rows = out.execute(f"SELECT word, pos, original, plain, similarity, problems, accepted, attempts FROM plain "
                       f"WHERE synset_id IN ({marks}) ORDER BY accepted, word", ids).fetchall()
    ok = sum(r[6] for r in rows)
    sims = sorted(r[4] for r in rows)
    reasons = collections.Counter(p.split(":")[0].split(" (")[0] for r in rows for p in r[5].split("; ") if p)
    body = "".join(
        f"<tr class={'ok' if r[6] else 'no'}><td><b>{html.escape(r[0])}</b><br><i>{r[1]}</i></td><td>{html.escape(r[2])}</td>"
        f"<td>{html.escape(r[3])}</td><td>{r[4]:.2f}</td><td>{html.escape(r[5]) or 'passed'}</td><td>{r[7]}</td></tr>" for r in rows)
    with open(path, "w", encoding="utf-8") as f:
        f.write(f"""<!doctype html><meta charset=utf-8><title>Plain definitions sample</title>
<style>body{{font:15px/1.4 sans-serif;margin:24px;max-width:1200px}}td,th{{border-bottom:1px solid #ccc;padding:6px;vertical-align:top;text-align:left}}
tr.no td{{background:#fbecec}}table{{border-collapse:collapse}}</style>
<h1>Plain definitions: {len(rows)} random WordNet senses</h1>
<p>Accepted {ok} of {len(rows)} ({ok * 100 // max(1, len(rows))}%). Rejected rewrites would fall back to the original definition.
Meaning similarity: lowest {sims[0]:.2f}, median {sims[len(sims) // 2]:.2f}. Rejection reasons: {dict(reasons)}.</p>
<p>Please mark any accepted line (white) that is wrong or misleading: those are the ones the checks missed.</p>
<table><tr><th>Word</th><th>Original</th><th>Plain</th><th>Similarity</th><th>Checks</th><th>Tries</th></tr>{body}</table>""")
    print(f"report: {path}  accepted {ok}/{len(rows)}  reasons {dict(reasons)}")


if __name__ == "__main__":
    main()
