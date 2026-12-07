// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Telefon düzeni ve liste kartı bölünmesi tanı satırları (#1654, CS-X8XTQS): TV'ye giden düzenin rolleri, liste kartı sayısı
 * ve avatarın gönderilip atlandığı; kişi adının ardından önizleme gelmeyince araya giren satırın rolü ve ilk 20 karakteri;
 * otomatik ekran yazısının alan sayısı. Mac/iPhone (PhoneCardLogTests.swift) ve Windows (PhoneCardLogTests.cs) aynı metin.
 */
class PhoneCardLogTest {
    private fun item(source: String, role: ScreenPhoneCard.Role, top: Double, unchanged: Boolean = false,
                     translation: String = source, row: ScreenPhoneCard.ListRow? = null) =
        ScreenTranslation.Item(source, translation, TextBox(0.8, 0.2 + top * 0.6, 0.9, 0.22 + top * 0.6), 0.018,
            unchanged = unchanged, phone = ScreenPhoneCard.Placement(role, TextBox(0.3, top, 0.9, top + 0.03)), listRow = row)

    @Test
    fun contactFollowedByAnotherRowIsASplit() {
        val items = listOf(
            item("Joey", ScreenPhoneCard.Role.CONTACT, 0.20, unchanged = true),
            item("Hey this is Joey", ScreenPhoneCard.Role.PREVIEW, 0.24, translation = "Selam, ben Joey"),
            item("Shirley", ScreenPhoneCard.Role.CONTACT, 0.40, unchanged = true),
            item("Where are you right now honey?", ScreenPhoneCard.Role.INCOMING, 0.44, translation = "Neredesin tatlım?"),
            item("Cal", ScreenPhoneCard.Role.CONTACT, 0.70, unchanged = true),
        )
        val splits = ScreenPhoneCard.contactSplits(items)
        assertEquals(2, splits.size)
        assertEquals(
            "telefon liste kartı bölündü: \"Shirley\" adının ardından önizleme gelmedi (araya giren: incoming " +
                "\"Where are you right…\"), ayrı kart",
            PhoneCardLog.splitLine(splits[0]))
        assertEquals("telefon liste kartı bölündü: \"Cal\" adının ardından önizleme gelmedi (araya giren yok: liste sonu), ayrı kart",
            PhoneCardLog.splitLine(splits[1]))
        // Aynı bölünme 60 sn içinde yinelenmez.
        val log = PhoneCardLog()
        assertEquals(2, log.splits(splits, 1_000).size)
        assertTrue(log.splits(splits, 30_000).isEmpty())
        assertEquals(2, log.splits(splits, 61_000).size)
    }

    @Test
    fun noSplitWhenEveryContactHasItsPreviewOrNothingIsTranslated() {
        val paired = listOf(
            item("Joey", ScreenPhoneCard.Role.CONTACT, 0.20, unchanged = true),
            item("Hey", ScreenPhoneCard.Role.PREVIEW, 0.24, translation = "Selam"),
        )
        assertTrue(ScreenPhoneCard.contactSplits(paired).isEmpty())
        // Telefonda çevrilmiş öğe yoksa layout kart kurmaz; bölünme de yazılmaz.
        assertTrue(ScreenPhoneCard.contactSplits(listOf(item("Joey", ScreenPhoneCard.Role.CONTACT, 0.2, unchanged = true))).isEmpty())
    }

