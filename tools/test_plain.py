"""Run: ~/android-dev/venv/bin/python -B tools/test_plain.py"""
import unittest

from plain_definitions import problems

EVERYDAY = set("to tell a secret before you are meant start talking make people feel more relaxed doing small "
               "thing soon stops bigger problem later the there they them that is of and in for".split())


class CircularityTest(unittest.TestCase):
    def test_function_words_of_an_idiom_may_be_used(self):
        self.assertEqual([], problems("spill the beans", ["reveal"], "to tell a secret before you are meant to", EVERYDAY))
        self.assertEqual([], problems("a stitch in time saves nine", [],
                                      "doing a small thing soon stops a bigger problem later", EVERYDAY))

    def test_reusing_most_of_an_idiom_is_circular(self):
        self.assertIn("uses the headword or its family",
                      problems("break the ice", [], "to break the ice so people feel more relaxed", EVERYDAY))
        self.assertIn("uses the headword or its family",
                      problems("deep sleep", [], "a deep sleeping state", EVERYDAY | {"deep", "sleeping", "state"}))

    def test_one_shared_word_in_a_compound_is_fine(self):
        self.assertEqual([], problems("false friend", [], "a person who pretends to be a friend",
                                      {"a", "person", "who", "pretends", "to", "be", "friend"}))

    def test_function_words_do_not_ban_lookalikes(self):
        # "the" must not ban "they", and "every" must not ban "everyone"
        text = "everyone will have a time when they win"
        self.assertEqual([], problems("every dog has its day", [], text, set(text.split())))
        text = "things seem better to other people than they are for you"
        self.assertEqual([], problems("the grass is always greener on the other side", [], text, set(text.split())))

    def test_single_words_unchanged(self):
        self.assertIn("uses the headword or its family", problems("obstinate", [], "being obstinately stuck", EVERYDAY))
        self.assertEqual([], problems("lucid", [], "easy to understand", {"easy", "to", "understand"}))


if __name__ == "__main__":
    unittest.main()
