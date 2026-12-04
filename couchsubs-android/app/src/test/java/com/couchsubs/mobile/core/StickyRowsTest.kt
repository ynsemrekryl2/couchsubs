// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

import java.util.concurrent.Executors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** GTA 6: görev yazısı konuşma altyazısının altında dakikalarca durur; altyazı onda takılı kalıyordu (Mac: StickyRowsTests.swift). */
class StickyRowsTest {
    private val objective = "Stash the acid in Brian's lockup"

    private fun StickyRows.text(text: String, time: Long) = filter(Reading.fromText(text), time).text

    /**
     * Büyük harfli görev başlığı her karede başka okunsa da aynı satırdır: altyazının başına yapışmaz. GTA 6 Mac günlüğü
     * (GTA 6, günlükteki gerçek okunuşlar): "GOGUTINE STATE / Guess what? …" çevriliyordu (Mac: testHudVariantsStayOneRow).
     */
    @Test fun hudVariantsStayOneRow() {
        val rows = StickyRows()
        val guess = "Guess what? They're never gonna tell you that, you gotta take it."
        val hud = listOf("• GOODTIME STATE «", "• SOSTIME STATE", "GOOSTIME STATE", "• BOUTIME STATTO", "• DOSTIME STATE")
        hud.forEachIndexed { k, line -> rows.text(line, k * 400L) }
        assertEquals(guess, rows.text("• ECODTIME STATE\n$guess", 2000))
        assertEquals(guess, rows.text("GOGUTINE STATE\n$guess", 2200))
        assertEquals("$guess\nOh my God.", rows.text("$guess\nOh my God.", 2400))
        // Büyük/küçük harfli konuşma satırları gevşek eşlenmez.
        val talk = StickyRows()
        talk.text("Get in the car now.", 0)
        assertEquals("Get in the boat now.\nOkay.", talk.text("Get in the boat now.\nOkay.", 2000))
        // Tümü büyük harfli altyazının benzer cümlesi (Mortal Shell II) HUD okunuşu sayılıp eski satır diye atılmaz.
        val caps = StickyRows()
        caps.text("WHERE IS THE KEY TO THE GATE?", 0)
        assertEquals("WHERE IS THE KING OF THE DEAD?\nFIND HIM.", caps.text("WHERE IS THE KING OF THE DEAD?\nFIND HIM.", 2000))
    }

    @Test fun objectiveUnderChangingDialogueIsDropped() {
        val rows = StickyRows()
        assertEquals(objective, rows.text(objective, 0))
        // Görev konuşmadan 3 sn önce geldi: henüz sabit değil ama konuşmaya karışmaz (LINGER_MS).
        assertEquals("Yeah!", rows.text("Yeah!\n$objective", 3000))
        // Görev 6 sn'dir ekranda, konuşma ondan 3 sn sonra geldi: görev sabit sayılır.
        assertEquals("Yeah!", rows.text("Yeah!\n$objective", 6000))
        assertEquals(listOf(objective), rows.newlySticky)
        assertEquals("Okay.", rows.text("Okay.\n$objective", 7000))
        // Konuşma kalktı, görev tek başına kaldı: TV'de eski konuşma kalmasın diye görev de okunmaz.
        assertEquals("", rows.text(objective, 9000))
        assertEquals("Get in the sea plane", rows.text("Get in the sea plane", 9500))
    }

    /**
     * Lies of P (#1576, beta.117 günlüğü): kenardan kesilen HUD yazısı ("rm of Steel") konuşmanın yanında sabit
     * sayıldıktan sonra tek başına yeniden belirince (başka okunuşlarla da) altyazı gibi çevrilip TV'de asılı kalmaz. Görev
     * satırı (kırıntı değil) ve konuşma hatırlanmaz; oturum sıfırlanınca hatırlanan yazı unutulur.
     */
    @Test fun rememberedHudLabelIsDroppedWhenAlone() {
        val rows = StickyRows()
        assertEquals("rm of Steel", rows.text("rm of Steel", 0))
        assertEquals("Gemini will restart soon.", rows.text("Gemini will restart soon.\nrm of Steel", 3000))
        assertEquals("Gemini will restart soon.", rows.text("Gemini will restart soon.\nrm of Steel", 6000))
        assertEquals(listOf("rm of Steel"), rows.newlySticky)
        assertEquals("", rows.text("", 9000))
        assertEquals("", rows.text("rm of Stccl", 20_000))
        assertEquals(listOf("rm of Stccl"), rows.newlyHud)
        assertEquals("", rows.text("Arm of Steel", 20_500))
        assertEquals("", rows.text("of Steel", 21_000))
        val line = "Arm yourself with one of the weapons over there."
        assertEquals(line, rows.text(line, 22_000))
        rows.reset()
        assertEquals("rm of Steel", rows.text("rm of Steel", 30_000))

        val mission = StickyRows()
        mission.text(objective, 0)
        mission.text("Yeah!\n$objective", 3000)
        mission.text("Yeah!\n$objective", 6000)
        assertEquals(listOf(objective), mission.newlySticky)
        mission.text("", 9000)
        assertEquals(objective, mission.text(objective, 20_000))
    }

