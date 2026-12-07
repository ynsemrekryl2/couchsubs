// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Oyuna göre hazır ek alanlar: Windows ve Mac/iPhone ile aynı tablo ve kurallar. */
class GameAreaPresetsTest {
    private val ids = listOf(GameAreaPresets.HELP_ID, GameAreaPresets.PHONE_ID)

    @Test
    fun tableIsFoundByGameName() {
        assertEquals(ids, GameAreaPresets.areas("Grand Theft Auto VI").map { it.id })
        assertEquals(ids, GameAreaPresets.areas("GTA 6").map { it.id })
        assertEquals(CropRegion(top = 0.02, bottom = 0.28, left = 0.01, right = 0.36), GameAreaPresets.areas("GTA 6")[0].region)
        assertEquals(CropRegion(top = 0.45, bottom = 0.98, left = 0.72, right = 0.99), GameAreaPresets.areas("GTA 6")[1].region)
        assertTrue(GameAreaPresets.areas("Red Dead Redemption 2").isEmpty())
        assertTrue(GameAreaPresets.areas(null).isEmpty())
    }

    private fun active(
        enabled: Boolean = true, game: String? = "GTA 6", preset: AreaPreset = AreaPreset.BOTTOM,
        user: List<ExtraArea> = emptyList(), profile: Boolean = false, phone: Boolean = false,
    ) = GameAreaPresets.active(enabled, game, preset, user, profile, phone).map { it.id }

    @Test
    fun presetsApplyOnlyWithoutTheUsersOwnAreas() {
        assertEquals(ids, active())
        assertEquals(emptyList<String>(), active(user = listOf(ExtraArea(name = "Görev", region = ExtraAreaPreset.QUEST.region))))
        // Kapalı tutulan kendi alanı hazır alanları engellemez.
        assertEquals(ids, active(user = listOf(ExtraArea(name = "Görev", region = ExtraAreaPreset.QUEST.region, enabled = false))))
        assertEquals(emptyList<String>(), active(enabled = false))
        assertEquals(emptyList<String>(), active(preset = AreaPreset.FULL))
        assertEquals(emptyList<String>(), active(profile = true))
        assertEquals(listOf(GameAreaPresets.HELP_ID), active(phone = true))
        // Oyun değişince kalkar.
        assertEquals(emptyList<String>(), active(game = "Red Dead Redemption 2"))
        assertEquals(emptyList<String>(), active(game = null))
    }
    /**
     * Gerçek GTA 6 karelerinde sağ alttaki mesaj kartının yeri (günlükteki "bildirim kartı" satırları: #1717 Windows/Xbox,
     * CS-6KK497 Mac/PS5). Kart mesaj alanının içinde kalır; kenar bildirimi alanı hazır alana yol verir, kart tek yerde okunur.
     */
    @Test
    fun messageCardFromRealFramesIsInsideTheMessagesArea() {
        val presets = GameAreaPresets.areas("GTA 6")
        val messages = presets[1].region
        val cards = listOf(
            listOf(0.79, 0.80, 0.98, 0.92), listOf(0.78, 0.80, 0.98, 0.97), listOf(0.78, 0.83, 0.98, 0.97),
            listOf(0.78, 0.83, 0.98, 0.95), listOf(0.79, 0.86, 0.98, 0.97), listOf(0.79, 0.80, 0.98, 0.94),
        )
        for ((left, top, right, bottom) in cards) {
            assertTrue("$left-$right x $top-$bottom",
                left >= messages.left && right <= messages.right && top >= messages.top && bottom <= messages.bottom)
            val notice = ExtraArea(ScreenNotices.ID_PREFIX + "1", "Notice",
                CropRegion(top = top, bottom = bottom, left = left, right = right), auto = true)
            assertEquals(ids, RegionWatcher.yieldingPresets(presets + notice).map { it.id })
        }
    }

    /**
     * CS-6KK497: kullanıcının kendi "Telefon" alanı mesaj kartını içeriyorsa kenar bildirimi alanı okunmaz (aynı kart iki
     * yolda çevrilip aynı yere iki ikiz kutu çiziliyordu); kendi alanın dışındaki bildirim okunur.
     */
    @Test
    fun noticeInsideOwnAreaIsLeftToTheOwnArea() {
        val own = ExtraArea("own-1", "Telefon", CropRegion(top = 0.40, bottom = 1.0, left = 0.70, right = 1.0))
        val card = ExtraArea(ScreenNotices.ID_PREFIX + "2", "Notice", CropRegion(top = 0.80, bottom = 0.97, left = 0.78, right = 0.98), auto = true)
        val left = ExtraArea(ScreenNotices.ID_PREFIX + "3", "Notice", CropRegion(top = 0.30, bottom = 0.40, left = 0.02, right = 0.25), auto = true)
        val screen = ExtraArea("auto-4", "Screen text", CropRegion(top = 0.85, bottom = 0.95, left = 0.80, right = 0.95), auto = true)
        assertEquals(listOf("own-1", left.id, "auto-4"), RegionWatcher.yieldingPresets(listOf(own, card, left, screen)).map { it.id })
        assertEquals(listOf(card.id, left.id), RegionWatcher.yieldingPresets(listOf(card, left)).map { it.id })
    }

    /**
     * #1717 (beta.124 günlüğü CS-T5EBG4, Windows/Xbox): sağ alttaki mesaj kartı mesaj alanının içinde; mesaj alanı o sırada
     * ona taşan başka bir otomatik alana yol verince kenar bildirimi alanı da hazır alana yol verip kartı kimse okumuyordu.
     */
    @Test
    fun noticeIsReadWhenTheMessagesAreaYields() {
        val presets = GameAreaPresets.areas("GTA 6")
        val card = ExtraArea("auto-1", "Screen text", CropRegion(top = 0.39, bottom = 0.64, left = 0.47, right = 0.81), auto = true)
        val notice = ExtraArea(ScreenNotices.ID_PREFIX + "1", "Notice", CropRegion(top = 0.86, bottom = 0.97, left = 0.80, right = 0.98), auto = true)
        assertEquals(listOf("preset-help", "auto-1", notice.id), RegionWatcher.yieldingPresets(presets + listOf(card, notice)).map { it.id })
        assertEquals(listOf("preset-help", "preset-phone"), RegionWatcher.yieldingPresets(presets + listOf(notice)).map { it.id })
    }

    /** #1717 (CS-T5EBG4): harita ekrandayken sağ alttaki tuş çubuğu mesaj alanında değil, otomatik alanda okunur. */
    @Test
    fun mapButtonBarStaysInItsAutoAreaWhileTheMapIsOpen() {
        val presets = GameAreaPresets.areas("GTA 6")
        val bar = ExtraArea("auto-2", "Screen text", CropRegion(top = 0.69, bottom = 1.0, left = 0.84, right = 1.0), auto = true)
        assertEquals(listOf("preset-help", "preset-phone"), RegionWatcher.yieldingPresets(presets + listOf(bar)).map { it.id })
        assertEquals(listOf("preset-help", "auto-2"), RegionWatcher.yieldingPresets(presets + listOf(bar), map = true).map { it.id })
    }
}
