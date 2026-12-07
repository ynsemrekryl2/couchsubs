// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * GTA 6 telefonunun otomatik okumasında önceden günlüğe hiçbir şey yazmayan yollar (#1251): telefon açıldı/kapandı, telefon
 * oynadığı için açılmadı, eğik ekranın düzeltilmiş okuması boş geldi (tur atlama satırları Mac/iPhone ve Windows'ta; Android'de
 * kare yalnız izleyici telefonu bulduğunda alınır). Satırlar [DropLog] ile sınırlıdır (aynı satır 60 sn'de bir, dakikada en
 * çok 20). Windows (PhoneTrace.cs) ve Mac/iPhone (PhoneTrace.swift) aynı metinler.
 */
object PhoneTrace {
    const val COMPONENT = "PhoneTrace"
    const val OPENED = "telefon açıldı"
    const val CLOSED = "telefon kapandı"

    /** Telefon kapandı: kaç ms görülmedi, kaç örnekte bulunamadı (#1334: çevirinin kalkma gecikmesi günlükte görünsün). */
    fun closed(afterMs: Long, misses: Int) = "$CLOSED ($afterMs ms görülmedi, $misses ıska)"
    const val MISSING = "PhoneMissing: telefon bu karede bulunamadı, tur atlandı"
    const val EMPTY_FLAT = "eğik ekran düzeltilmiş okuması boş"

    /** Telefon bulundu ama önceki örnekten çok oynadı; iki uyumlu gözlem olmadığı için açılmadı. */
    /** Açık telefon sıkı aramada ve gevşek doğrulamada bulunamadı, son yerindeki iziyle tutuldu ([PhonePrint]; benzerlik %). */
    fun held(similarity: Double) = "telefon aramada görünmedi, son yerinde iziyle tutuluyor (benzerlik %${percent(similarity)})"

    /** Telefon kapandı: son yerdeki iz de tutmadı (en iyi benzerlik %). */
    fun printLost(similarity: Double) = "telefonun izi son yerinde tutmadı (benzerlik %${percent(similarity)})"

    /**
     * Açık telefon aramada ve izde bulunamadı, karanlık sahnede son yerindeki ekran ışığıyla tutuldu ([PhoneGlow]; ekranın ve
     * çevresinin ortanca tonu, 0–255). Bu sırada telefonun alanında başka yollar bastırılır ([PhoneShield]).
     */
    fun glowHeld(screen: Double, ring: Double) =
        "telefon karanlıkta aramada görünmedi, ekranının ışığıyla tutuluyor (ekran ${tone(screen)}/255, çevresi ${tone(ring)}/255)"

    /** Telefon kapandı: son yerde ekran ışığı da tutmadı ya da ışıkla tutma süresi ([PhoneGlow.HOLD_MS]) doldu. */
    fun glowLost(screen: Double, ring: Double) =
        "telefonun ekran ışığı son yerinde tutmadı (ekran ${tone(screen)}/255, çevresi ${tone(ring)}/255)"

    /** Telefon kapandı: ekran ışığıyla tutma süresi ([PhoneGlow.HOLD_MS], son gerçek gözlemden) doldu. */
    val GLOW_EXPIRED = "telefonun ekran ışığıyla tutma süresi doldu (${PhoneGlow.HOLD_MS} ms)"

    private fun tone(value: Double): Int = value.roundToInt()

    fun moving(share: Double) = "telefon oynuyor, açılmadı (%${percent(share)} oynama)"

    /** Okunacak karede telefon izlenen yerden çok uzakta: tur atlandı. */
    fun displaced(share: Double) = "telefon karede yerinde değil, tur atlandı (%${percent(share)} oynama)"

