// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

/**
 * "Ekranı çevir" (tek seferlik ekran çevirisi) günlük satırları (CS-K8SY6V: "Ekranı çevir'e basınca 5-10 sn'de uygulama
 * kapanıyor" bildirimi; günlükte ekran çevirisinin başlayıp bittiği yazılmıyordu, kapanış anı ona bağlanamıyordu).
 * Düğmeye basılınca "başladı", bitince öğe sayısı, süre ve okuyucu, hata olursa nedeni; kalıcı ceviri.log'a yazılır.
 * Davranış değişmez. Mac/iPhone (ScreenTranslateLog.swift) ve Windows (ScreenTranslateLog.cs) aynı biçim; ortak deneme
 * dosyası fixtures/screen-translate-log.json.
 */
object ScreenTranslateLog {
    const val STARTED = "ekranı çevir: başladı"
    /** Çeviri sürerken ya da sonuçlar ekrandayken düğmeye yeniden basıldı: çeviriler kaldırıldı. */
    const val REMOVED = "ekranı çevir: kaldırıldı"
    /** Android'in okuyucusu (ML Kit yazı tanıma). */
    const val ML_KIT = "ml kit"
    /** Hata metninin en çok uzunluğu (tek satır). */
    const val MAX_MESSAGE = 160

    /** "ekranı çevir: 5 öğe, 1840 ms (okuyucu: ml kit)" */
    fun done(items: Int, milliseconds: Long, reader: String): String =
        "ekranı çevir: ${maxOf(0, items)} öğe, ${maxOf(0L, milliseconds)} ms (okuyucu: $reader)"

    /** "ekranı çevir: hata, 920 ms: IOException: …" */
    fun failed(message: String, milliseconds: Long): String =
        "ekranı çevir: hata, ${maxOf(0L, milliseconds)} ms: ${oneLine(message)}"

    /** Satır sonları ve art arda boşluklar tek boşluk, en çok [MAX_MESSAGE] karakter ("…" ile). */
    fun oneLine(text: String): String {
        val flat = text.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        if (flat.codePointCount(0, flat.length) <= MAX_MESSAGE) return flat
        return flat.substring(0, flat.offsetByCodePoints(0, MAX_MESSAGE - 1)) + "…"
    }
}
