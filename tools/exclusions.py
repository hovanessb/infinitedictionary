"""Subject matter left out of every bundled source.

The owner keeps a separate dictionary for this subject, so nothing about it is bundled here:
not the vocabulary, not material for or against it, not anything presented as its confidential texts.
Ordinary words keep their ordinary senses; only the matching sense, example or field is dropped.
The terms live in excluded_terms.txt, which the app's asset test also reads.
"""
import os
import re

_TERMS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "excluded_terms.txt")
with open(_TERMS, encoding="utf-8") as _f:
    SUBJECT = re.compile(
        "|".join(f"(?:{line.strip()})" for line in _f if line.strip() and not line.startswith("#")),
        re.IGNORECASE,
    )


def mentions(text):
    return bool(text) and bool(SUBJECT.search(text))


def is_excluded(word, definition, labels=()):
    return any(mentions(text) for text in (word, definition, *labels))


def keep_examples(examples):
    return [text for text in examples if not mentions(text)]


def all_strings(value):
    """Every string inside a JSON-like value, for checking a whole record."""
    if isinstance(value, str):
        yield value
    elif isinstance(value, dict):
        for item in value.values():
            yield from all_strings(item)
    elif isinstance(value, (list, tuple)):
        for item in value:
            yield from all_strings(item)


def record_mentions(value):
    return any(mentions(text) for text in all_strings(value))
