"""Run: python3 -B tools/test_build.py"""
import unittest

from build_full_dictionary import MAX_PROMPT_CHARS, make_request


class RequestTest(unittest.TestCase):
    def test_huge_synonym_lists_are_trimmed(self):
        ask = make_request("big", "adjective", "Of great size.", [f"word{i}" for i in range(509)])
        self.assertLessEqual(len(ask), MAX_PROMPT_CHARS)
        self.assertIn("word0", ask)

    def test_long_definitions_and_feedback_stay_bounded(self):
        ask = make_request("x", "noun", "y " * 2000, ["a"], feedback=["hard words: " + ", ".join(["q"] * 900)])
        self.assertLessEqual(len(ask), MAX_PROMPT_CHARS)

    def test_short_input_is_unchanged(self):
        ask = make_request("lucid", "adjective", "easily understood", ["clear"])
        self.assertEqual("Headword: lucid (adjective)\nSynonyms to avoid: clear\nDefinition: easily understood", ask)


class VerifyTest(unittest.TestCase):
    def _db(self, text):
        import sqlite3
        db = sqlite3.connect(":memory:")
        db.executescript("""CREATE TABLE word(id INTEGER PRIMARY KEY, word TEXT); CREATE TABLE form(norm TEXT);
            CREATE TABLE etymology(text TEXT, steps TEXT); CREATE TABLE meaning(plain TEXT, definition TEXT, labels TEXT,
            example TEXT, synonyms TEXT); CREATE TABLE meaning_source(definition TEXT, example TEXT);
            CREATE VIRTUAL TABLE meaning_fts USING fts4(content="", text, tokenize=porter);""")
        db.execute("INSERT INTO word VALUES(1, 'light')")
        db.execute("INSERT INTO meaning(definition) VALUES(?)", (text,))
        db.execute("INSERT INTO meaning_fts(docid, text) VALUES(1, 'the brightness that lets you see')")
        db.commit()
        return db

    def test_contentless_search_index_is_not_a_failure(self):
        from build_full_dictionary import verify
        verify(self._db("the brightness that lets you see"))  # must not exit

    def test_excluded_subject_still_fails(self):
        from build_full_dictionary import verify
        with self.assertRaises(SystemExit):
            verify(self._db("a word used in Scientology"))



class EtymologyTextTest(unittest.TestCase):
    def test_tree_block_is_removed(self):
        from build_full_dictionary import clean_etymology
        raw = "Etymology tree\nProto-Indo-European *deyḱ-\nMiddle English dixionare\nEnglish dictionary\nFrom Middle English dixionare."
        self.assertEqual("From Middle English dixionare.", clean_etymology(raw, "dictionary"))

    def test_plain_text_is_untouched(self):
        from build_full_dictionary import clean_etymology
        self.assertEqual("From Latin causa.", clean_etymology("From Latin causa.", "cause"))

    def test_tree_without_prose_becomes_nothing(self):
        from build_full_dictionary import clean_etymology
        self.assertIsNone(clean_etymology("Etymology tree\nLatin causa\nEnglish cause", "cause"))


if __name__ == "__main__":
    unittest.main()
