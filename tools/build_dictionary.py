#!/usr/bin/env python3
"""Build the bundled dictionary from Open English WordNet 2025.

usage: python3 -I tools/build_dictionary.py english-wordnet-2025.xml.gz ~/android-dev/downloads/oewn-2025/wordnet.db

Source: https://github.com/globalwordnet/english-wordnet/releases/tag/2025-edition
Its output is an input to build_full_dictionary.py, which makes the app database.
"""
import gzip
import hashlib
import os
import sqlite3
import sys
import unicodedata
import xml.etree.ElementTree as ET

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))  # needed under python3 -I
from exclusions import is_excluded, keep_examples

SHA256 = "9ca6d1dcb75f822fdd66617f7d9da48142ace38dd544d6ad5e2feca1674ad3fe"
POS = {"n": (0, "noun"), "v": (1, "verb"), "a": (2, "adjective"), "s": (2, "adjective"), "r": (3, "adverb")}

SCHEMA = """
CREATE TABLE word(id INTEGER PRIMARY KEY, word TEXT NOT NULL UNIQUE, norm TEXT NOT NULL);
CREATE INDEX word_norm ON word(norm);
CREATE TABLE form(norm TEXT NOT NULL, word_id INTEGER NOT NULL, PRIMARY KEY(norm, word_id)) WITHOUT ROWID;
CREATE TABLE synset(id INTEGER PRIMARY KEY, pos TEXT NOT NULL, definition TEXT NOT NULL, examples TEXT NOT NULL);
CREATE TABLE sense(word_id INTEGER NOT NULL, position INTEGER NOT NULL, synset_id INTEGER NOT NULL,
                   PRIMARY KEY(word_id, position)) WITHOUT ROWID;
CREATE INDEX sense_synset ON sense(synset_id);
CREATE VIRTUAL TABLE meaning USING fts4(content="", text, tokenize=porter);
"""


def normalize(text):
    """Must match normalize() in SearchText.kt."""
    decomposed = unicodedata.normalize("NFD", text)
    plain = "".join(c for c in decomposed if unicodedata.category(c) != "Mn")
    return " ".join(plain.lower().split())


def searchable(text):
    return " ".join("".join(c if c.isalnum() else " " for c in normalize(text)).split())


def main(source, target):
    with open(source, "rb") as f:
        raw = f.read()
    if hashlib.sha256(raw).hexdigest() != SHA256:
        sys.exit("source hash does not match the 2025 edition")
    lexicon = ET.fromstring(gzip.decompress(raw)).find("Lexicon")

    temp = target + ".tmp"
    if os.path.exists(temp):
        os.remove(temp)
    db = sqlite3.connect(temp)
    db.executescript(SCHEMA)

    members = {}
    for entry in lexicon.iter("LexicalEntry"):
        for sense in entry.findall("Sense"):
            members.setdefault(sense.get("synset"), []).append(entry.find("Lemma").get("writtenForm"))

    synsets = {}
    for number, node in enumerate(lexicon.iter("Synset"), 1):
        definition = "; ".join((d.text or "").strip() for d in node.findall("Definition"))
        if any(is_excluded(word, definition) for word in members.get(node.get("id"), [""])):
            continue
        synsets[node.get("id")] = number
        examples = "\n".join(keep_examples([(e.text or "").strip() for e in node.findall("Example")]))
        db.execute("INSERT INTO synset VALUES(?,?,?,?)",
                   (number, POS[node.get("partOfSpeech")][1], definition, examples))
        db.execute("INSERT INTO meaning(docid, text) VALUES(?,?)", (number, searchable(definition)))

    words = {}
    for node in lexicon.iter("LexicalEntry"):
        senses = [s for s in node.findall("Sense") if s.get("synset") in synsets]
        if not senses:
            continue
        lemma = node.find("Lemma")
        word = words.setdefault(lemma.get("writtenForm"), {"forms": set(), "senses": []})
        word["forms"].update(normalize(f.get("writtenForm")) for f in node.findall("Form"))
        order = POS[lemma.get("partOfSpeech")][0]
        word["senses"].extend((order, synsets[s.get("synset")]) for s in senses)

    for word_id, text in enumerate(sorted(words, key=lambda w: (normalize(w), w)), 1):
        word = words[text]
        db.execute("INSERT INTO word VALUES(?,?,?)", (word_id, text, normalize(text)))
        db.executemany("INSERT INTO form VALUES(?,?)", [(f, word_id) for f in sorted(word["forms"])])
        # sorted() is stable, so WordNet's own sense order is kept within each part of speech.
        senses = dict.fromkeys(s for _, s in sorted(word["senses"], key=lambda pair: pair[0]))
        db.executemany("INSERT INTO sense VALUES(?,?,?)", [(word_id, i, s) for i, s in enumerate(senses)])

    db.commit()
    db.execute("INSERT INTO meaning(meaning) VALUES('optimize')")
    db.commit()
    db.execute("VACUUM")
    if db.execute("PRAGMA integrity_check").fetchone()[0] != "ok":
        sys.exit("integrity check failed")
    print(f"{len(words)} words, {len(synsets)} meanings")
    db.close()
    os.replace(temp, target)


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2])
