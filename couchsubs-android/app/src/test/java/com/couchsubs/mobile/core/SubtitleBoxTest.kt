// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

import java.util.Collections
import java.util.concurrent.Executors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "Üstünü örtsün" örtüsü yeni satırın çevirisini beklerken yanlardan İngilizce gösteriyordu (TCL Android TV katmanı, GTA 6:
 * iki kayıtta 420 yeni satırın 171'i eski örtünün dışında). Çeviriye giden yeni satırın kutusu çeviri beklenmeden TV'ye
 * gider (`subtitle-box`); aynı kutu ve ekrandaki satırın uzamış okuması gönderilmez. Mac/iPhone (SubtitleBoxTests.swift) ve
 * Windows (SubtitleBoxTests.cs) aynı.
 */
class SubtitleBoxTest {
    private val turkish = mapOf(
        "We have to move now." to "Hemen gitmeliyiz.",
        "I told you this was a bad idea, but you never listen to me." to "Bunun kötü fikir olduğunu söyledim ama beni hiç dinlemiyorsun.",
        "Keep your head down." to "Başını eğik tut.",
        "We have to move now, before the cops show up." to "Polis gelmeden hemen gitmeliyiz.",
    )

    private data class Event(val kind: String, val text: String?, val box: TextBox?)

    private class Sender : SubtitleSender {
        val events: MutableList<Event> = Collections.synchronizedList(mutableListOf())
        override fun sendSubtitle(text: String, durationMs: Int, box: TextBox?, replaces: Boolean) { events.add(Event("subtitle", text, box)) }
        override fun clear() {}
        override fun sendSubtitleBox(box: TextBox) { events.add(Event("box", null, box)) }
        val boxes get() = synchronized(events) { events.count { it.kind == "box" } }
    }

    /** Çeviri başladığı anda TV'ye kaç kutu gitmiş olduğunu not eder. */
    private inner class Translator(private val sender: Sender) : TextTranslator {
        val boxesAtStart: MutableMap<String, Int> = Collections.synchronizedMap(mutableMapOf())
        override fun translate(text: String): String {
            boxesAtStart[text] = sender.boxes
            return turkish[text] ?: "Çeviri yok"
        }
    }

    private fun line(text: String, width: Double, top: Double = 0.84) =
        Reading(listOf(TextLine(text, TextBox(0.5 - width / 2, top, 0.5 + width / 2, 0.88))))

    private fun run(frames: List<Reading>): Pair<Sender, Translator> {
        val executor = Executors.newSingleThreadExecutor { Thread(it, "test translate").apply { isDaemon = true } }
        try {
            var now = 0L
            val sender = Sender()
            val translator = Translator(sender)
            val pipeline = SubtitlePipeline(translator, sender, { now }, executor).apply { packWait = 0; cleanWait = 0 }
            val area = TextBox(0.0, 0.0, 1.0, 1.0)
            for (reading in frames) {
                pipeline.process(reading, area)
                executor.submit {}.get()
                now += 500
            }
            return sender to translator
        } finally {
            executor.shutdownNow()
        }
    }

    @Test fun newLineSendsItsBoxBeforeTheTranslation() {
        val short = "We have to move now."
        val wide = "I told you this was a bad idea, but you never listen to me."
        val (sender, translator) = run(List(4) { line(short, 0.3) } + List(4) { line(wide, 0.7) })
        val events = sender.events.toList()
        val subtitles = events.filter { it.kind == "subtitle" }
        assertEquals(listOf(turkish[short], turkish[wide]), subtitles.map { it.text })
        val wideBox = subtitles[1].box!!
        assertTrue(wideBox.toString(), wideBox.right - wideBox.left > 0.6)
        // Geniş satırın kutusu çevirisi başlamadan gitti, çevirisi de aynı kutuyla geldi.
        val boxAt = events.indexOfFirst { it.kind == "box" && it.box == wideBox }
        val subtitleAt = events.indexOfFirst { it.kind == "subtitle" && it.text == turkish[wide] }
        assertTrue(events.toString(), boxAt in 0 until subtitleAt)
        assertEquals(2, translator.boxesAtStart[wide])
    }

    @Test fun sameBoxIsNotSentAgain() {
        val (sender, _) = run(List(4) { line("We have to move now.", 0.4) } + List(4) { line("Keep your head down.", 0.4) })
        // İlk satırın kutusu bir kez gitti; ikinci satır aynı yerde, örtü zaten orada.
        assertEquals(1, sender.boxes)
        assertEquals(2, sender.events.count { it.kind == "subtitle" })
    }

    /**
     * Ekrandaki satırın uzamış okuması yeni satır değildir: kutusu önceden gitmez (TV'de aynı çeviriyle gelen yeniden okuma
     * örtüyü büyütmez; kırıntı karışmış kocaman kutu görev satırına inmesin).
     */
    @Test fun revisionOfShownLineDoesNotSendItsBox() {
        val (sender, _) = run(List(4) { line("We have to move now.", 0.3) } +
            List(4) { line("We have to move now, before the cops show up.", 0.6, 0.76) })
        assertEquals(1, sender.boxes)
        assertEquals(2, sender.events.count { it.kind == "subtitle" })
    }
}
