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
        for (kept in listOf("Andrés: Listen man, I don't wanna play that card,",
            "I: Y 'know, officer, c'mon-\nUh, ma'am, please back up.")) {
            assertTrue(kept, Rereads.looksMisread(kept))
            assertFalse(kept, Rereads.discards(kept))
        }
        for (garbage in listOf("Dre'Quan: Alight, a)ght,", "Gét dovvn!", "Gb tb f.he.", "Y u ave to ask?", "IYie«t.", "ooe 41d")) {
            assertTrue(garbage, Rereads.discards(garbage))
        }
        assertFalse(Rereads.discards("Hold the gate"))
    }
}
