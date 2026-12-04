// SPDX-License-Identifier: AGPL-3.0-only

@testable import CouchSubsCore
import XCTest

final class ButtonPromptTests: XCTestCase {
    func testControllerHintsAreRecognized() {
        for line in ["R2 Swing", "[R2] Swing", "L1 + R1 Spartan Rage", "△ Pick up", "✕ Jump", "□ Light Attack",
                     "X Interact", "O Back", "Press ✕ to jump", "Hold R2 to aim", "Press X to continue", "OPTIONS Menu"] {
            XCTAssertTrue(ButtonPrompts.isPrompt(line), line)
        }
    }

    func testDialogueIsKept() {
        for line in ["Boy, hold still.", "Press on, we're almost there.", "X marks the spot.", "Take the R2 exit, then left.",
                     "Kratos: We go now.", "O brother, where art thou?", "Use your head, boy.", "Hold on!"] {
            XCTAssertFalse(ButtonPrompts.isPrompt(line), line)
        }
    }

    /// GTA 6: tuş simgesi okunmamış ya da harf/simge kalıntısına dönüşmüş ipuçları (havuzdaki gerçek satırlar).
    func testPromptsWithUnreadIconsAreRecognized() {
        for line in ["Press to threaten the teller", "Press  to open the map", "Use to select your binoculars",
                     "Hold to open your loadout", "Press @ to open the map", "Press D to greet Joey",
                     "Hold I LI to open your loadout", "Press RE to go back to your weapons and equipment",
                     "Press (9 0 to stop focusing", "Release 2 and R2 to breathe out", "Hold + to look at Joey",
                     "Press [RB] to take cover", "Use ⓁⓇ to steer the boat", "Hold △ to enter", "Press © to call Lucia",
                     "PRESS to VAULT over obstacles", "Press to heal.", "Release Li To Use", "Use i to follow Dutch",
                     "0 0 00 0 Press • to open the index"] {
            XCTAssertTrue(ButtonPrompts.isPrompt(line), line)
        }
        for line in ["Press the button, Jason!", "Hold on to something.", "HOLD ON TO IT", "Use it to open the door.",
                     "Hold up, Floyd. I'm coming down there.", "Use a rope to climb down.", "Hold to your course, men.",
                     "Jason: Press to the left", "Use me to get inside.", "\"Press to the wall,\" he said",
                     "Hold to it", "Hold on, Momma Bear!", "Press on, we're almost there."] {
            XCTAssertFalse(ButtonPrompts.isPrompt(line), line)
        }
    }

    func testReadingDropsPromptLinesAndKeepsTheirBoxesOut() {
        let reading = Reading(lines: [
            TextLine("We should keep moving.", box: TextBox(left: 0.2, top: 0.6, right: 0.8, bottom: 0.7)),
            TextLine("R2 Swing", box: TextBox(left: 0.85, top: 0.9, right: 0.98, bottom: 0.95)),
        ]).withoutButtonPrompts()
        XCTAssertEqual(reading.text, "We should keep moving.")
        XCTAssertEqual(reading.box, TextBox(left: 0.2, top: 0.6, right: 0.8, bottom: 0.7))
    }

    func testBoxesArePlacedInTheFrame() {
        let area = TextBox(left: 0.1, top: 0.6, right: 0.9, bottom: 1.0)
        let box = TextBox(left: 0.25, top: 0.5, right: 0.75, bottom: 1.0).placed(in: area)
        XCTAssertEqual(box.left, 0.3, accuracy: 1e-9)
        XCTAssertEqual(box.top, 0.8, accuracy: 1e-9)
        XCTAssertEqual(box.right, 0.7, accuracy: 1e-9)
        XCTAssertEqual(box.bottom, 1.0, accuracy: 1e-9)
    }
}

final class SubtitleSegmenterTests: XCTestCase {
    private func pieces(_ text: String) -> [String] {
        SubtitleSegmenter.split(text).map { ($0.translate ? "+" : "=") + $0.text }
    }

    func testWrappedLinesBecomeOneSentence() {
        XCTAssertEqual(pieces("We should keep\nmoving, boy."), ["+We should keep moving, boy."])
    }

