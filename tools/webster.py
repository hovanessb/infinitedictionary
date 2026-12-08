"""Parse Webster's Revised Unabridged Dictionary (1913, public domain) from Project Gutenberg books #660-#670.

The sections come as plain text or HTML; both use Gutenberg's conventions: syllable marks in headwords
(Sab"bath, Gab`ar*dine"), "(?)" where the pronunciation could not be typed, the part of speech as an
abbreviation, the etymology in square brackets, then numbered senses, sometimes across several paragraphs.
"Syn." paragraphs end with a discussion of near-synonyms, which this app shows as a usage note.
"""
from __future__ import annotations

import html
import re
from dataclasses import dataclass, field

POS = {
    "n.": "noun", "a.": "adjective", "adv.": "adverb", "v. t.": "verb", "v. i.": "verb", "v.": "verb",
    "prep.": "preposition", "conj.": "conjunction", "interj.": "interjection", "pron.": "pronoun",
    "p. p.": "verb", "p. a.": "adjective", "imp.": "verb",
}
# Order matters: longer abbreviations first, so "v. t." is not read as "v.".
POS_PATTERN = "|".join(re.escape(p) for p in sorted(POS, key=len, reverse=True))
HEAD = r"[A-Z][A-Za-z`\"*'’\- ]*"
ENTRY = re.compile(rf"^(?P<heads>{HEAD}(?:, {HEAD})*?)\s*(?:\([^)]*\))?,\s*(?P<pos>{POS_PATTERN})(?:;|,|\s|$|(?=\[))(?P<rest>.*)$", re.S)
NUMBER = re.compile(r"(?:^|\s)(\d{1,2})\.\s")
COMPARISON = re.compile(r"^(?:[A-Z][a-z]+, )+[A-Z][a-z]+\.\s+")
INFLECTION = re.compile(r"^(imp\.|p\. p\.|p\. pr\.|pl\.|compar\.|superl\.|pres\.)")

ABBREVIATIONS = [
    ("OE.", "Old English"), ("AS.", "Anglo-Saxon"), ("OF.", "Old French"), ("F.", "French"), ("L.", "Latin"),
    ("LL.", "Late Latin"), ("Gr.", "Greek"), ("Heb.", "Hebrew"), ("Icel.", "Icelandic"), ("G.", "German"),
    ("OHG.", "Old High German"), ("D.", "Dutch"), ("It.", "Italian"), ("Sp.", "Spanish"), ("Pg.", "Portuguese"),
    ("Skr.", "Sanskrit"), ("Ar.", "Arabic"), ("Goth.", "Gothic"), ("Sw.", "Swedish"), ("Dan.", "Danish"),
    ("Ir.", "Irish"), ("W.", "Welsh"), ("Pers.", "Persian"), ("fr.", "from"), ("cf.", "compare"), ("Cf.", "Compare"),
    ("perh.", "perhaps"), ("prob.", "probably"),
]
_ABBREV = re.compile(r"(?<![A-Za-z])(" + "|".join(re.escape(a) for a, _ in sorted(ABBREVIATIONS, key=lambda x: -len(x[0]))) + r")(?=\s)")
_ABBREV_MAP = dict(ABBREVIATIONS)


@dataclass
class Entry:
    headwords: list
    pos: str
    etymology: str | None = None
    senses: list = field(default_factory=list)
    usage: str | None = None


def clean_word(word):
    return re.sub(r"[`\"*]", "", word).strip()


def paragraphs_from_text(text):
    for block in re.split(r"\n\s*\n", text.replace("\r", "")):
        block = " ".join(line.strip() for line in block.split("\n")).strip()
        if block:
            yield block


def paragraphs_from_html(text):
    for block in re.split(r"</p>", text, flags=re.I):
        block = re.sub(r"<[^>]+>", " ", block)
        block = " ".join(html.unescape(block).split())
        block = re.sub(r"\s+([;:,.\]])", r"\1", block)  # removing tags left a space before punctuation
        if block:
            yield block


def readable_etymology(text):
    text = re.sub(r"[`\"*]", "", text)
    text = _ABBREV.sub(lambda m: _ABBREV_MAP[m.group(1)], text)
    return " ".join(text.split())


def _split_brackets(rest):
    """Leading [...] groups after the part of speech: inflections and the etymology."""
    groups = []
    rest = rest.strip()
    while rest.startswith("["):
        depth, end = 0, None
        for i, ch in enumerate(rest):
            depth += ch == "["
            depth -= ch == "]"
            if depth == 0:
                end = i
                break
        if end is None:
            break
        groups.append(rest[1:end].strip())
        rest = rest[end + 1:].strip()
    return groups, rest


def _senses(text):
    """Split "1. ... 2. ..." into senses; text without numbers is one sense."""
    text = text.strip()
    parts = NUMBER.split(" " + text)
    if len(parts) < 3:
        return [text] if text else []
    return [p.strip() for p in parts[2::2] if p.strip()]


def entries(paragraphs):
    """Yield Entry objects from a stream of paragraphs."""
    current, in_synonyms = None, False
    for para in paragraphs:
        match = ENTRY.match(para)
        if match:
            if current:
                yield current
            heads = [clean_word(h) for h in match.group("heads").split(",") if clean_word(h)]
            groups, rest = _split_brackets(match.group("rest"))
            etymology = next((g for g in groups if not INFLECTION.match(g)), None)
            current = Entry(heads, POS[match.group("pos")], etymology, _senses(rest))
            in_synonyms = False
            continue
        if current is None:
            continue
        if para.startswith("Syn."):
            # In the text the synonym list and the discussion share a paragraph, split by "--":
            # "Syn. -- Obstinate; inflexible. -- Stubborn, Obstinate. Obstinate is used of ... -- Stub"born*ly, adv."
            for segment in para.split(" -- ")[1:]:
                compared = COMPARISON.match(segment.strip())
                if compared:
                    note = segment.strip()[compared.end():].strip()
                    current.usage = f"{current.usage} {note}" if current.usage else note
            in_synonyms = True
            continue
        if in_synonyms:
            # Only a discussion that names the words it compares counts: "Stubborn, Obstinate. Obstinate is used
            # of ...". Quotations, phrase entries and derived forms end the synonym section.
            compared = COMPARISON.match(para)
            if not compared:
                in_synonyms = False
                continue
            note = para[compared.end():].split(" -- ")[0].strip()
            if note:
                current.usage = f"{current.usage} {note}" if current.usage else note
            continue
        if re.match(r"^\d{1,2}\.\s", para):
            current.senses += _senses(para)
    if current:
        yield current


LANGUAGES = {name for _, name in ABBREVIATIONS} - {"from", "compare", "Compare", "perhaps", "probably"}


def useful_etymology(raw):
    """A readable etymology, or None for cross-references ("See Interest"), word-building notes ("Pref. para- +"),
    and text with characters the typists could not enter ("&?;")."""
    if not raw or "&?;" in raw or "?" in raw or re.match(r"^(See|Pref\.|Cf\.|Compare)\b", raw.strip()):
        return None
    text = readable_etymology(raw)
    if len(text) < 15 or not any(language in text for language in LANGUAGES):
        return None
    return text
