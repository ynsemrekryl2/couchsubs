// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Addaki harf ("Andrés:") ya da tek başıboş harf ("Y 'know") yüzünden bozuk sayılan okunur satır, bekleme sırasında
 * yerine başka satır gelince ya da bölge boşalınca atılmaz; gerçek OCR çöpü atılır (#1735 g1335; Windows:
 * MisreadKeepTests, Mac: RereadsTests.testReadableMisreadIsNotDiscarded).
 */
class RereadsDiscardTest {
    @Test fun readableMisreadIsNotDiscarded() {
        // Addaki aksan artık iz değil, ad da denetlenmiyor (#1735 g1033): satır bekletilmez.
        assertFalse(Rereads.looksMisread("Andrés: Listen man, I don't wanna play that card,"))
        val kept = "I: Y 'know, officer, c'mon-\nUh, ma'am, please back up."
        assertTrue(kept, Rereads.looksMisread(kept))
        assertFalse(kept, Rereads.discards(kept))
        for (garbage in listOf("Dre'Quan: Alight, a)ght,", "Gét dovvn!", "Gb tb f.he.", "Y u ave to ask?", "IYie«t.", "ooe 41d")) {
            assertTrue(garbage, Rereads.discards(garbage))
        }
        assertFalse(Rereads.discards("Hold the gate"))
    }

    /** Adı atılmış temiz kısa replik üç sözcük şartına takılmaz; çöp kısa okuma takılır (#1735 g1033). */
    @Test fun shortCleanReply() {
        assertTrue(Rereads.shortReply("Okay."))
        assertTrue(Rereads.shortReply(PackFuzzy.withoutNames("César: What?")))
        assertFalse(Rereads.shortReply("Gb tb"))
        assertFalse(Rereads.shortReply("Gét?"))
    }
}