    /** Konuşan adıyla başlayan satır uzun süre ekranda kalsa da görev/HUD sayılmaz (Mac, Windows ile aynı). */
    @Test fun speakerLineIsNeverSticky() {
        val rows = StickyRows()
        val named = "JASON: I don't like this place."
        assertEquals(named, rows.text(named, 0))
        assertEquals("Yeah!\n$named", rows.text("Yeah!\n$named", 6000))
        assertTrue(rows.newlySticky.isEmpty())
        assertEquals(named, rows.text(named, 9000))
    }

    /** Menü satırlarının kenarı hizalıdır; ortalanmış kısa konuşma satırları ve adlı satırlar menü sayılmaz. */
    @Test fun centeredShortLinesAndSpeakerLinesAreNotAMenu() {
        fun line(text: String, left: Double, top: Double, right: Double) = TextLine(text, TextBox(left, top, right, top + 0.07))
        assertTrue(Reading(listOf(line("MAP", 0.05, 0.05, 0.10), line("HELP", 0.05, 0.15, 0.11), line("SETTINGS", 0.051, 0.25, 0.17))).isMenu)
        org.junit.Assert.assertFalse(Reading(listOf(line("No", 0.47, 0.05, 0.53), line("Wait", 0.46, 0.15, 0.54), line("Go on", 0.45, 0.25, 0.55))).isMenu)
        org.junit.Assert.assertFalse(Reading(listOf(line("JASON: No", 0.05, 0.05, 0.15), line("LUCIA: Wait", 0.05, 0.15, 0.16),
            line("JASON: Go", 0.05, 0.25, 0.15))).isMenu)
    }

    @Test fun dialogueBoxWhoseRowsAppearTogetherIsKept() {
        val rows = StickyRows()
        val page = "You can stay here as long as you like.\nThe inn is always open for travelers."
        for (time in 0L..20_000L step 500) assertEquals(page, rows.text(page, time))
        // Yazı yazılır gibi beliren ikinci satır da birlikte gelmiş sayılır.
        val typed = StickyRows()
        assertEquals("Where are you going?", typed.text("Where are you going?", 0))
        assertEquals("Where are you going?\nIt is late.", typed.text("Where are you going?\nIt is late.", 1000))
        assertEquals("Where are you going?\nIt is late.", typed.text("Where are you going?\nIt is late.", 12_000))
    }

    @Test fun olderRowAtEdgeIsKeptOutOfNewDialogue() {
        val rows = StickyRows()
        assertEquals("$objective\nI told you already.", rows.text("$objective\nI told you already.", 0))
        // Görev üstte de olsa (altyazının üstünde duran görev) yeni konuşmaya karışmaz.
        assertEquals("We have to go.", rows.text("$objective\nWe have to go.", 1500))
        // Konuşan adlı satır eski olsa da çıkarılmaz.
        val named = StickyRows()
        named.text("Lucia: Wait for me.", 0)
        assertEquals("Lucia: Wait for me.\nOkay.", named.text("Lucia: Wait for me.\nOkay.", 2000))
        // Görev tek başına kalınca (henüz sabit değilken) okunur.
        val alone = StickyRows()
        alone.text(objective, 0)
        assertEquals(objective, alone.text(objective, 3000))
    }