    /** Sıkı aramanın ıska ölçütü ([GamePhoneGeometry.Step]) günlükte (Mac/iPhone ve Windows ile aynı metinler). */
    fun reason(step: GamePhoneGeometry.Step): String = when (step) {
        GamePhoneGeometry.Step.NO_PICTURE -> "16:9 görüntü yok"
        GamePhoneGeometry.Step.NO_TOP_SLOT -> "hoparlör yarığı yok"
        GamePhoneGeometry.Step.TOP_CROWDED -> "üst şeritte çok aday"
        GamePhoneGeometry.Step.NO_CAMERA -> "ön kamera yok"
        GamePhoneGeometry.Step.NO_BOTTOM_SLOT -> "alt çentik yok"
        GamePhoneGeometry.Step.BOTTOM_CROWDED -> "alt şeritte çok aday"
        GamePhoneGeometry.Step.SHAPE -> "boy/oran tutmadı"
        GamePhoneGeometry.Step.RIM -> "kasa kenarı düz değil"
        GamePhoneGeometry.Step.SIDES -> "yan kenarlar zayıf"
        GamePhoneGeometry.Step.IMPLAUSIBLE -> "kutu akla yatkın değil"
        GamePhoneGeometry.Step.FOUND -> "bulundu"
    }

    /**
     * Telefon açık değilken ilk açılış ıskalandı (#1251): [samples] aramada en ileri geçilen ölçüt, en sık ıska, en iyi
     * adayın zayıf yanı (yan eşiğine oranla; aday yoksa yazılmaz), tek görülüp doğrulanmayan gözlemler ve üst şeridin
     * ortalama parlaklığı ([level], 0–255; -1: ölçülmedi). Karanlık sahnede ([GamePhoneGeometry.DARK_LEVEL]) en ileri ölçüte
     * ulaşan aramanın kazancı da yazılır ([gain], 256 = ×1,0).
     */
    fun missedFirst(
        samples: Int, furthest: String, common: String, commonCount: Int, side: Int, unconfirmed: Int, strict: Int,
        level: Int = -1, gain: Int = 256,
    ): String {
        val candidate = if (side >= 0) ", en iyi aday yan gücü $side/${GamePhoneGeometry.SIDE_THRESHOLD}" else ""
        var light = ""
        if (level >= 0) {
            light = ", parlaklık $level/255"
            if (level < GamePhoneGeometry.DARK_LEVEL) {
                light += if (gain == GamePhoneGeometry.EQUALIZED) " (karanlık, ton eşitleme)" else " (karanlık, kazanç ×${times(gain)})"
            }
        }
        return "telefon ilk aramada bulunamadı ($samples arama): en ileri ölçüt $furthest, en sık $common ($commonCount)$candidate, " +
            "doğrulanmayan gözlem $unconfirmed ($strict sıkı)$light"
    }

    /** Kazanç (256 = 1) bir ondalıkla, virgülle ("2,5"). */
    fun times(gain: Int): String {
        val tenths = (gain * 10 + 128) / 256
        return "${tenths / 10},${tenths % 10}"
    }

    /** Oranın yüzdesi (tam sayı). */
    fun percent(share: Double): Int = (share * 100).roundToInt()

    /** İki bölgenin en çok oynayan kenarı (kareye oranla). */
    fun shift(a: CropRegion, b: CropRegion): Double =
        max(max(abs(a.top - b.top), abs(a.bottom - b.bottom)), max(abs(a.left - b.left), abs(a.right - b.right)))
}

/**
 * İlk açılışın ıskalanma nedenleri (#1251; [GamePhoneTracker]). Telefon açık değilken her aramanın ıska ölçütü [WINDOW_MS]
 * boyunca toplanır; pencerede telefona benzer bir şey varsa (kameralı hoparlör yarığı bulundu ya da daha ileri, şerit
 * kalabalık, tek görülüp doğrulanmayan gözlem) pencere sonunda tek satır yazılır ([PhoneTrace.missedFirst]). Karanlık
 * sahnede (pencerenin ortalama parlaklığı [GamePhoneGeometry.DARK_LEVEL]'dan az) hoparlör yarığı bulunan pencere de yazılır:
 * karanlıkta telefon kameranın ya da alt çentiğin önünde kalıyordu ve satır hiç yazılmıyordu (X, beta.104: "karanlıksa
 * olmuyor"). Telefonsuz
 * oyunda aramaların hemen hepsi "hoparlör yarığı yok"ta kalır, satır yazılmaz. Mac/iPhone (PhoneMissLog, PhoneTrace.swift)
 * ve Windows (PhoneMissLog, PhoneTrace.cs) ile aynı.
 */
