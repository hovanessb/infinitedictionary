"""Parse the text of Brewer's Dictionary of Phrase and Fable (1895 revised edition, public domain).

The text was read from a two-column scan, so it has broken lines, hyphenated words, page headers, and garbled
quotations. Each entry starts with its headword and a full stop. Sentences are kept only if nearly every word is a
known English word, which drops the garbled parts instead of guessing at them.
"""
import re

HEADWORD = re.compile(r"^(?P<head>[A-Z][A-Za-z'’ ,&-]{0,60}?)\s*(?P<note>\((?:To|The|A|An|\d+\s*syl\.?)\))?\.\s+(?P<rest>.*)$", re.S)
PAGE_HEADER = re.compile(r"^[A-Z][A-Z'’ ,.-]{2,40}\s+\d{1,4}\s+[A-Z][A-Z'’ ,.-]{2,40}$|^\d{1,4}\s+[A-Z][A-Z'’ ,.-]{2,40}$|^[A-Z][A-Z'’ ,.-]{2,40}\s+\d{1,4}$")
SENTENCE = re.compile(r"(?<=[.!?;:])\s+(?=[A-Z(\"'])")
WORD = re.compile(r"[A-Za-z]+")
MIN_KNOWN = 0.85


def clean_lines(raw):
    text = raw.replace("{", "(").replace("\r", "")
    lines = []
    for line in text.split("\n"):
        line = re.sub(r"[ \t]+", " ", line).strip()
        line = re.sub(r"^[I|l] (?=[A-Z])", "", line)  # a column rule read as a letter
        if PAGE_HEADER.match(line):
            continue
        lines.append(line)
    return "\n".join(lines)


def paragraphs(text):
    for block in re.split(r"\n\s*\n", text):
        block = re.sub(r"-\n(?=[a-z])", "", block)      # mend words hyphenated across lines
        block = re.sub(r"\s*\n\s*", " ", block).strip()
        block = re.sub(r"(?<=[a-z])- (?=[a-z])", "", block)  # and across column breaks
        block = re.sub(r"\s+([;:,.])", r"\1", block)
        block = re.sub(r"(?<=[a-z])['’](?=[a-z]{2})", "", block)  # stress marks inside words: Democ'ritos
        if block:
            yield block


def readable(sentence, known):
    words = [w.lower() for w in WORD.findall(sentence)]
    if not words:
        return False
    return sum(w in known for w in words) / len(words) >= MIN_KNOWN


def clean_headword(head):
    head = re.sub(r"(?<=[A-Za-z])['’](?=[a-z])", "", head)  # stress marks: Abde'ra -> Abdera
    return re.sub(r"\s+", " ", head).strip(" ,")


def parse(raw, known):
    """Yield (headword, explanation) pairs. `known` is a set of lowercase English words."""
    current, parts = None, []
    for para in paragraphs(clean_lines(raw)):
        match = HEADWORD.match(para)
        if match and len(match.group("head").split()) <= 8:
            if current and parts:
                yield current, " ".join(parts)
            current, parts = clean_headword(match.group("head")), []
            para = match.group("rest")
        if current is None or para[:1] in "\"'“‘":
            continue  # before the first entry, or a quotation
        parts += [s for s in SENTENCE.split(para) if readable(s, known)]
    if current and parts:
        yield current, " ".join(parts)