    /**
     * Kullanıcı bildirimi (X, beta.69, GTA 6): konuşma ekrandayken altına "Follow John" görevi geldi; eski kural konuşmayı
     * (eski satır) görev sanıp atıyor, görevi altyazı olarak gönderiyordu.
     */
    @Test fun objectiveAddedUnderTheDialogueIsDroppedNotTheDialogue() {
        val dialogue = "I can't believe he's still alive after all that."
        val rows = StickyRows()
        assertEquals(dialogue, rows.text(dialogue, 0))
        assertEquals(dialogue, rows.text("$dialogue\nFollow John", 1500))
        assertEquals(listOf("Follow John"), rows.removed.map { it.text })
        assertEquals(dialogue, rows.text("$dialogue\nFollow John", 3000))
        // Konuşma değişti, görev kaldı: yeni konuşma çevrilir, görev yine dışarıda.
        assertEquals("We need to keep moving.", rows.text("We need to keep moving.\nFollow John", 4000))
        // Konuşma kalkınca görev tek başına okunur (eskisi gibi).
        assertEquals("Follow John", rows.text("Follow John", 4500))
    }

    /** Eklenen satır görev sayılmaz: yazı yazılır gibi beliren ikinci satır, cümlenin devamı, konuşan adlı, boyu yakın. */
    @Test fun dialogueAddedUnderTheDialogueStaysDialogue() {
        val typed = StickyRows()
        typed.text("I told you this was a", 0)
        typed.text("I told you this was a bad idea.", 1000)
        assertEquals("I told you this was a bad idea.\nGo.", typed.text("I told you this was a bad idea.\nGo.", 1500))
        val wrapped = StickyRows()
        wrapped.text("I told you this was a bad idea,", 0)
        assertEquals("I told you this was a bad idea,\nbut you never listen.",
            wrapped.text("I told you this was a bad idea,\nbut you never listen.", 2000))
        val named = StickyRows()
        named.text("We need to keep moving before they find us.", 0)
        assertEquals("Lucia: Go.", named.text("We need to keep moving before they find us.\nLucia: Go.", 2000))
        val close = StickyRows()
        close.text("We need to keep moving.", 0)
        assertEquals("We have to go there now.", close.text("We need to keep moving.\nWe have to go there now.", 2000))
    }

    @Test fun rowThatLeftIsForgottenAndShownAgain() {
        val rows = StickyRows()
        rows.text(objective, 0)
        rows.text("Yeah!\n$objective", 3000)
        assertEquals("Yeah!", rows.text("Yeah!\n$objective", 6000))
        // Kısa okuma kaçağı sabitliği bozmaz.
        rows.filter(Reading.Empty, 6500)
        assertEquals("", rows.text(objective, 7000))
        // Görev ekrandan kalktı; yeniden belirince yeni yazıdır.
        rows.filter(Reading.Empty, 9000)
        assertEquals(objective, rows.text(objective, 9500))
    }

    private class Recorder : SubtitleSender {
        val sent = java.util.Collections.synchronizedList(mutableListOf<String>())
        @Volatile var clears = 0
        override fun sendSubtitle(text: String, durationMs: Int, box: TextBox?, replaces: Boolean) { sent.add(text) }
        override fun clear() { clears++ }
    }

    private class Recording : TextTranslator {
        val requested = java.util.Collections.synchronizedList(mutableListOf<String>())
        override fun translate(text: String): String {
            requested.add(text)
            return "<" + text.reversed() + ">"
        }
    }

    @Test fun dialogueIsNotStuckBehindObjective() {
        val executor = Executors.newSingleThreadExecutor { Thread(it, "test translate").apply { isDaemon = true } }
        try {
            val frames = List(8) { objective } + List(10) { "Yeah!\n$objective" } + List(6) { objective } +
                List(4) { "Okay.\n$objective" }
            var now = 0L
            val sender = Recorder()
            val translator = Recording()
            val pipeline = SubtitlePipeline(translator, sender, { now }, executor).apply { packWait = 0; cleanWait = 0 }
            val area = CropRegion().box
            var clearsWhileObjectiveAlone = 0
            frames.forEachIndexed { i, text ->
                pipeline.process(Reading.fromText(text), area)
                executor.submit {}.get()
                if (i == 23) clearsWhileObjectiveAlone = sender.clears
                now += 500
            }
            // Konuşma kalkıp görev tek başına kalınca eski konuşmanın çevirisi TV'den kalkar; yeni kısa konuşma çevrilir.
            assertTrue(clearsWhileObjectiveAlone > 0)
            assertEquals(listOf(objective, "Yeah!", "Okay."), translator.requested.toList())
        } finally {
            executor.shutdownNow()
        }
    }
}