internal class PhoneMissLog {
    companion object {
        /** Özet penceresi (ms): en çok bu aralıkla bir satır. */
        const val WINDOW_MS = 20_000L
    }

    private var windowStart: Long? = null
    private var samples = 0
    private var unconfirmed = 0
    private var unconfirmedStrict = 0
    private var side = -1
    private var furthest = GamePhoneGeometry.Step.NO_PICTURE
    private val counts = sortedMapOf<GamePhoneGeometry.Step, Int>()
    /** Ölçülen parlaklıkların toplamı ve sayısı; en ileri ölçüte ulaşan aramanın kazancı. */
    private var levelSum = 0
    private var levels = 0
    private var gain = 256

    /** Doğrulanmayı bekleyen gözlem süresi dolup ya da başka yerde gözlem gelip bırakıldı. */
    fun unconfirmed(strict: Boolean) {
        unconfirmed++
        if (strict) unconfirmedStrict++
    }

    fun note(probe: GamePhoneGeometry.Probe, now: Long, log: (String) -> Unit) {
        val start = windowStart?.takeIf { now >= it } ?: now.also { windowStart = it }
        samples++
        counts[probe.step] = (counts[probe.step] ?: 0) + 1
        if (probe.step > furthest) {
            furthest = probe.step
            gain = probe.gain
        }
        if (probe.side > side) side = probe.side
        if (probe.level >= 0) {
            levelSum += probe.level
            levels++
        }
        if (now - start < WINDOW_MS) return
        if (suspicious) {
            val common = counts.entries.sortedWith(compareByDescending<Map.Entry<GamePhoneGeometry.Step, Int>> { it.value }.thenBy { it.key }).first()
            log(PhoneTrace.missedFirst(samples, PhoneTrace.reason(furthest), PhoneTrace.reason(common.key), common.value, side,
                unconfirmed, unconfirmedStrict, level, gain))
        }
        begin(now)
    }

    /** Pencerenin ortalama parlaklığı (0–255); ölçülmediyse -1. */
    private val level: Int get() = if (levels > 0) levelSum / levels else -1

    /** Pencerede telefona benzer bir şey görüldü mü; karanlık sahnede hoparlör yarığı yeter. */
    private val suspicious: Boolean
        get() = furthest >= GamePhoneGeometry.Step.NO_BOTTOM_SLOT || unconfirmed > 0 ||
            GamePhoneGeometry.Step.TOP_CROWDED in counts || GamePhoneGeometry.Step.BOTTOM_CROWDED in counts ||
            (level >= 0 && level < GamePhoneGeometry.DARK_LEVEL && furthest >= GamePhoneGeometry.Step.NO_CAMERA)

    /** Telefon açıldı ya da izleyici sıfırlandı: pencere baştan. */
    fun reset() = begin(null)

    private fun begin(now: Long?) {
        windowStart = now
        samples = 0
        unconfirmed = 0
        unconfirmedStrict = 0
        side = -1
        furthest = GamePhoneGeometry.Step.NO_PICTURE
        counts.clear()
        levelSum = 0
        levels = 0
        gain = 256
    }
}

/**
 * Okunan telefon satırlarının günlük özeti (X, 26 Kas, beta.104: en üstteki uzun mesaj çevrilmiyor, cevap seçenekleri karışık
 * görünüyordu; hangi satırın okunup hangi rolle panele girdiği günlükte yoktu). Her grubun türü (header, bubble, option, note,
 * list, card) ve ilk sözcükleri ([PhoneChat.rowSummary]); özet değişince yazılır, en çok [INTERVAL_MS]'de bir, aynı özet
 * yinelenmez. iPhone (PhoneRowsLog, PhoneTrace.swift) ve Windows (PhoneRowsLog, PhoneTrace.cs) aynı.
 */