    @Test
    fun layoutLineCountsRolesListCardsAndAvatars() {
        val good = ScreenPhoneCard.ListRow("Joey", "Selam", avatar = PNG)
        val broken = ScreenPhoneCard.ListRow("Shirley", "Neredesin", avatar = "data:image/png;base64,AA")
        val none = ScreenPhoneCard.ListRow("Cal", "Tamam")
        val shown = listOf(
            ScreenTranslation.Item("", "", TextBox(0.5, 0.1, 0.7, 0.9), 0.02, panel = ScreenPhoneCard.PanelPart.CARD),
            item("Joey", ScreenPhoneCard.Role.CONTACT, 0.2, row = good, translation = "Joey\nSelam"),
            item("Shirley", ScreenPhoneCard.Role.CONTACT, 0.4, row = broken, translation = "Shirley\nNeredesin"),
            item("Cal", ScreenPhoneCard.Role.CONTACT, 0.6, row = none, translation = "Cal\nTamam"),
            item("Messages", ScreenPhoneCard.Role.HEADING, 0.05, translation = "Mesajlar"),
        )
        assertEquals("telefon düzeni (Yanda Panel): 4 öğe [contact 3, heading 1]; liste kartı 3: avatar 1 gönderildi, " +
            "1 atlandı (eksik PNG), 1 yok", PhoneCardLog.layoutLine(shown, panel = true))
        assertEquals("telefon düzeni (Balonların Üstünde): 1 öğe [incoming 1]; liste kartı yok",
            PhoneCardLog.layoutLine(listOf(item("Hi", ScreenPhoneCard.Role.INCOMING, 0.3, translation = "Selam")), panel = false))
        assertEquals("telefon düzeni (Yanda Panel): boş, telefonun kutusu kaldırıldı", PhoneCardLog.layoutLine(emptyList(), true))

        // Özet değişince, en çok 5 sn'de bir; aynı özet yinelenmez.
        val log = PhoneCardLog()
        assertEquals(PhoneCardLog.layoutLine(shown, true), log.layout(shown, true, 0))
        assertNull(log.layout(shown, true, 10_000))
        assertNull(log.layout(emptyList(), true, 2_000))
        assertEquals("telefon düzeni (Yanda Panel): boş, telefonun kutusu kaldırıldı", log.layout(emptyList(), true, 6_000))
    }

    @Test
    fun autoAreaCountIsWrittenWhenItChangesAtMostEveryFiveSeconds() {
        val log = AutoAreaLog()
        assertNull("açılıştaki 0 alan yazılmaz", log.line(0, menu = false, map = false, now = 0))
        assertEquals("otomatik ekran yazısı: 2 alan", log.line(2, false, false, 100))
        assertNull(log.line(2, false, false, 200))
        assertNull("5 sn dolmadı", log.line(3, true, false, 1_000))
        assertEquals("otomatik ekran yazısı: 3 alan, menü, harita düzeni", log.line(3, true, true, 5_200))
        assertEquals("otomatik ekran yazısı: 0 alan", log.line(0, false, false, 11_000))
    }

    private companion object {
        const val PNG = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAQAAAAECAIAAAAmkwkpAAAAEElEQVR4nGM4YaMBRwzEcQDxwxLBXOwG1wAAAABJRU5ErkJggg=="
    }
    private fun read(text: String, role: ScreenPhoneCard.Role, top: Double, bottom: Double) =
        ScreenTranslation.Group(listOf(text), TextBox(0.6, 0.2 + top * 0.6, 0.8, 0.2 + bottom * 0.6), 0.02,
            phone = ScreenPhoneCard.Placement(role, TextBox(0.1, top, 0.9, bottom)))

    private fun line(text: String, top: Double, bottom: Double) =
        TextLine(text, TextBox(0.6, 0.2 + top * 0.6, 0.8, 0.2 + bottom * 0.6), phoneBox = TextBox(0.1, top, 0.9, bottom))

