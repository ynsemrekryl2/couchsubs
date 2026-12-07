// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

/**
 * Paket köşe yazısını, plakayı ya da tabelayı atlayınca TV'ye giden kutu yalnız kalan satırları kaplar (GTA 6, Android TV
 * kaydı: "MAY LEONIDA IN TEL / HB65 / D's moving up in the world, / so we get to pick up some of the slack." okununca örtü
 * iki satır yukarı uzanıyordu). Mac PackKeptBoxPipelineTests, Windows PackKeptBoxTests ile aynı.
 */
class PackKeptBoxTest {
    private val pack = mapOf(
        "D's moving up in the world," to "D yükseliyor,",
        "so we get to pick up some of the slack." to "o yüzden boşluğu biz dolduracağız.",
    )

    private class Recorder : SubtitleSender {
        val sent = Collections.synchronizedList(mutableListOf<Pair<String, TextBox?>>())
        override fun sendSubtitle(text: String, durationMs: Int, box: TextBox?, replaces: Boolean) { sent.add(text to box) }
        override fun clear() {}
    }

    private fun line(text: String, top: Double, width: Double = 0.4) =
        TextLine(text, TextBox(0.5 - width / 2, top, 0.5 + width / 2, top + 0.024))

    @Test fun lookupReportsTheSkippedCornerLines() {
        val found = PackLookup.match("MAY LEONIDA IN TEL\nHB65\nD's moving up in the world,\nso we get to pick up some of the slack.") { pack[it] }
        assertEquals("D yükseliyor,\no yüzden boşluğu biz dolduracağız.", found?.text)
        assertEquals(listOf(0, 1), found?.skipped)
    }

    @Test fun boxLeavesOutTheSkippedPlateAndSign() {
        val executor = Executors.newSingleThreadExecutor()
        val translator = object : TextTranslator { override fun translate(text: String) = "çeviri" }
        val sender = Recorder()
        var time = 0L
        val pipeline = SubtitlePipeline(translator, sender, { time }, executor).apply {
            packWait = 0; cleanWait = 0
            packLookup = { PackLookup.match(it) { key -> pack[key] } }
        }
        val block = Reading(listOf(line("MAY LEONIDA IN TEL", 0.80, 0.2), line("HB65", 0.83, 0.05),
            line("D's moving up in the world,", 0.868), line("so we get to pick up some of the slack.", 0.894)))
        try {
            repeat(2) {
                pipeline.process(block, CropRegion(top = 0.0, bottom = 1.0, left = 0.0, right = 1.0).box)
                executor.submit {}.get(5, TimeUnit.SECONDS)
                time += 100
            }
            assertEquals(listOf("D yükseliyor,\no yüzden boşluğu biz dolduracağız."), sender.sent.map { it.first })
            val box = sender.sent.first().second!!
            // Kutu yalnız iki altyazı satırını kaplar: üstteki plaka (0,83) ve tabela (0,80) dışarıda.
            assertEquals(0.868, box.top, 0.002)
            assertEquals(0.918, box.bottom, 0.002)
        } finally { executor.shutdownNow() }
    }
}