class PhoneRowsLog {
    private var last: String? = null
    private var at: Long? = null

    /**
     * Yazılacak satır; okuma boşsa, özet aynıysa ya da son satırdan bu yana [INTERVAL_MS] geçmediyse null. [lines]: okumanın
     * satırları (telefonun düz ekranındaki yerleriyle); en alttaki grubun altında okunup gruba girmeyen satırlar için
     * ([bottomRead]).
     */
    @Synchronized
    fun line(groups: List<ScreenTranslation.Group>, now: Long, lines: List<TextLine>? = null): String? {
        if (groups.isEmpty()) return null
        val summary = PhoneChat.rowSummary(groups)
        val bottom = bottomRead(groups, lines)
        if (summary + bottom == last) return null
        val previous = at
        if (previous != null && now >= previous && now - previous < INTERVAL_MS) return null
        last = summary + bottom
        at = now
        val shown = if (summary.length > MAX_LENGTH) summary.take(MAX_LENGTH) + "…" else summary
        return "telefon satırları: $shown$bottom"
    }

    companion object {
        const val INTERVAL_MS = 5_000L
        /** Özetin en uzun hâli (karakter). */
        const val MAX_LENGTH = 400
        /** En alttaki grubun ve altında gruba girmeyen satırların günlüğe yazılan en çok karakteri. */
        const val BOTTOM_EXCERPT = 160
        const val BELOW_EXCERPT = 40
        /** Altında gruba girmeyen satırlardan en çok bu kadarı yazılır. */
        const val BELOW_LINES = 3
        /** En alttaki grubun alt kenarına bu kadar (düz ekrana oranla) binen satır da "altında" sayılır. */
        const val BELOW_SLACK = 0.005

        /**
         * En alttaki grubun tam metni, türü ve düz ekrandaki alt kenarı; telefon ekranının alt kenarına değiyorsa (kesik
         * olabilir) belirtilir. Altında okunup hiçbir gruba girmeyen satırlar (süzgeçte atılan, kesik ya da ekranın dışında
         * kalan) ilk [BELOW_LINES] tanesiyle (X @ErgencMehdi, CS-Q4QVHN: "en alttaki mesajı çevirmiyor"; özette yalnız ilk dört
         * sözcük vardı). Mac/iPhone ve Windows aynı metin.
         */
        fun bottomRead(groups: List<ScreenTranslation.Group>, lines: List<TextLine>?): String {
            var last: ScreenTranslation.Group? = null
            for (group in groups) {
                val phone = group.phone ?: continue
                val previous = last?.phone
                if (previous != null && phone.spot.bottom < previous.spot.bottom) continue
                last = group
            }
            val placed = last?.phone ?: return ""
            val spot = placed.spot
            val text = StringBuilder(" || en alttaki: ").append(PhoneChat.rowKind(placed.role)).append(' ')
                .append(PhoneCardLog.excerpt(last.paragraphs.joinToString(" "), BOTTOM_EXCERPT))
                .append(" (alt ").append(String.format(java.util.Locale.ROOT, "%.2f", spot.bottom))
            if (spot.bottom >= 1 - PhoneChat.EDGE_CUT) text.append(", telefon ekranının alt kenarında")
            text.append(')')
            val grouped = groups.flatMap { it.paragraphs }
            val below = (lines ?: emptyList()).filter { line ->
                val box = line.phoneBox ?: return@filter false
                box.top >= spot.bottom - BELOW_SLACK && line.text.count { it.isLetter() } >= 2 &&
                    grouped.none { it.contains(line.text.trim()) }
            }
            if (below.isNotEmpty()) {
                text.append("; altında gruba girmeyen ${below.size} satır: ").append(below.take(BELOW_LINES).joinToString(" / ") { line ->
                    PhoneCardLog.excerpt(line.text, BELOW_EXCERPT) + if ((line.phoneBox?.bottom ?: 0.0) > 1 + PhoneChat.EDGE_CUT) " ekranın dışında" else ""
                })
            }
            return text.toString()
        }
    }
}