    /**
     * X @ErgencMehdi (CS-Q4QVHN, Windows beta.123): "en alttaki mesajı çevirmiyor"; özet satırında alttaki balonun yalnız ilk
     * dört sözcüğü vardı. Satır artık en alttaki grubun tam metnini, türünü, alt kenarını ve altında gruba girmeyen satırları
     * verir (Mac/iPhone ve Windows aynı metin).
     */
    @Test
    fun rowsLineTellsTheBottomGroupAndLinesBelowIt() {
        val groups = listOf(
            read("Lucia", ScreenPhoneCard.Role.HEADER, 0.05, 0.09),
            read("You looked super calm meditating, you should get centered more often.", ScreenPhoneCard.Role.INCOMING, 0.40, 0.55),
            read("Sure, I'll give them a try to look deep within myself and find out I'm an asshole.", ScreenPhoneCard.Role.OUTGOING, 0.70, 0.99),
        )
        assertEquals(" || en alttaki: bubble \"Sure, I'll give them a try to look deep within myself and find out I'm an asshole.\" " +
            "(alt 0.99, telefon ekranının alt kenarında); altında gruba girmeyen 2 satır: \"Typing...\" / \"state of Leonida?\" ekranın dışında",
            PhoneRowsLog.bottomRead(groups, listOf(line("Lucia", 0.05, 0.09), line("an asshole.", 0.95, 0.99), line("Typing...", 0.99, 1.01),
                line("state of Leonida?", 1.0, 1.04), line("…", 1.0, 1.02))))
        assertEquals(" || en alttaki: header \"Lucia\" (alt 0.09)", PhoneRowsLog.bottomRead(listOf(groups[0]), null))
        assertEquals("", PhoneRowsLog.bottomRead(listOf(ScreenTranslation.Group(listOf("x"), TextBox(0.0, 0.0, 1.0, 1.0), 0.02)), null))

        // Alttaki balonun okunuşu değişince (ilk dört sözcük aynı olsa da) yeni satır yazılır; 5 sn sınırı sürer.
        val log = PhoneRowsLog()
        assertTrue(log.line(groups, 0) != null)
        val cut = listOf(groups[0], groups[1], read("Sure, I'll give them", ScreenPhoneCard.Role.OUTGOING, 0.70, 0.75))
        assertNull(log.line(cut, 2_000))
        assertTrue(log.line(cut, 6_000)!!.endsWith("en alttaki: bubble \"Sure, I'll give them\" (alt 0.75)"))
    }

    /**
     * Kısmi gönderi (çevirisi bekleyen balon var) "kısmi" etiketli; ondan sonraki ilk tam gönderi 5 sn sınırına ve yinelenme
     * kuralına bakılmadan "kısmi gönderiden sonra" diye yazılır; satır en alttaki öğenin rolünü ve özgün metnini verir.
     */
    @Test
    fun layoutAfterPartialSendIsAlwaysWrittenWithTheBottomItem() {
        val top = item("Hey! Get this, Kat and Mattia are throwing a party", ScreenPhoneCard.Role.MESSAGE, 0.30, translation = "Hey! Kat ve Mattia parti veriyor")
        val bottom = item("Sure, I'll give them a try.", ScreenPhoneCard.Role.OPTION, 0.80, translation = "Tabii, bir deneyeyim.")
        val log = PhoneCardLog()
        assertEquals("telefon düzeni (Yanda Panel): 2 öğe [message 1, option 1]; liste kartı yok; en alttaki: option \"Sure, I'll give them a try.\"",
            log.layout(listOf(top, bottom), true, 0))
        assertEquals("telefon düzeni (Yanda Panel, kısmi): 1 öğe [message 1]; liste kartı yok; en alttaki: message " +
            "\"Hey! Get this, Kat and Mattia are throwing a party\"; çevirisi bekleyen 1 balon", log.layout(listOf(top), true, 6_000, pending = 1))
        assertEquals("telefon düzeni (Yanda Panel, kısmi gönderiden sonra): 2 öğe [message 1, option 1]; liste kartı yok; en alttaki: option " +
            "\"Sure, I'll give them a try.\"", log.layout(listOf(top, bottom), true, 6_500))
        assertNull(log.layout(listOf(top, bottom), true, 7_000))
        assertNull(log.layout(listOf(top), true, 8_000, pending = 1))
        assertTrue(log.layout(listOf(top, bottom), true, 8_200)!!.contains("kısmi gönderiden sonra"))
        assertEquals("telefon düzeni (Yanda Panel, kısmi): boş, telefonun kutusu kaldırıldı; çevirisi bekleyen 3 balon",
            PhoneCardLog.layoutText(emptyList(), true, 3, false))
    }
}
