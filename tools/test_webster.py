"""Run: python3 -B tools/test_webster.py"""
import unittest

from webster import entries, paragraphs_from_html, paragraphs_from_text, readable_etymology

TEXT = """Sab"bath (?), n. [OE. sabat, sabbat, F. sabbat, L. sabbatum, Gr.
sa`bbaton, fr. Heb. shabbth, fr. shbath to rest from labor. Cf.
Sabbat.] 1. A season or day of rest; one day in seven appointed for
rest or worship.

2. The seventh day of the week in the Jewish calendar.

Stub"born (?), a. [OE. stoburn, stiborn, fr. AS. stybb a stub.] 1.
Firm as a stub or stump; fixed; set; hence, unreasonably obstinate.

2. Stiff; not flexible; as, a stubborn bow.

Syn. -- Inflexible; obstinate; headstrong.

Stubborn, Obstinate. Obstinate is used of either active or passive
persistence in one's views or conduct, in spite of the wishes of
others. Stubborn describes an extreme degree of passive obstinacy. --
Stub"born*ly, adv. -- Stub"born*ness, n.

Stub"by (?), a. 1. Abounding with stubs.
"""

HTML = """<p>
      Gab"ber (?), <i>n.</i> <b>1.</b> A liar; a deceiver. [Obs.]
    </p>
<p>
<b>2.</b> One addicted to idle talk.
    </p>
<p>
      Gab`ar*dine", Gab`er*dine" (&amp;?;), <i>n.</i> [Sp. <i>gabardina</i>; cf.
      It. <i>gavardina</i>.] A coarse frock or loose upper garment. <i>Shak.</i>
</p>"""


class WebsterTest(unittest.TestCase):
    def setUp(self):
        self.text = {e.headwords[0]: e for e in entries(paragraphs_from_text(TEXT))}
        self.html = {e.headwords[0]: e for e in entries(paragraphs_from_html(HTML))}

    def test_headwords_lose_syllable_marks(self):
        self.assertEqual(["Sabbath", "Stubborn", "Stubby"], list(self.text))
        self.assertEqual(["Gabardine", "Gaberdine"], self.html["Gabardine"].headwords)

    def test_part_of_speech_is_spelled_out(self):
        self.assertEqual("noun", self.text["Sabbath"].pos)
        self.assertEqual("adjective", self.text["Stubborn"].pos)

    def test_etymology_is_the_bracket_after_the_part_of_speech(self):
        self.assertTrue(self.text["Sabbath"].etymology.startswith("OE. sabat, sabbat, F. sabbat, L. sabbatum"))
        self.assertIsNone(self.text["Stubby"].etymology)
        self.assertEqual("Sp. gabardina; cf. It. gavardina.", self.html["Gabardine"].etymology)

    def test_numbered_senses_continue_across_paragraphs(self):
        senses = self.html["Gabber"].senses
        self.assertEqual(["A liar; a deceiver. [Obs.]", "One addicted to idle talk."], senses)

    def test_usage_note_comes_from_the_synonym_paragraphs(self):
        note = self.text["Stubborn"].usage
        self.assertTrue(note.startswith("Obstinate is used of either active or passive persistence"))
        self.assertNotIn('Stub"born*ly', note)
        self.assertIsNone(self.text["Sabbath"].usage)

    def test_etymology_abbreviations_are_spelled_out(self):
        self.assertEqual("Old English sabat, sabbat, French sabbat, Latin sabbatum, Greek sabbaton, from Hebrew shabbth",
                         readable_etymology("OE. sabat, sabbat, F. sabbat, L. sabbatum, Gr. sa`bbaton, fr. Heb. shabbth"))


    def test_entry_without_space_before_its_bracket_is_still_an_entry(self):
        text = """So*lic"it (?), v. t. [L. sollicitare.] 1. To ask from with earnestness.

Syn. -- To ask; request; beg.

So*lic"it*ant (?), n.[L. sollicitans, p. pr. ] One who solicits.
"""
        found = {e.headwords[0]: e for e in entries(paragraphs_from_text(text))}
        self.assertIn("Solicitant", found)
        self.assertIsNone(found["Solicit"].usage)

    def test_usage_note_ignores_quotations_and_phrase_entries(self):
        text = """O"di*um (?), n. [L.] 1. Hatred; dislike.

Syn. -- Hatred; abhorrence.

"I wish I had a cause to seek him there." Shak.

Sub*jec"tive (?), a. [L. subjectivus.] 1. Relating to the subject.

Syn. -- Personal; internal.

Subjective sensation (Physiol.), one of the sensations occurring when stimuli excite the nerves.
"""
        found = {e.headwords[0]: e for e in entries(paragraphs_from_text(text))}
        self.assertIsNone(found["Odium"].usage)
        self.assertIsNone(found["Subjective"].usage)

    def test_only_meaningful_etymologies_are_kept(self):
        from webster import useful_etymology
        self.assertIsNone(useful_etymology("See Interest, v. t."))
        self.assertIsNone(useful_etymology("Cf. Gr. &?;."))
        self.assertIsNone(useful_etymology("Pref. para- + aldehyde."))
        self.assertEqual("French sarabande, Spanish zarabanda, from Persian serbend a song.",
                         useful_etymology("F. sarabande, Sp. zarabanda, fr. Pers. serbend a song."))


    def test_usage_note_inside_the_synonym_paragraph_as_in_the_real_text(self):
        text = """Stub"born (?), a. [OE. stoburn.] 1. Firm as a stub or stump.

Syn. -- Obstinate; inflexible; obdurate; headstrong; stiff; hardy;
firm; refractory; intractable; rugged; contumacious; heady. --
Stubborn, Obstinate. Obstinate is used of either active or passive
persistence in one's views or conduct, in spite of the wishes of
others. Stubborn describes an extreme degree of passive obstinacy. --
Stub"born*ly, adv. -- Stub"born*ness, n.
"""
        stubborn = next(entries(paragraphs_from_text(text)))
        self.assertTrue(stubborn.usage.startswith("Obstinate is used of either active or passive persistence"))
        self.assertTrue(stubborn.usage.endswith("passive obstinacy."))


if __name__ == "__main__":
    unittest.main()