/**
 * Telefon aramasının durumu, GTA 6 oynanırken [WINDOW_MS]'de bir tek satır (beta-105, X: "telefon komple çalışmıyor";
 * #1385'in beta-104 günlüğünde telefon hiç bulunamayınca tek satır yoktu: [PhoneMissLog] yalnız telefona benzer bir şey
 * görüldüğünde yazar). Satır telefonun açık mı kapalı mı olduğunu, pencerede kaç arama yapılıp kaçında bulunduğunu, en sık
 * ve en ileri ıska ölçütünü, üst şeridin ortalama parlaklığını, karenin ortanca parlaklığını, boyunu ve platformun kare
 * biçimini (Android: çözücü biçimi ve ham Y aralığı; Mac/iPhone: renk uzayı) verir. Mac/iPhone (PhoneSearchStatus,
 * PhoneTrace.swift) ve Windows (PhoneSearchStatus, PhoneTrace.cs) aynı metin; ortak deneme Fixtures/phone-search-status.json.
 */
class PhoneSearchStatus {
    private var windowStart: Long? = null
    private var searches = 0
    private var found = 0
    private var furthest: GamePhoneGeometry.Step? = null
    private val counts = sortedMapOf<GamePhoneGeometry.Step, Int>()
    private var levelSum = 0
    private var levels = 0

    /** Bir arama: sıkı aramanın sonucu ([probe]; yoksa null), telefon bu aramada bulundu mu ([seen]). Satır zamanı geldiyse true. */
    fun note(probe: GamePhoneGeometry.Probe?, seen: Boolean, now: Long): Boolean {
        val start = windowStart?.takeIf { now >= it } ?: now.also { windowStart = it }
        searches++
        if (seen) found++
        if (probe != null) {
            counts[probe.step] = (counts[probe.step] ?: 0) + 1
            if (furthest.let { it == null || probe.step > it }) furthest = probe.step
            if (probe.level >= 0) {
                levelSum += probe.level
                levels++
            }
        }
        return now - start >= WINDOW_MS
    }

    /** Pencerenin satırı; pencere baştan başlar. [median]: karenin ortanca parlaklığı (0–255), [frame]: platformun kare biçimi. */
    fun line(open: Boolean, width: Int, height: Int, median: Int, frame: String?): String {
        val common = counts.entries.sortedWith(compareByDescending<Map.Entry<GamePhoneGeometry.Step, Int>> { it.value }.thenBy { it.key })
            .firstOrNull()
        val level = if (levels > 0) levelSum / levels else -1
        val text = StringBuilder("telefon arama durumu (${WINDOW_MS / 1000} sn): telefon ${if (open) "açık" else "kapalı"}, ")
            .append("$searches arama, $found bulundu, ")
            .append(if (common != null) "en sık ölçüt ${PhoneTrace.reason(common.key)} (${common.value})" else "en sık ölçüt yok")
            .append(", en ileri ölçüt ").append(furthest?.let { PhoneTrace.reason(it) } ?: "yok")
            .append(", üst şerit parlaklığı ").append(if (level >= 0) "$level/255" else "ölçülmedi")
        if (level in 0 until GamePhoneGeometry.DARK_LEVEL) text.append(" (karanlık)")
        text.append(", ortanca parlaklık $median/255, kare ${width}x$height")
        if (!frame.isNullOrEmpty()) text.append(", ").append(frame)
        reset()
        return text.toString()
    }

    fun reset() {
        windowStart = null
        searches = 0
        found = 0
        furthest = null
        counts.clear()
        levelSum = 0
        levels = 0
    }

