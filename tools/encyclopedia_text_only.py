#!/usr/bin/env python3
"""Make a smaller encyclopedia without pictures, for phones with little space (the Moto G 2014 has about 3 GB).

    ~/android-dev/venv/bin/python -B tools/encyclopedia_text_only.py \
        ~/android-dev/work/encyclopedia.db ~/android-dev/work/encyclopedia-text.db

Every article is kept; images, their figures and galleries are taken out of the text (captions go with them),
and the image table is left empty. The same final check as build_encyclopedia.py runs on the result.
Copy it to the phone under the usual name, encyclopedia.db.
"""
import os
import sqlite3
import sys
import zlib

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from build_encyclopedia import SCHEMA, verify  # noqa: E402

PICTURE_CLASSES = ("thumb", "gallery", "gallerybox", "tmulti", "infobox-image", "mw-halign-right", "mw-halign-left")


def without_pictures(body):
    from lxml import html as lxml_html
    root = lxml_html.fragment_fromstring(body, create_parent="div")
    for el in list(root.iter()):
        if el.getparent() is None or not isinstance(el.tag, str):
            continue
        if el.tag in ("figure", "img", "picture") or any(c in PICTURE_CLASSES for c in (el.get("class") or "").split()):
            if any(p is root for p in el.iterancestors()):
                el.drop_tree()
    inner = "".join(lxml_html.tostring(child, encoding="unicode") for child in root)
    return (root.text or "") + inner


def main():
    from tqdm import tqdm
    source, out = sys.argv[1], sys.argv[2]
    if os.path.exists(out):
        os.remove(out)
    db = sqlite3.connect(out)
    db.executescript(SCHEMA)
    if not os.path.exists(source):
        sys.exit(f"no such file: {source}")
    db.execute("ATTACH DATABASE ? AS src", (os.path.abspath(source),))
    db.execute("INSERT INTO meta SELECT * FROM src.meta")
    db.execute("INSERT OR REPLACE INTO meta VALUES('images', '0')")
    db.execute("INSERT OR REPLACE INTO meta VALUES('variant', 'text only')")
    db.execute("INSERT INTO lookup SELECT * FROM src.lookup")
    total = db.execute("SELECT count(*) FROM src.article").fetchone()[0]
    rows = db.execute("SELECT id, path, title, lead, html FROM src.article").fetchall()
    with tqdm(total=total, desc="articles without pictures", unit=" articles") as bar:
        for n, (i, path, title, lead, html) in enumerate(rows, 1):
            body = without_pictures(zlib.decompress(html).decode("utf-8"))
            db.execute("INSERT INTO article VALUES(?, ?, ?, ?, ?)",
                       (i, path, title, lead, zlib.compress(body.encode("utf-8"), 9)))
            bar.update(1)
            if n % 5000 == 0:
                db.commit()
    db.commit()
    db.execute("DETACH DATABASE src")
    for table in ("work_entry", "work_chunk", "work_media"):
        db.execute(f"DROP TABLE {table}")
    db.execute("CREATE VIRTUAL TABLE article_fts USING fts4(content='article', title, lead, tokenize=porter)")
    db.execute("INSERT INTO article_fts(article_fts) VALUES('rebuild')")
    db.execute("INSERT INTO article_fts(article_fts) VALUES('optimize')")
    problems = verify(db)
    if problems:
        print(f"FAILED: {len(problems)} matches remain", file=sys.stderr)
        return 2
    db.commit()
    db.execute("VACUUM")
    db.execute("ANALYZE")
    db.close()
    print(f"done: {out}, {os.path.getsize(out) / 1e9:.2f} GB, {total} articles", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
