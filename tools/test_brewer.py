"""Run: python3 -B tools/test_brewer.py"""
import unittest

from brewer import parse

SAMPLE = """Break  of  Day.    Day-break. 

'■'At  lu'e.'ik  of  (lav  1  will  cume  to  thee  ai-'.-iin." 
Wnnl^ii-iirth  :  Pet  Lamb,  stanza  l.".. 

Break  the  Ice  {To).  To  prepare 
the  way ;  to  cause  the  stiffness  and  re- 
serve of  intercourse  with  a  stranger  to 
relax :  to  impart  to  another  bit  by  bit 
distres.sing  news  or  a  delicate  subject. 

Abde'ra.  A  maritime  town  of  Thrace, 
said  in  fable  to  have  been  founded  by 
Abdera,  sister  of  Diomede.  It  was  so 
overrun  with  rats  that  it  was  abandoned, 
and  the  Abderitans  migrated  to  Mace- 
donia. 

Abderite  (3  syl.).  A  scoffer,  so  called 
from  Democ'ritos. 

ABDERA  4  ABSOLUTE

Ice  (1  syl.).  To  break  the  ice.  To 
broach  a  disagreeable  subject;  to  open 
the  way.  In  allusion  to  breaking  ice  for 
bathers.       (Latin,     scin'dcrc^     (jlacicin ; 
"""

KNOWN = set("""of day break the ice to prepare way cause stiffness and reserve intercourse with a stranger relax impart
another bit by distressing news or delicate subject maritime town thrace said in fable have been founded sister it was
so overrun rats that abandoned migrated macedonia scoffer called from broach disagreeable open allusion breaking for
bathers abdera abderitans diomede democritos latin""".split())


class ParseTest(unittest.TestCase):
    def setUp(self):
        self.entries = dict(parse(SAMPLE, KNOWN))

    def test_headwords_lose_stress_marks_and_bracketed_notes(self):
        self.assertEqual(["Break of Day", "Break the Ice", "Abdera", "Abderite", "Ice"], list(self.entries))

    def test_lines_are_rejoined_and_hyphens_mended(self):
        self.assertTrue(self.entries["Break the Ice"].startswith("To prepare the way; to cause the stiffness and reserve of"))
        self.assertIn("migrated to Macedonia.", self.entries["Abdera"])

    def test_garbled_quotations_and_page_headers_are_dropped(self):
        self.assertEqual("Day-break.", self.entries["Break of Day"])
        self.assertNotIn("ABSOLUTE", self.entries["Abderite"])

    def test_garbled_sentences_inside_an_entry_are_dropped(self):
        ice = self.entries["Ice"]
        self.assertIn("To break the ice.", ice)
        self.assertNotIn("scin", ice)


if __name__ == "__main__":
    unittest.main()