    /// Cümle sonundan sonra büyük harfle başlayan satır başka konuşanın cevabıdır, kendi satırında kalır (GitHub #1443, GTA 6).
    /// Üstteki adın ilk karede okunmadığı adsız blokta da (#1576 beta.121: "Oh, hell naw. I'm finna call Jordan's cousin." /
    /// "Who's that?"); küçük harfle süren sarma ve kısaltma birleşir. Windows ve Android aynı.
    func testReplyUnderNamedLineKeepsItsOwnRow() {
        XCTAssertEqual(pieces("Raul: Keep that in, okay?\nOkay."), ["=Raul: ", "+Keep that in, okay?", "=\n", "+Okay."])
        XCTAssertEqual(pieces("Karim: Yeah, he just got there.\n\"Okay.\""),
                       ["=Karim: ", "+Yeah, he just got there.", "=\n", "+\"Okay.\""])
        XCTAssertEqual(pieces("Jason: Get us to the freeway,\nwe gotta go!"), ["=Jason: ", "+Get us to the freeway, we gotta go!"])
        XCTAssertEqual(pieces("Jason: Ask Mr.\nSmith."), ["=Jason: ", "+Ask Mr. Smith."])
        XCTAssertEqual(pieces("It's getting crowded here.\nI'm gonna punch through."),
                       ["+It's getting crowded here.", "=\n", "+I'm gonna punch through."])
        XCTAssertEqual(pieces("Oh, hell naw. I'm finna call Jordan's cousin.\nWho's that?"),
                       ["+Oh, hell naw.", "= ", "+I'm finna call Jordan's cousin.", "=\n", "+Who's that?"])
        XCTAssertEqual(pieces("Man, y'all hoes trippin, bruh. Like,\nwhat the fuck y'all doin?"),
                       ["+Man, y'all hoes trippin, bruh.", "= ", "+Like, what the fuck y'all doin?"])
        XCTAssertEqual(pieces("Ask Mr.\nSmith."), ["+Ask Mr. Smith."])
        // Sözü kesilen konuşmanın altındaki cevap kendi satırında; tireyle bölünmüş sözcük birleşir (#1576 beta.121).
        XCTAssertEqual(pieces("Mia: Yeah, maybe we can-\nDon't fucking move!"),
                       ["=Mia: ", "+Yeah, maybe we can-", "=\n", "+Don't fucking move!"])
        XCTAssertEqual(pieces("Lucia: Why'd you go back to the fuckin' house?-\nBecause,"),
                       ["=Lucia: ", "+Why'd you go back to the fuckin' house?-", "=\n", "+Because,"])
        XCTAssertEqual(pieces("Shayna: Ugh, let's talk in the car before I get rein-fucking-\ncarcerated."),
                       ["=Shayna: ", "+Ugh, let's talk in the car before I get rein-fucking- carcerated."])
        // Tam cümlenin altında küçük harfle süren satır aynı anda konuşan öteki kişinindir (#1576 beta.121); üç nokta ve
        // noktalı kısaltmadan sonra sarma birleşir.
        XCTAssertEqual(pieces("Andy: Please tell me you have a Manifestick.\npower, to live their best lives."),
                       ["=Andy: ", "+Please tell me you have a Manifestick.", "=\n", "+power, to live their best lives."])
        XCTAssertEqual(pieces("Lucia: Wait...\nwhat?"), ["=Lucia: ", "+Wait... what?"])
        XCTAssertEqual(pieces("Meet me at 5 p.m.\ntonight."), ["+Meet me at 5 p.m. tonight."])
    }

    func testSpeakerLabelsAreNotTranslated() {
        XCTAssertEqual(pieces("ATREUS: Father, look!"), ["=ATREUS: ", "+Father, look!"])
        XCTAssertEqual(pieces("Kratos: Stay close.\nMimir: Aye, brother."),
                       ["=Kratos: ", "+Stay close.", "=\n", "=Mimir: ", "+Aye, brother."])
        XCTAssertEqual(pieces("Old Man: Who goes there?"), ["=Old Man: ", "+Who goes there?"])
    }

    /// Windows'taki MarianTranslatorTests.SpeakerNamesAreNotTranslated ile aynı örnekler: çevirmene giden yalnız cümledir.
    func testSpeakerNamesAreNotSentToTheTranslator() {
        let cases = [
            ("ATREUS: Father!", ["Father!"]),
            ("OLD MAN: Who goes there?", ["Who goes there?"]),
            ("Mimir Head: Brother, wait.", ["Brother, wait."]),
            ("Note: Press X.", ["Note: Press X."]),
        ]
        for (text, sent) in cases {
            XCTAssertEqual(SubtitleSegmenter.split(text).filter(\.translate).map(\.text), sent, text)
        }
        let names = SpeakerNames()
        names.learn(from: SubtitleSegmenter.split("OLD MAN: Hello."))
        XCTAssertEqual(SubtitleSegmenter.normalizeCase("RUN, OLD MAN!", names: names.all), "Run, Old Man!")
    }

