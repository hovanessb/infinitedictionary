"""Tests for build_encyclopedia.clean_article. Run: ~/android-dev/venv/bin/python -B tools/test_encyclopedia.py"""
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from build_encyclopedia import clean_article  # noqa: E402
from exclusions import SUBJECT  # noqa: E402


def page(*sections, head=""):
    body = "".join(sections)
    return (f"<html><head><title>T</title><script>RLCONF={{'wgCategories':['American Scientologists']}}</script>{head}"
            f"</head><body><div class='mw-parser-output'>{body}</div></body></html>")


LEAD = "<section data-mw-section-id='0'><p>Jane Doe is an American actress known for many films and plays.</p></section>"
CAREER = ("<section data-mw-section-id='1'><div class='mw-heading mw-heading2'><h2>Career</h2></div>"
          "<p>She appeared in a long run of stage productions and films over three decades of work.</p>"
          "<p>She studied acting in New York and Los Angeles with several teachers.</p>"
          + "<p>Over the years she worked with many directors, writers and companies on new productions.</p>" * 6
          + "</section>")


class CleanArticle(unittest.TestCase):
    known = frozenset({"Films", "New_York"})

    def keep(self, raw, title="Jane Doe"):
        verdict, result = clean_article(raw, title, self.known)
        self.assertEqual("keep", verdict)
        return result

    def test_ordinary_article_kept_with_links_and_images(self):
        html, lead, media = self.keep(page(LEAD.replace("films", "<a href='Films'>films</a>"), CAREER,
                                           "<figure><img src='./_assets_/abc/Pic.jpg'><figcaption>A photo</figcaption></figure>"))
        self.assertIn("<a href=\"Films\"", html)
        self.assertEqual(["_assets_/abc/Pic.jpg"], media)
        self.assertIn("American actress", lead)
        self.assertNotIn("RLCONF", html)  # page headers (with category lists) never kept

    def test_any_mention_anywhere_drops_the_whole_page(self):
        mentions = [
            "<p>She joined Scientology in 1990.</p>",                                   # text
            "<section><div class='mw-heading'><h2>Dianetics</h2></div></section>",      # heading
            "<p>Her mentor was L. <b>Ron</b> Hubbard briefly.</p>",                     # split across tags
            "<figure><img src='./_assets_/x/E-meter.jpg' alt='a device'></figure>",     # image file name
            "<p>See <a href='Xenu'>this page</a>.</p>",                                 # link target
            "<div class='catlinks'>Categories: American Scientologists</div>",          # category links
            "<div class='navbox'><a href='Sea_Org'>x</a></div>",                        # navigation box
            "<p>See <a href='Church_of_Scientology%27s_history'>here</a>.</p>",         # URL-encoded
        ]
        for mention in mentions:
            with self.subTest(mention=mention):
                self.assertEqual("drop", clean_article(page(LEAD, CAREER, mention), "Jane Doe", self.known)[0])
        self.assertEqual("drop", clean_article(page(LEAD, CAREER), "Xenu", self.known)[0])

    def test_ordinary_words_alone_do_not_drop(self):
        html, _, _ = self.keep(page(LEAD, CAREER, "<p>Auditing of the accounts was done every year. The engram "
                                    "theory of memory is studied by neuroscientists. Freddie Hubbard played trumpet.</p>"))
        self.assertIn("Auditing", html)

    def test_unknown_and_web_links_become_text(self):
        html, _, _ = self.keep(page(LEAD, "<p>See <a href='Removed_page'>this</a> and "
                                    "<a href='https://example.org'>that</a> for more about the films.</p>", CAREER))
        self.assertNotIn("<a", html.replace("<a href=\"Films\"", ""))
        self.assertIn("this", html)

    def test_two_web_images_in_one_figure(self):
        html, _, media = self.keep(page(LEAD, CAREER, "<figure><img src='https://example.org/a.png'>"
                                        "<img src='//example.org/b.png'><figcaption>Two</figcaption></figure>"))
        self.assertNotIn("example.org", html)
        self.assertEqual([], media)

    def test_kept_html_never_matches(self):
        _, (html, lead, media) = clean_article(page(LEAD, CAREER, "<ul><li>Films</li></ul>"), "Jane Doe", self.known)
        self.assertIsNone(SUBJECT.search(html + lead + " ".join(media)))


if __name__ == "__main__":
    unittest.main()
