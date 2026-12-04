// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Kalıcı çeviri önbelleği: okunamayan dosya sonrası yeniden deneme ve bellek birleştirme (Windows ve Mac ile aynı). */
class TranslationCacheTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun cacheFile(): File = TranslationCache.file(temp.root, "deepl", "en", "tr")

    @Test
    fun unreadableFileIsRetriedAfterTheLockIsGone() {
        val file = cacheFile()
        // Aynı yolda geçici klasör varken file.exists() true döner ama readLines() IOException atar.
        file.mkdirs()
        val cache = TranslationCache(file)
        assertNull(cache.get("Run!"))

        file.delete()
        file.writeText("[\"Run!\",\"Koş!\"]\n", Charsets.UTF_8)
        assertEquals("Koş!", cache.get("Run!"))
    }

    @Test
    fun entriesStoredWhileUnreadableSurviveReloadAndPersist() {
        val file = cacheFile()
        file.mkdirs()
        val cache = TranslationCache(file)
        cache.store("Run!", "Yeni")
        cache.store("Jump!", "Zıpla!")

        file.delete()
        file.writeText("[\"Run!\",\"Eski\"]\n[\"Stay!\",\"Kal!\"]\n", Charsets.UTF_8)

        assertEquals("Kal!", cache.get("Stay!"))
        assertEquals("Yeni", cache.get("Run!"))
        assertEquals("Zıpla!", cache.get("Jump!"))

        val reloaded = TranslationCache(file)
        assertEquals("Kal!", reloaded.get("Stay!"))
        assertEquals("Yeni", reloaded.get("Run!"))
        assertEquals("Zıpla!", reloaded.get("Jump!"))
    }

    /**
     * #1677 (beta.122, GTA 6): "It" ad sanılıp çevirmeden bırakılan kayıtlar önbellekte kaldı; yeniden çevrilir
     * (Windows: GlossaryTests, Mac/iPhone: SubtitleTextTests).
     */
    @Test
    fun pronounKeptByOldNameGuardIsRetranslated() {
        val names = SpeakerNameGuard()
        names.learn("It")
        names.learn("This")
        names.learn("Raul")
        assertEquals(setOf("Raul"), names.protected)

        assertEquals(true, SpeakerNameGuard.leaksKeptWord("It's fine, flesh wound.", "It iyi, sadece sıyrık."))
        assertEquals(true, SpeakerNameGuard.leaksKeptWord("abc\u001FIt takes a little getting used to, I know.", "It biraz alışmak gerektiriyor, biliyorum."))
        assertEquals(false, SpeakerNameGuard.leaksKeptWord("It's fine, flesh wound.", "İyiyim, sadece sıyrık."))
        // Etiket ve aslıyla aynı kalan çeviri sayılmaz; "Her" Türkçede sözcüktür.
        assertEquals(false, SpeakerNameGuard.leaksKeptWord("It: Oh, fuck.", "It: Siktir."))
        assertEquals(false, SpeakerNameGuard.leaksKeptWord("It", "It"))
        assertEquals(false, SpeakerNameGuard.leaksKeptWord("Her car is here.", "Her şey yolunda."))

        val cache = TranslationCache(cacheFile())
        cache.store("It's fine, flesh wound.", "It iyi, sadece sıyrık.")
        cache.store("Raul: Go!", "Raul: Git!")
        assertNull(cache.get("It's fine, flesh wound."))
        assertEquals("Raul: Git!", cache.get("Raul: Go!"))
    }
}