    companion object {
        const val WINDOW_MS = 30_000L

        /** Tonların (0–255) ortancası; boşsa 0. */
        fun median(tones: IntArray): Int {
            if (tones.isEmpty()) return 0
            val sorted = tones.sortedArray()
            return sorted[(sorted.size - 1) / 2]
        }

        /** Karenin ortanca parlaklığı (0–255): [COLUMNS]×[ROWS] noktada [PhoneImage.tone]. */
        fun median(image: PhoneImage): Int {
            if (image.width <= 0 || image.height <= 0) return 0
            val tones = IntArray(COLUMNS * ROWS)
            for (y in 0 until ROWS) for (x in 0 until COLUMNS) {
                val px = ((x + 0.5) * image.width / COLUMNS).toInt().coerceIn(0, image.width - 1)
                val py = ((y + 0.5) * image.height / ROWS).toInt().coerceIn(0, image.height - 1)
                tones[y * COLUMNS + x] = image.tone(px, py) shr 8
            }
            return median(tones)
        }

        const val COLUMNS = 64
        const val ROWS = 36
    }
}

/**
 * TV'ye giden telefon düzeninin günlük özeti ve liste kartı bölünmeleri (#1654, CS-X8XTQS: TV'de liste kartlarında bozuk
 * resim simgesi; günlükte kart düzeni, rolleri ve avatarın gidip gitmediği yoktu). Düzen satırı: görünüm, öğe sayısı, rol
 * sayıları, liste kartı sayısı ve avatarın gönderilip ([ButtonIcons.isPngDataUri]) atlandığı; özet değişince, en çok
 * [LAYOUT_INTERVAL_MS]'de bir. Bölünme satırı: kişi adı, araya giren satırın rolü ve ilk [EXCERPT] karakteri (oyun metni);
 * aynı bölünme [SPLIT_REPEAT_MS]'de bir. Mac/iPhone (PhoneCardLog, PhoneTrace.swift) ve Windows (PhoneCardLog,
 * PhoneTrace.cs) aynı metin.
 */
class PhoneCardLog {
    private var last: String? = null
    private var at: Long? = null
    private val splitsSeen = HashMap<String, Long>()

    private var partialSeen = false

    /**
     * Düzen satırı; özet aynıysa ya da son satırdan bu yana [LAYOUT_INTERVAL_MS] geçmediyse null. [pending]: okunan ama
     * çevirisi henüz gelmediği için bu gönderide olmayan balon sayısı (kısmi gönderi). Kısmi gönderiden sonraki ilk tam gönderi
     * aralığa ve yinelenme kuralına bakılmadan yazılır ("kısmi gönderiden sonra"): önceden son düzen 5 sn sınırına takılıyor,
     * alttaki balonun sonunda çizilip çizilmediği günlükte görünmüyordu (X @ErgencMehdi, CS-Q4QVHN). Satır en alttaki öğenin
     * rolünü ve özgün metnini de verir ([bottomShown]). Mac/iPhone ve Windows ile aynı.
     */
    @Synchronized
    fun layout(shown: List<ScreenTranslation.Item>, panel: Boolean, now: Long, pending: Int = 0): String? {
        val after = pending == 0 && partialSeen
        if (pending > 0) partialSeen = true
        val line = layoutText(shown, panel, pending, after)
        if (!after) {
            if (line == last) return null
            val previous = at
            if (previous != null && now >= previous && now - previous < LAYOUT_INTERVAL_MS) return null
        }
        partialSeen = pending > 0
        last = line
        at = now
        return line
    }

    /** Yazılacak bölünme satırları (aynı bölünme [SPLIT_REPEAT_MS] içinde yinelenmez). */
    @Synchronized
    fun splits(splits: List<ScreenPhoneCard.Split>, now: Long): List<String> {
        if (splits.isEmpty()) return emptyList()
        val lines = mutableListOf<String>()
        for (split in splits) {
            val line = splitLine(split)
            val seen = splitsSeen[line]
            if (seen != null && now >= seen && now - seen < SPLIT_REPEAT_MS) continue
            splitsSeen[line] = now
            lines.add(line)
        }
        if (splitsSeen.size > MEMORY) splitsSeen.entries.removeAll { now - it.value >= SPLIT_REPEAT_MS }
        if (splitsSeen.size > MEMORY) splitsSeen.clear()
        return lines
    }

