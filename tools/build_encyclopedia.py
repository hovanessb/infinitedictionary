#!/usr/bin/env python3
"""Turn a Wikipedia ZIM file (from Kiwix) into encyclopedia.db for the app, without the excluded subject.

    ~/android-dev/venv/bin/python -B tools/build_encyclopedia.py ~/android-dev/work/bigdata.zim

Runs offline. It takes hours on a large file, and can be stopped (Ctrl-C) and run again: it picks up where it
stopped. --hours N stops by itself after N hours. --sample N builds a quick trial from about N articles (plus
every article touching the subject) to check the result first.

What is removed (terms in excluded_terms.txt):
  * every article that mentions the subject anywhere on the page, even once (title, text, captions, image
    names, link targets, category links, navigation boxes): the whole article goes, never just a passage;
  * links to removed articles (their text stays), redirects to them or naming the subject, and images used
    only by removed articles;
  * everything else the app does not show: page headers, scripts, styles, navigation boxes, category links,
    links to the web, and the ZIM's own search index.
The script prints only counts, never what it removed. A final pass reads back every article, title, redirect
and image name and fails if any match remains.
Nothing removed is kept anywhere: the working tables are deleted and the file compacted at the end.

encyclopedia.db:
  meta(key, value)                  source ZIM name, date, counts
  article(id, path, title, lead, html)   html: zlib-compressed article body; images as _assets_/... paths
  lookup(key, article_id)           lower-case title and redirect titles, for finding a word's article
  article_fts(title, lead)          FTS4 index for search by subject (docid = article id)
  media(path, mime, data)           images, by the paths used in the html
"""
import argparse
import hashlib
import multiprocessing as mp
import os
import re
import signal
import sqlite3
import sys
import time
import zlib
from pathlib import Path
from urllib.parse import unquote

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from exclusions import SUBJECT  # noqa: E402,F401


def hit(text):
    """Whether text mentions the subject, also as a URL-encoded or underscored path (Sea_Org, %27s)."""
    return bool(text) and SUBJECT.search(unquote(text).replace("_", " ")) is not None

BLOCKS = {"p", "li", "dd", "dt", "tr", "figure", "blockquote", "pre", "caption", "table", "ul", "ol", "dl"}
BLOCK_CLASSES = ("thumb", "gallerybox", "hatnote", "quotebox", "sidebar", "infobox-caption")
JUNK_TAGS = ("script", "style", "link", "meta", "noscript", "template")
JUNK_CLASSES = ("navbox", "navbox-styles", "catlinks", "mw-editsection", "zim-footer", "sistersitebox", "noprint",
                "metadata", "mw-empty-elt", "portalbox", "side-box")
CHUNK = 200


# ------------------------------------------------------------------ cleaning one article (pure; tested)

def _classes(el):
    return (el.get("class") or "").split()


def _text(el):
    """Visible text plus the attributes that can carry the subject (alt and title text, link targets, image files)."""
    parts = [el.text_content()]
    for e in el.iter():
        for key in ("alt", "title", "href", "src"):
            value = e.get(key)
            if value:
                parts.append(unquote(value))
    return " ".join(parts)


def _removable(el, root):
    """The smallest sensible unit around an element: its block (used to remove images from the web)."""
    node = el
    while node is not None and node is not root:
        if node.tag in BLOCKS or any(c in BLOCK_CLASSES for c in _classes(node)):
            return node
        node = node.getparent()
    return el


def _strip_junk(root):
    for el in list(root.iter(*JUNK_TAGS)):
        el.drop_tree()
    for el in list(root.iter()):
        if isinstance(el.tag, str) and any(c in JUNK_CLASSES for c in _classes(el)) and el.getparent() is not None:
            el.drop_tree()
    for el in list(root.iter()):  # comments and processing instructions
        if not isinstance(el.tag, str) and el.getparent() is not None:
            el.drop_tree()


