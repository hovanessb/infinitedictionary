"""Run: python3 -B tools/test_exclusions.py"""
import unittest

from exclusions import is_excluded, keep_examples, record_mentions


class ExclusionTest(unittest.TestCase):
    def test_specific_headwords_are_removed(self):
        for word in ("Scientology", "Scientologists", "Dianetics", "thetan", "Operating Thetan", "E-meter",
                     "Sea Org", "Xenu", "Narconon", "suppressive person", "preclear", "OT III"):
            self.assertTrue(is_excluded(word, "any definition"), word)

    def test_only_the_specialist_sense_of_an_ordinary_word_is_removed(self):
        self.assertTrue(is_excluded("can", "An E-meter used in Scientology auditing."))
        self.assertTrue(is_excluded("clear", "A person free of engrams.", labels=["Scientology"]))
        self.assertTrue(is_excluded("squirrel", "One who alters L. Ron Hubbard's technology."))
        for word, definition in (("can", "A metal container."), ("clear", "Transparent."),
                                 ("audit", "An examination of financial accounts."), ("squirrel", "A rodent.")):
            self.assertFalse(is_excluded(word, definition), word)

    def test_lookalikes_are_kept(self):
        for word in ("engram", "hubbard squash", "Mother Hubbard", "Old Mother Hubbard", "scientist", "theta",
                     "dialectics", "sea organ", "fair game", "free zone", "Flag Day", "oat", "hot"):
            self.assertFalse(is_excluded(word, "any definition"), word)

    def test_matching_examples_go_but_others_stay(self):
        self.assertEqual(["a bright day"], keep_examples(["a bright day", "a book on Dianetics"]))

    def test_whole_records_are_checked(self):
        self.assertTrue(record_mentions({"word": "x", "related": [{"word": "Scientologist"}]}))
        self.assertFalse(record_mentions({"word": "x", "related": [{"word": "scientist"}]}))


if __name__ == "__main__":
    unittest.main()
