# knownlines.py denemeleri: ağ ve döküm yok. Çalıştırma: python3 -m unittest tools/packs/test_knownlines.py
import base64, gzip, json, sys, tempfile, unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import common as c
import knownlines as k


class KnownLinesTests(unittest.TestCase):
    def test_forms_split_cards_sentences_and_language_note(self):
        forms = k.forms("~sl:0:2.10~That's the motel. Nobody saw anything.~sl:0.50~~rp~We never found the money.")
        self.assertIn("That's the motel. Nobody saw anything. We never found the money.", forms)
        self.assertIn("We never found the money.", forms)
        self.assertIn("Nobody saw anything.", forms)
        self.assertIn("Move your car.", k.forms("~t~In Spanish: Move your car."))
        self.assertIn("[grunts]", k.forms("~tone~[grunts] ~tone~"))

    def test_two_speaker_lines_become_separate_cards(self):
        forms = k.forms("Take it and go.~n~~m~Hey, wait a sec-")
        self.assertIn("Take it and go.", forms)
        self.assertIn("Hey, wait a sec-", forms)
        self.assertIn("Take it and go. Hey, wait a sec-", forms)

    def test_captions_are_also_stripped(self):
        forms = k.forms("~tone~[half laughs] ~tone~Dre, you play too much.")
        self.assertIn("Dre, you play too much.", forms)
        self.assertIn("[half laughs] Dre, you play too much.", forms)

    def test_tv_news_tables_count_as_dialogue_but_item_lists_do_not(self):
        rows = [("story", "0900", "ui", t) for t in ["I'm Jerry Turner, for Weazel News.", "The many treasures shrouded",
                                                     "in the darkest depths of the ocean.", "and that's bound to make waves.",
                                                     "Hannah Garcia caught up with him."]]
        rows += [("story", "0616", "ui", t) for t in ["Corn Snake (Pristine)", "Spotted Wild Boar (Ruined)",
                                                      "Soot-Spotted Cottontail Rabbit (Good)", "Red Fox (Good)", "Gator (Ruined)"]]
        rows += [("core", "0100", "ui", t) for t in ["Displays the altimeter when flying.", "On: Turn indicators will display.",
                                                     "Off: Compass will never display.", "Shows a dot in the center.",
                                                     "The size of blips on the map."]]
        self.assertEqual(k.speech_tables(rows), {("story", "0900")})

    def test_social_posts_and_image_text_are_not_subtitles(self):
        self.assertEqual(k.forms("Grand opening #ViceCityEats~n~~n~~m~Image Text: GRAND OPENING"), [])
        self.assertEqual(k.forms("Follow @lucia for more"), [])
        self.assertEqual(k.forms("Look ~BLIP_EMOJI_STAR~"), [])

    def test_build_keeps_only_dialogue_and_writes_sorted_keys(self):
        rows = [("dialogue", "Okay."), ("ui", "NO PARKING"), ("dialogue", "Stay close. Backup is on the way.")]
        order, english, stats = k.build(rows)
        self.assertEqual(stats["dialogue"], 2)
        self.assertEqual(order, sorted(order))
        self.assertIn(int(c.key("Okay."), 16), order)
        self.assertNotIn(int(c.key("NO PARKING"), 16), order)
        with tempfile.TemporaryDirectory() as directory:
            out = Path(directory) / "test-known.json.gz"
            k.write(out, k.encode(order, english, "test-known", "Test", "unit"))
            obj = json.load(gzip.open(out))
        self.assertEqual((obj["kind"], obj["format"], obj["count"]), ("known", 1, len(order)))
        raw = base64.b64decode(obj["keys"])
        self.assertEqual([int.from_bytes(raw[i:i + 8], "little") for i in range(0, len(raw), 8)], order)

    def test_cli_refuses_ids_without_known_suffix(self):
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaises(SystemExit):
                k.main([str(Path(directory) / "dump.tsv"), str(Path(directory) / "gta-6.json.gz"), "--id", "gta-6"])


if __name__ == "__main__":
    unittest.main()