def lead_of(root, limit=500):
    """The opening paragraphs' text, for search by subject."""
    texts = []
    for p in root.iter("p"):
        if p.xpath("ancestor::section[@data-mw-section-id and @data-mw-section-id!='0']"):
            break
        text = re.sub(r"\s+", " ", re.sub(r"\[\d+\]", "", p.text_content())).strip()
        if len(text) > 30:
            texts.append(text)
        if sum(map(len, texts)) > limit or len(texts) >= 2:
            break
    return " ".join(texts)[:limit]


def clean_article(raw_html, title, known_paths, dropped_media=frozenset()):
    """
    Returns ("drop", None) if the page mentions the subject anywhere, or ("keep", (html, lead, media_paths)).
    known_paths: article paths kept in the output (links to anything else become plain text).
    """
    from lxml import html as lxml_html

    body_start = raw_html.find("<body")
    if hit(title or "") or hit(raw_html[max(body_start, 0):]):
        return "drop", None
    doc = lxml_html.document_fromstring(raw_html)
    root = next(iter(doc.find_class("mw-parser-output")), None)
    if root is None:
        root = doc.find("body") if doc.find("body") is not None else doc
    root.tag = "div"
    root.attrib.clear()
    _strip_junk(root)

    media = set()
    for a in list(root.iter("a")):
        href = a.get("href") or ""
        if href.startswith("#"):
            continue
        path = unquote(href.split("#")[0]).removeprefix("./")
        if href.startswith(("http:", "https:", "//", "mailto:")) or path not in known_paths:
            a.drop_tag()  # keep the words, drop the link
        else:
            for key in list(a.attrib):
                if key not in ("href", "title"):
                    del a.attrib[key]
    for img in list(root.iter("img")):
        if not any(parent is root for parent in img.iterancestors()):
            continue  # already removed with an earlier image's figure
        src = unquote(img.get("src") or "")
        path = re.sub(r"^(\./|\.\./)+", "", src)
        if not path or path in dropped_media or src.startswith(("http:", "https:", "//")):
            _removable(img, root).drop_tree()
            continue
        for key in ("srcset", "decoding", "loading", "data-file-width", "data-file-height", "data-file-type", "style"):
            img.attrib.pop(key, None)
        img.set("src", path)
        media.add(path)
    for el in root.iter():
        if isinstance(el.tag, str):
            for key in [k for k in el.attrib if k.startswith(("data-", "about", "typeof", "rel", "id")) and k != "id"]:
                del el.attrib[key]
    if hit(_text(root)):
        return "drop", None
    body = lxml_html.tostring(root, encoding="unicode")
    return "keep", (body, lead_of(root), sorted(media))


# ------------------------------------------------------------------ the database

SCHEMA = """
CREATE TABLE IF NOT EXISTS meta(key TEXT PRIMARY KEY, value TEXT);
CREATE TABLE IF NOT EXISTS article(id INTEGER PRIMARY KEY, path TEXT UNIQUE NOT NULL, title TEXT NOT NULL,
                                   lead TEXT NOT NULL, html BLOB NOT NULL);
CREATE TABLE IF NOT EXISTS lookup(key TEXT NOT NULL, article_id INTEGER NOT NULL, PRIMARY KEY(key, article_id))
    WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS media(path TEXT PRIMARY KEY, mime TEXT NOT NULL, data BLOB NOT NULL);
-- working tables, deleted at the end
CREATE TABLE IF NOT EXISTS work_entry(id INTEGER PRIMARY KEY, path TEXT NOT NULL, kind TEXT NOT NULL,
                                      target TEXT, title TEXT);
CREATE TABLE IF NOT EXISTS work_chunk(chunk INTEGER PRIMARY KEY);
CREATE TABLE IF NOT EXISTS work_media(path TEXT PRIMARY KEY);
"""


def step_done(db, name):
    return db.execute("SELECT 1 FROM meta WHERE key = ?", (f"step:{name}",)).fetchone() is not None