    func testGameHeadingsAreTranslated() {
        XCTAssertEqual(pieces("Objective: Find the gate."), ["+Objective: Find the gate."])
    }

    func testSentencesAreSplitButAbbreviationsAreNot() {
        XCTAssertEqual(pieces("Boy! What is that? Ask Mr. Smith."), ["+Boy!", "= ", "+What is that?", "= ", "+Ask Mr. Smith."])
        XCTAssertEqual(pieces("Wait... what was that?"), ["+Wait... what was that?"])
    }

    func testDialogueDashesStay() {
        XCTAssertEqual(pieces("- Run!\n- Where?"), ["=- ", "+Run!", "=\n", "=- ", "+Where?"])
    }

    func testAllCapsSentenceIsNormalizedKeepingNames() {
        XCTAssertEqual(SubtitleSegmenter.normalizeCase("THE GATE WILL NOT HOLD, ATREUS. I KNOW."),
                       "The gate will not hold, atreus. I know.")
        XCTAssertEqual(SubtitleSegmenter.normalizeCase("THE GATE WILL NOT HOLD, ATREUS.", names: ["ATREUS"]),
                       "The gate will not hold, Atreus.")
        XCTAssertEqual(SubtitleSegmenter.normalizeCase("BOY!"), "BOY!")
        XCTAssertEqual(SubtitleSegmenter.normalizeCase("Already fine."), "Already fine.")
    }

    func testNamesAreLearnedFromLabels() {
        let names = SpeakerNames()
        names.learn(from: SubtitleSegmenter.split("OLD MAN: Hello.\nFreya: Hi."))
        XCTAssertEqual(names.all, ["OLD", "MAN", "Freya"])
        // Görev ve tür sözcükleri korunmaz; tümü büyük harfli ad cümle düzeninde beklenir (#287).
        XCTAssertEqual(names.protected, ["Freya"])
        names.learn(from: SubtitleSegmenter.split("CAPTAIN PRICE: Go.\nGhost: Yes.\nRADIO: Copy."))
        XCTAssertEqual(names.protected, ["Freya", "Price", "Ghost"])
        XCTAssertEqual(SpeakerNames.occurring(names.protected, in: "Ghost, ghostly ghost. Price!", exact: true), ["Ghost", "Price"])
        XCTAssertEqual(SpeakerNames.occurring(["Ghost"], in: "a ghostly ghost", exact: true), [])
    }

    /// #1677 (beta.122, GTA 6): renkli ad "It:" okununca "It" ad sanılıp her cümlede DeepL'e çevrilmeden gidiyordu
    /// ("It's fine." → "It iyi."). Zamir ve sık sözcük ad olmaz; önbellekte kalan o çeviriler yeniden çevrilir.
    /// Windows: GlossaryTests, Android: SpeakerNameGuardTest.
    func testPronounLabelIsNotKeptAndItsCachedTranslationIsRetranslated() {
        let names = SpeakerNames()
        names.learn(name: "It")
        names.learn(name: "This")
        names.learn(name: "Raul")
        XCTAssertEqual(names.protected, ["Raul"])

        XCTAssertTrue(SpeakerNames.leaksKeptWord(key: "It's fine, flesh wound.", translation: "It iyi, sadece sıyrık."))
        XCTAssertTrue(SpeakerNames.leaksKeptWord(key: "abc\u{1F}It takes a little getting used to, I know.",
                                                 translation: "It biraz alışmak gerektiriyor, biliyorum."))
        XCTAssertFalse(SpeakerNames.leaksKeptWord(key: "It's fine, flesh wound.", translation: "İyiyim, sadece sıyrık."))
        // Etiket ve aslıyla aynı kalan çeviri sayılmaz; "Her" Türkçede sözcüktür.
        XCTAssertFalse(SpeakerNames.leaksKeptWord(key: "It: Oh, fuck.", translation: "It: Siktir."))
        XCTAssertFalse(SpeakerNames.leaksKeptWord(key: "It", translation: "It"))
        XCTAssertFalse(SpeakerNames.leaksKeptWord(key: "Her car is here.", translation: "Her şey yolunda."))

        let cache = TranslationCache()
        cache.store("It iyi, sadece sıyrık.", for: "It's fine, flesh wound.")
        cache.store("Raul: Git!", for: "Raul: Go!")
        XCTAssertNil(cache.value(for: "It's fine, flesh wound."))
        XCTAssertEqual(cache.value(for: "Raul: Go!"), "Raul: Git!")
    }
}
