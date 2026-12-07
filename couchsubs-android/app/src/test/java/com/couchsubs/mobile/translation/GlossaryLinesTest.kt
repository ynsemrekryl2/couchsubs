// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.translation

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/**
 * #1713: sözlüğün tam satır karşılıkları (`lines`: "BONFIRE LIT" → "KAMP ATEŞİ YAKILDI") ücretsiz çeviri gibi DeepL'de ve
 * yapay zekâda (Gemini, Claude, OpenAI, DeepSeek) da kullanılır; satır hizmete gitmez. Mac/iPhone (GlossaryLinesTests) ve
 * Windows (DeepLTranslatorTests/AiTranslatorTests.GlossaryLines…) aynı.
 */
class GlossaryLinesTest {
    private val builtIn: Glossary = Glossary.parse(File(System.getProperty("couchsubs.glossary")!!).readText(Charsets.UTF_8))

    /** İstek gövdelerini saklar; DeepL'e "[tr] cümle" diye yanıt verir, yapay zekâ isteklerini hatayla bitirir. */
    private class Recording : Http {
        val bodies = mutableListOf<String>()
        override fun send(method: String, url: String, headers: Map<String, String>, body: String?, timeoutMs: Int): Pair<Int, String> {
            bodies += body.orEmpty()
            if (!url.contains("deepl")) throw IOException("bağlanılamadı")
            val texts = JSONObject(body.orEmpty()).getJSONArray("text")
            val list = (0 until texts.length()).joinToString(",") { JSONObject().put("text", "[tr] " + texts.getString(it)).toString() }
            return 200 to "{\"translations\":[$list]}"
        }
    }

    @Test fun wholeLineUsesTheFreeEngineFormat() {
        assertEquals("KAMP ATEŞİ YAKILDI", GlossaryLines.whole("BONFIRE LIT", builtIn))
        assertEquals("ANDRE: Şarjör değiştiriyorum!", GlossaryLines.whole("ANDRE: Reloading!", builtIn))
        assertNull(GlossaryLines.whole("Reloading! Stay close.", builtIn))
        assertNull(GlossaryLines.whole("Open the door.", builtIn))
        assertNull(GlossaryLines.whole("", builtIn))
    }

    @Test fun deepLDoesNotSendGlossaryLines() {
        val http = Recording()
        val cache = TranslationCache()
        // Önbellekte duran eski DeepL çevirisi de kullanılmaz.
        cache.store("BONFIRE LIT", "ŞENLİK ATEŞİ YAKILDI")
        cache.store(DeepLMarkup.cacheKey("BONFIRE LIT", builtIn), "ŞENLİK ATEŞİ YAKILDI")
        val translator = DeepLTranslator("abc:fx", { "yerel: $it" }, http, cache, glossary = builtIn)
        assertEquals("KAMP ATEŞİ YAKILDI", translator.translate("BONFIRE LIT"))
        assertEquals("ANDRE: Şarjör değiştiriyorum!", translator.translate("ANDRE: Reloading!"))
        assertTrue(http.bodies.isEmpty())

        // Karışık satırda yalnız karşılığı olmayan cümle gider; satır bütünüyle önbelleğe yazılmaz.
        assertEquals("Şarjör değiştiriyorum! [tr] Stay close.", translator.translate("Reloading! Stay close."))
        assertEquals(1, http.bodies.size)
        val sent = JSONObject(http.bodies[0]).getJSONArray("text")
        assertEquals(listOf("Stay close."), (0 until sent.length()).map { sent.getString(it) })
        assertEquals("Şarjör değiştiriyorum! [tr] Stay close.", translator.translate("Reloading! Stay close."))
        assertEquals(1, http.bodies.size)
    }

    @Test fun aiServicesDoNotSendGlossaryLines() {
        for (provider in listOf(AiProvider.GEMINI, AiProvider.CLAUDE, AiProvider.OPENAI, AiProvider.DEEPSEEK)) {
            val http = Recording()
            val translator = AiTranslator(provider, "sk-SECRET-123", AiModel("model-x", "Hızlı"), { "yerel: $it" }, http,
                budget = RequestBudget(1000), glossary = builtIn)
            assertEquals(provider.id, "KAMP ATEŞİ YAKILDI", translator.translate("BONFIRE LIT"))
            assertEquals(provider.id, "ANDRE: Şarjör değiştiriyorum!", translator.translate("ANDRE: Reloading!"))
            assertEquals(provider.id, "KAMP ATEŞİ YAKILDI", translator.cachedTranslation("BONFIRE LIT"))
            assertTrue(provider.id, http.bodies.isEmpty())

            // Ekran çevirisi: yalnız karşılığı olmayan yazı istenir (hizmet hata verir, yedek çevirir).
            assertEquals(provider.id, listOf("KAMP ATEŞİ YAKILDI", "yerel: Open the door."),
                translator.translateAll(listOf("BONFIRE LIT", "Open the door.")))
            assertFalse(provider.id, http.bodies.isEmpty())
            assertTrue(provider.id, http.bodies.all { it.contains("Open the door.") })
            assertFalse(provider.id, http.bodies.any { it.contains("BONFIRE") })
        }
    }
}
