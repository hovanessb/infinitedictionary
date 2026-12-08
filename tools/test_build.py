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
            CREATE TABLE phrase_example(sentence TEXT); CREATE TABLE usage_note(text TEXT);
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



class PhraseLinkTest(unittest.TestCase):
    def test_meaningful_words_link_to_their_phrases(self):
        from build_full_dictionary import phrase_links
        ids = {"break": 1, "the": 2, "ice": 3, "break the ice": 4, "on thin ice": 5, "thin": 6, "kick the bucket": 7,
               "bucket": 8}
        links = sorted(phrase_links(ids))
        self.assertIn((3, 4), links)      # ice -> break the ice
        self.assertIn((3, 5), links)      # ice -> on thin ice
        self.assertIn((8, 7), links)      # bucket -> kick the bucket
        self.assertNotIn((2, 4), links)   # "the" links to nothing

    def test_lowercase_word_wins_over_acronym(self):
        from build_full_dictionary import phrase_links
        self.assertIn((3, 4), list(phrase_links({"ICE": 9, "ice": 3, "break the ice": 4})))
        self.assertIn((3, 4), list(phrase_links({"ice": 3, "ICE": 9, "break the ice": 4})))

    def test_words_link_case_and_accent_insensitively(self):
        from build_full_dictionary import phrase_links
        self.assertIn((1, 2), list(phrase_links({"cafe": 1, "Café au lait": 2})))



class MagpieTest(unittest.TestCase):
    def row(self, idiom, sentence, label="i", confidence=1.0, variant="identical"):
        return {"idiom": idiom, "label": label, "confidence": confidence, "variant_type": variant,
                "context": ["Before .", "Also before .", sentence, "After .", "Also after ."]}

    def test_tokenized_sentences_read_naturally(self):
        from build_full_dictionary import detokenize
        self.assertEqual("She helps break the ice when I am interviewing.",
                         detokenize("She helps break the ice when I am interviewing ."))
        self.assertEqual('He said, "don\'t" (twice).', detokenize("He said , \" do n't \" ( twice ) ."))

    def test_picks_short_figurative_examples_and_one_literal(self):
        from build_full_dictionary import magpie_examples
        rows = [self.row("break the ice", f"Sentence {n} breaks the ice well enough here .") for n in range(5)]
        rows.append(self.row("break the ice", "They had to break the ice on the pond .", label="l"))
        rows.append(self.row("break the ice", "Unsure .", confidence=0.5))
        picked = magpie_examples(rows, {"break the ice": 4})
        self.assertEqual(3, sum(1 for _, _, figurative in picked if figurative))
        self.assertIn((4, "They had to break the ice on the pond.", 0), picked)

    def test_prefers_sentences_that_show_the_idiom_in_context(self):
        from build_full_dictionary import magpie_examples
        rows = [self.row("spill the beans", "' Spill the beans ."),
                self.row("spill the beans", "Spill the beans , Will ."),
                self.row("spill the beans", "If you spill the beans now , the whole surprise party will be ruined .")]
        picked = [s for _, s, _ in magpie_examples(rows, {"spill the beans": 2})]
        self.assertEqual("If you spill the beans now, the whole surprise party will be ruined.", picked[0])

    def test_unmatched_quote_marks_are_removed(self):
        from build_full_dictionary import detokenize
        self.assertEqual("Spill the beans.", detokenize("' Spill the beans ."))
        self.assertEqual("Can't spill the beans.", detokenize("‘ Can't spill the beans ."))

    def test_excluded_subject_and_unknown_idioms_are_skipped(self):
        from build_full_dictionary import magpie_examples
        rows = [self.row("break the ice", "Scientology courses break the ice ."), self.row("not in dictionary", "Fine .")]
        self.assertEqual([], magpie_examples(rows, {"break the ice": 4}))



class PlaceholderTest(unittest.TestCase):
    def test_wiktionary_see_also_stubs_are_not_definitions(self):
        from build_full_dictionary import is_placeholder
        self.assertTrue(is_placeholder("Used other than figuratively or idiomatically: see break, the, ice."))
        self.assertTrue(is_placeholder("Used other than as an idiom: see kick, the, bucket."))
        self.assertFalse(is_placeholder("To start a conversation."))
        self.assertFalse(is_placeholder("Used to express surprise."))



class WebsterAdditionsTest(unittest.TestCase):
    def entry(self, head, etymology=None, usage=None):
        from webster import Entry
        return Entry([head], "noun", etymology, ["a sense"], usage)

    def test_fills_missing_etymologies_and_adds_usage_notes(self):
        from build_full_dictionary import webster_additions
        words = {"sorbent": 1, "stubborn": 2, "cat": 3}
        etymologies, notes = webster_additions(
            [self.entry("Sorbent", "L. sorbens, p. pr. of sorbere to suck in."),
             self.entry("Stubborn", usage="Obstinate is used of either active or passive persistence."),
             self.entry("Cat", "AS. cat.")],
            words, has_etymology={3})
        self.assertEqual([(1, "Latin sorbens, p. pr. of sorbere to suck in.")], etymologies)
        self.assertEqual([(2, "Obstinate is used of either active or passive persistence.")], notes)

    def test_plain_word_wins_over_acronym_and_excluded_subject_is_skipped(self):
        from build_full_dictionary import webster_additions
        etymologies, _ = webster_additions([self.entry("Pet", "Perh. fr. Ir. peat, akin to Gael. peata.")],
                                           {"PET": 9, "pet": 4}, has_etymology=set())
        self.assertEqual(4, etymologies[0][0])
        _, notes = webster_additions([self.entry("Cult", usage="Unlike Scientology, ...")], {"cult": 5}, set())
        self.assertEqual([], notes)



class VectorFileTest(unittest.TestCase):
    def test_round_trip_and_nearest_meaning(self):
        import os, struct, tempfile
        from build_full_dictionary import VectorFile, quantize
        path = os.path.join(tempfile.mkdtemp(), "dictionary.vec")
        with VectorFile(path, dims=4) as f:
            f.add(7, quantize([1.0, 0.0, 0.0, 0.0]))
            f.add(9, quantize([0.0, 1.0, 0.0, 0.0]))
        raw = open(path, "rb").read()
        self.assertEqual(b"IDVEC001", raw[:8])
        self.assertEqual((4, 2), struct.unpack("<ii", raw[8:16]))
        self.assertEqual(16 + 2 * (4 + 4), len(raw))
        first_id, = struct.unpack("<i", raw[16:20])
        self.assertEqual(7, first_id)
        self.assertEqual(bytes([255, 128, 128, 128]), raw[20:24])  # round(x * 127) + 128

    def test_quantize_clamps(self):
        from build_full_dictionary import quantize
        self.assertEqual(bytes([0, 1, 128, 255]), quantize([-2.0, -1.0, 0.0, 2.0]))


if __name__ == "__main__":
    unittest.main()