def mark(db, name):
    db.execute("INSERT OR REPLACE INTO meta VALUES(?, 'done')", (f"step:{name}",))
    db.commit()


def lookup_key(title):
    return re.sub(r"\s+", " ", title.replace("_", " ")).strip().lower()


# ------------------------------------------------------------------ workers

_archive = None
_known = None


def _open(zim, db_path):
    global _archive, _known
    signal.signal(signal.SIGINT, signal.SIG_IGN)  # the main process handles Ctrl-C
    from libzim.reader import Archive
    _archive = Archive(zim)
    if db_path:
        db = sqlite3.connect(db_path)
        _known = frozenset(p for (p,) in db.execute("SELECT path FROM work_entry WHERE kind IN ('html', 'redirect')"))
        db.close()


def _scan(ids):
    """Step 1: what each entry is. Any article mentioning the subject anywhere on its page is dropped whole."""
    out = []
    for i in ids:
        e = _archive.get_entry_by_id(i)
        if e.is_redirect:
            target = e
            for _ in range(10):
                if not target.is_redirect:
                    break
                target = target.get_redirect_entry()
            out.append((i, e.path, "redirect", None if target.is_redirect else target.path, e.title))
            continue
        item = e.get_item()
        if item.mimetype.startswith("text/html"):
            raw = bytes(item.content).decode("utf-8", "replace")
            body = raw[raw.find("<body"):] if "<body" in raw else raw
            kind = "drop" if hit(body) or hit(e.title) else "html"
            out.append((i, e.path, kind, None, e.title))
        elif item.mimetype.startswith("image/"):
            out.append((i, e.path, "image", item.mimetype, None))
    return out


def _convert(ids):
    """Step 3: clean and compress articles."""
    out = []
    for i in ids:
        e = _archive.get_entry_by_id(i)
        raw = bytes(e.get_item().content).decode("utf-8", "replace")
        verdict, result = clean_article(raw, e.title, _known)
        if verdict == "keep":
            body, lead, media = result
            out.append((i, e.path, e.title, lead, zlib.compress(body.encode("utf-8"), 6), media))
        else:
            out.append((i, e.path, None, None, None, None))
    return out


def _chunks(ids, size=CHUNK):
    return [ids[k:k + size] for k in range(0, len(ids), size)]


# ------------------------------------------------------------------ main