    companion object {
        const val LAYOUT_INTERVAL_MS = 5_000L
        const val SPLIT_REPEAT_MS = 60_000L
        /** Araya giren satırın günlüğe yazılan en çok karakteri. */
        const val EXCERPT = 20
        private const val MEMORY = 64

        /** Oyun metninin ilk [limit] karakteri, tırnaklı (satır sonları " / "). */
        fun excerpt(text: String, limit: Int = EXCERPT): String {
            val flat = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" / ")
            return "\"" + (if (flat.length > limit) flat.take(limit).trimEnd() + "…" else flat) + "\""
        }

        fun splitLine(split: ScreenPhoneCard.Split): String {
            val next = split.next
            val between = if (next == null) "araya giren yok: liste sonu"
                else "araya giren: ${next.wire} ${excerpt(split.nextText ?: "")}"
            return "telefon liste kartı bölündü: ${excerpt(split.contact)} adının ardından önizleme gelmedi ($between), ayrı kart"
        }

        /** En alttaki öğenin günlüğe yazılan en çok karakteri. */
        const val BOTTOM_EXCERPT = 160

        /**
         * Düzen satırının tamamı: [layoutLine], en alttaki öğe, kısmi gönderide bekleyen balon sayısı; görünümün yanında "kısmi"
         * ya da "kısmi gönderiden sonra" (seyreltme [com.couchsubs.mobile.translation.DiagnosticThrottle] satırın başına baktığı
         * için orada).
         */
        fun layoutText(shown: List<ScreenTranslation.Item>, panel: Boolean, pending: Int, afterPartial: Boolean): String {
            var line = layoutLine(shown, panel)
            val view = if (panel) "Yanda Panel" else "Balonların Üstünde"
            val tag = if (pending > 0) "kısmi" else if (afterPartial) "kısmi gönderiden sonra" else null
            if (tag != null) line = line.replace("($view)", "($view, $tag)")
            line += bottomShown(shown)
            if (pending > 0) line += "; çevirisi bekleyen $pending balon"
            return line
        }

        /** Gönderilen düzende telefonda en altta duran sohbet öğesi (balon, seçenek, not): rolü ve özgün metni. */
        fun bottomShown(shown: List<ScreenTranslation.Item>): String {
            var last: ScreenTranslation.Item? = null
            for (item in shown) {
                if (ScreenPhoneCard.isBackdrop(item)) continue
                val phone = item.phone ?: continue
                if (!phone.role.isBubble && phone.role != ScreenPhoneCard.Role.NOTE) continue
                val previous = last?.phone
                if (previous != null && phone.spot.bottom < previous.spot.bottom) continue
                last = item
            }
            val found = last ?: return ""
            return "; en alttaki: ${found.phone!!.role.wire} ${excerpt(found.source, BOTTOM_EXCERPT)}"
        }

        /** Gönderilen düzenin özeti (kartın zemini sayılmaz). */
        fun layoutLine(shown: List<ScreenTranslation.Item>, panel: Boolean): String {
            val items = shown.filter { !ScreenPhoneCard.isBackdrop(it) }
            val view = if (panel) "Yanda Panel" else "Balonların Üstünde"
            if (items.isEmpty()) return "telefon düzeni ($view): boş, telefonun kutusu kaldırıldı"
            val roles = LinkedHashMap<String, Int>()
            for (item in items) {
                val role = item.phone?.role?.wire ?: "diğer"
                roles[role] = (roles[role] ?: 0) + 1
            }
            val rows = items.mapNotNull { it.listRow }
            val text = StringBuilder("telefon düzeni ($view): ${items.size} öğe [")
                .append(roles.entries.joinToString(", ") { "${it.key} ${it.value}" }).append("]; ")
            if (rows.isEmpty()) {
                text.append("liste kartı yok")
            } else {
                val sent = rows.count { ButtonIcons.isPngDataUri(it.avatar) }
                val missing = rows.count { it.avatar == null }
                text.append("liste kartı ${rows.size}: avatar $sent gönderildi, ${rows.size - sent - missing} atlandı (eksik PNG), $missing yok")
            }
            return text.toString()
        }
    }
}
