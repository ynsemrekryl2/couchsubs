// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.tv.android

/**
 * Android TV kurulumunda hangi bağlantı yolunun seçileceği (iPhone'daki AdbMode ile aynı kural, GitHub #478).
 *
 * Yeni Android TV ve Google TV'lerde eski ADB portu 5555 kapalıdır; bunlara yalnız "Kablosuz hata ayıklama" (eşleme kodu
 * ve her açılışta değişen port) ile bağlanılır. Eskiden ekran hep "USB/ağ hata ayıklama" sekmesinde açılıyor, 5555'e
 * bağlanılamayınca yalnız küçük bir notta "kablosuz hata ayıklama ayrı port kullanır" yazıyordu; kullanıcılar fark etmiyordu.
 */
object AdbMode {
    /** Seçilen TV'de 5555 açık değilse kablosuz hata ayıklama sekmesi seçilir. */
    fun prefersWireless(legacyAdbReachable: Boolean): Boolean = !legacyAdbReachable

    /** Ağ hata ayıklamasıyla (5555) TV'ye bağlanılamadı: belirgin "Kablosuz hata ayıklamayla dene" düğmesi gösterilir. */
    fun offersWireless(wireless: Boolean, error: AndroidInstallError?): Boolean =
        !wireless && error == AndroidInstallError.UNREACHABLE

    /** Formda bağlantı portu yoksa ne yapılacağı (#1433). */
    sealed interface PortResolution {
        /** Port belli (formdan ya da ağdan); [pairs]: kurulum eşleme koduyla başlar. */
        data class Port(val port: Int, val pairs: Boolean) : PortResolution
        /** Port yok, kod da yok: port istenir. */
        data object NeedPort : PortResolution
        /** Eşleme yapıldı ama port bulunamadı: kod bir daha gerekmez, yalnız port istenir. */
        data object PairedNeedPort : PortResolution
    }

    /**
     * Bağlantı portu formda yoksa önce ağda (mDNS, [AdbDiscovery]) aranır. Bulunamazsa ve kod yazıldıysa eşleme yine yapılır
     * (kod tek kullanımlık; boşa gitmesin), sonra bir kez daha aranır; yine yoksa yalnız port istenir. Eşleme hatası çağırana
     * fırlar. Windows'taki AndroidWireless.ResolvePortAsync ve Mac/iPhone'daki AdbDiscovery.resolvePort ile aynı sıra.
     */
    fun resolvePort(port: Int, pairs: Boolean, discover: () -> Int?, pair: () -> Unit): PortResolution {
        if (port > 0) return PortResolution.Port(port, pairs)
        discover()?.takeIf { it > 0 }?.let { return PortResolution.Port(it, pairs) }
        if (!pairs) return PortResolution.NeedPort
        pair()
        discover()?.takeIf { it > 0 }?.let { return PortResolution.Port(it, false) }
        return PortResolution.PairedNeedPort
    }

    /** Port değişince ağda (mDNS) aramanın süresi: bekçi ve kurulum bunu kısa tutar (#1757). */
    const val FOLLOW_TIMEOUT_MS = 1500L

    /**
     * Kayıtlı kablosuz hata ayıklama portu bağlantıyı reddetti ya da yanıt vermedi (#1757, CS-JQE8YD / CS-DS23XU): TV yeniden
     * başlayınca Android 11+ kablosuz hata ayıklama yeni bir rastgele port açar (41153 → 38981), telefon eski porta gitmeye
     * devam ediyor, TV uygulaması açılmıyordu; kullanıcı yeni portu elle yazınca düzeliyordu. Aynı TV adresinde
     * `_adb-tls-connect` hizmeti ağda (mDNS, [AdbDiscovery]) aranır; bulunan port kayıtlıdan farklı ve bağlantı kabul ediyorsa
     * o döner, yoksa null (çağıran eski "ADB kapalı" yoluna, eşleşme gerekiyorsa var olan eşleme akışına düşer). Windows'taki
     * AdbWireless.FollowPortAsync ve Mac/iPhone'daki AdbDiscovery.followPort ile aynı kural.
     */
    fun followPort(saved: Int, reachable: (Int) -> Boolean, discover: () -> Int?): Int? {
        val found = discover()?.takeIf { it in 1..65535 && it != saved } ?: return null
        return found.takeIf(reachable)
    }

    /** Günlük satırı (dört platformda aynı). */
    fun portChangedLine(old: Int, new: Int): String = "kablosuz hata ayıklama portu değişti: $old → $new"

    /** Kablosuz sekmeye geçerken adresteki port bırakılır (kablosuz hata ayıklamanın portu farklıdır, TV'den yazılır). */
    fun hostOnly(address: String): String {
        val trimmed = address.trim()
        val colon = trimmed.lastIndexOf(':')
        if (colon <= 0 || trimmed.count { it == ':' } != 1) return trimmed
        return if (trimmed.substring(colon + 1).all { it.isDigit() }) trimmed.substring(0, colon) else trimmed
    }
}