def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("zim")
    ap.add_argument("--out", default=os.path.expanduser("~/android-dev/work/encyclopedia.db"))
    ap.add_argument("--workers", type=int, default=max(1, min(6, (os.cpu_count() or 2) - 2)),
                    help="parallel workers (each needs about 1 GB of memory)")
    ap.add_argument("--hours", type=float, help="stop after this many hours; run again to continue")
    ap.add_argument("--sample", type=int, help="trial build from about this many articles (to a separate file)")
    args = ap.parse_args()

    from libzim.reader import Archive
    from tqdm import tqdm

    if args.sample and args.out == ap.get_default("out"):
        args.out = args.out.replace(".db", f"-sample{args.sample}.db")
    archive = Archive(args.zim)
    # A changed term list invalidates everything done so far: start again from the beginning.
    terms = hashlib.sha256((SUBJECT.pattern + Path(args.zim).name).encode()).hexdigest()
    if os.path.exists(args.out):
        old = sqlite3.connect(args.out)
        try:
            same = old.execute("SELECT value FROM meta WHERE key = 'terms'").fetchone() == (terms,)
        except sqlite3.Error:
            same = False
        old.close()
        if not same:
            print("The excluded terms (or the ZIM file) changed since the last run: starting again.", file=sys.stderr)
            for suffix in ("", "-wal", "-shm"):
                if os.path.exists(args.out + suffix):
                    os.remove(args.out + suffix)
    db = sqlite3.connect(args.out)
    db.executescript(SCHEMA)
    db.execute("PRAGMA journal_mode=WAL")
    db.execute("INSERT OR REPLACE INTO meta VALUES('terms', ?)", (terms,))
    db.commit()
    deadline = time.time() + args.hours * 3600 if args.hours else None
    stop = {"now": False}

    def interrupted(*_):
        stop["now"] = True
        print("\nstopping after the current batch; run again to continue", file=sys.stderr)
    signal.signal(signal.SIGINT, interrupted)

    def out_of_time():
        return stop["now"] or (deadline is not None and time.time() > deadline)

    def run(step, worker, ids, init_db, handle, desc):
        all_chunks = _chunks(ids)
        pending = [(n, c) for n, c in enumerate(all_chunks)
                   if not db.execute("SELECT 1 FROM work_chunk WHERE chunk = ?", (step * 10_000_000 + n,)).fetchone()]
        with mp.Pool(args.workers, initializer=_open, initargs=(args.zim, args.out if init_db else None)) as pool, \
                tqdm(total=len(ids), initial=(len(all_chunks) - len(pending)) * CHUNK, desc=desc, unit=" entries") as bar:
            results = pool.imap(worker, [c for _, c in pending])
            for (n, chunk), result in zip(pending, results):
                handle(result)
                db.execute("INSERT INTO work_chunk VALUES(?)", (step * 10_000_000 + n,))
                db.commit()
                bar.update(len(chunk))
                if out_of_time():
                    pool.terminate()
                    return False
        return True

    # 1. Scan every entry.
    if not step_done(db, "scan"):
        ids = list(range(archive.entry_count))
        ok = run(1, _scan, ids, False,
                 lambda rows: db.executemany("INSERT OR REPLACE INTO work_entry VALUES(?, ?, ?, ?, ?)", rows),
                 "1/4 scan")
        if not ok:
            return 1
        if args.sample:  # about N articles
            n_html = db.execute("SELECT count(*) FROM work_entry WHERE kind = 'html'").fetchone()[0]
            step = max(1, n_html // args.sample)
            db.execute("UPDATE work_entry SET kind = 'skipped' WHERE kind = 'html' AND id % ? != 0", (step,))
        mark(db, "scan")

    # 2. Redirects survive only if they lead to a kept article and do not themselves name the subject.
    if not step_done(db, "redirects"):
        kept = {p for (p,) in db.execute("SELECT path FROM work_entry WHERE kind = 'html'")}
        bad = [(i,) for i, path, target, title in
               db.execute("SELECT id, path, target, title FROM work_entry WHERE kind = 'redirect'")
               if target not in kept or hit(path) or hit(title or "")]
        db.executemany("UPDATE work_entry SET kind = 'drop' WHERE id = ?", bad)
        mark(db, "redirects")

    # 3. Clean and store the articles.
    if not step_done(db, "convert"):
        ids = [i for (i,) in db.execute("SELECT id FROM work_entry WHERE kind = 'html' ORDER BY id")]

        def store(rows):
            for i, path, title, lead, html, media in rows:
                if title is None:  # dropped only now (e.g. nothing left after removing passages)
                    db.execute("UPDATE work_entry SET kind = 'drop' WHERE id = ?", (i,))
                    continue
                db.execute("INSERT OR REPLACE INTO article VALUES(?, ?, ?, ?, ?)", (i, path, title, lead, html))
                db.executemany("INSERT OR IGNORE INTO work_media VALUES(?)", [(m,) for m in media])
        if not run(3, _convert, ids, True, store, "2/4 clean articles"):
            return 1
        mark(db, "convert")

    # 4. Images used by the kept articles.
    if not step_done(db, "media"):
        paths = [p for (p,) in db.execute("SELECT path FROM work_media WHERE path NOT IN (SELECT path FROM media)")]
        with tqdm(total=len(paths), desc="3/4 images", unit=" images") as bar:
            for n, path in enumerate(paths, 1):
                try:
                    item = archive.get_entry_by_path(path).get_item()
                    if item.mimetype.startswith("image/"):
                        db.execute("INSERT OR REPLACE INTO media VALUES(?, ?, ?)", (path, item.mimetype, bytes(item.content)))
                except KeyError:
                    pass
                bar.update(1)
                if n % 1000 == 0:
                    db.commit()
                    if out_of_time():
                        return 1
        db.commit()
        mark(db, "media")

    # 5. Lookup and search tables, the final check, and removal of everything else.
    if not step_done(db, "finish"):
        print("4/4 indexes and final check", file=sys.stderr)
        db.execute("DELETE FROM lookup")
        ids_by_path = dict(db.execute("SELECT path, id FROM article"))
        db.executemany("INSERT OR IGNORE INTO lookup VALUES(?, ?)",
                       [(lookup_key(t), i) for i, t in db.execute("SELECT id, title FROM article")])
        db.executemany("INSERT OR IGNORE INTO lookup VALUES(?, ?)",
                       [(lookup_key(t or p), ids_by_path[target]) for p, t, target in
                        db.execute("SELECT path, title, target FROM work_entry WHERE kind = 'redirect'")
                        if target in ids_by_path])
        db.execute("DROP TABLE IF EXISTS article_fts")
        # FTS4, not FTS5: Android's own SQLite always has FTS4. External content: docid = article.id.
        db.execute("CREATE VIRTUAL TABLE article_fts USING fts4(content='article', title, lead, tokenize=porter)")
        db.execute("INSERT INTO article_fts(article_fts) VALUES('rebuild')")
        db.execute("INSERT INTO article_fts(article_fts) VALUES('optimize')")  # one merged index: faster searches
        problems = verify(db)
        if problems:
            for p in problems[:20]:
                print("  STILL PRESENT:", p, file=sys.stderr)
            print(f"FAILED: {len(problems)} matches remain; encyclopedia.db is not finished.", file=sys.stderr)
            return 2
        info = {k: archive.get_metadata(k).decode("utf-8", "replace") for k in ("Name", "Title", "Date", "Source")
                if k in archive.metadata_keys}
        counts = {"articles": db.execute("SELECT count(*) FROM article").fetchone()[0],
                  "images": db.execute("SELECT count(*) FROM media").fetchone()[0],
                  "removed_articles": db.execute("SELECT count(*) FROM work_entry WHERE kind = 'drop'").fetchone()[0]}
        db.executemany("INSERT OR REPLACE INTO meta VALUES(?, ?)",
                       [(f"source_{k.lower()}", v) for k, v in info.items()] +
                       [(k, str(v)) for k, v in counts.items()] + [("sample", str(args.sample or 0))])
        for table in ("work_entry", "work_chunk", "work_media"):
            db.execute(f"DROP TABLE {table}")
        db.execute("DELETE FROM meta WHERE key LIKE 'step:%'")
        db.commit()
        db.execute("PRAGMA journal_mode=DELETE")
        print("compacting (removed material is overwritten)...", file=sys.stderr)
        db.execute("VACUUM")
        db.execute("ANALYZE")  # statistics, so SQLite picks the fastest plan for each lookup
        db.close()
        print(f"done: {args.out}: {counts['articles']} articles, {counts['images']} images, "
              f"{counts['removed_articles']} articles and redirects removed", file=sys.stderr)
    return 0


def verify(db):
    """Every stored string, read back: titles, leads, article text and attributes, lookup keys, image paths."""
    from lxml import html as lxml_html
    problems = []
    for i, path, title, lead, html in db.execute("SELECT id, path, title, lead, html FROM article"):
        body = zlib.decompress(html).decode("utf-8")
        text = _text(lxml_html.fragment_fromstring(body, create_parent="div"))
        for label, value in (("path", path), ("title", title), ("lead", lead), ("text", text)):
            if hit(value or ""):
                problems.append(f"article {i} {label}")
    problems += [f"lookup {k}" for (k,) in db.execute("SELECT key FROM lookup") if hit(k)]
    problems += [f"image {p}" for (p,) in db.execute("SELECT path FROM media") if hit(p)]
    return problems


if __name__ == "__main__":
    sys.exit(main())
