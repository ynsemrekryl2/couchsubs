// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.settings

/**
 * PSN'e başka bir hesapla yeniden girildi mi. PS5 kayıt anahtarı PS5'te onu eşleyen hesaba bağlıdır: yanlışlıkla ana hesapla
 * girip "Yeniden giriş yap"la ikinci hesaba geçen kullanıcıda eskiden yalnız hesap kimliği değişiyor, bağlantı eski hesabın
 * eşleşmesiyle sürüyordu. Kimlik değiştiyse ve eşleşme ya da giriş şifresi varsa ikisi de silinir, PS5 yeniden eşlenir.
 * Aynı hesapla yeniden girişte ya da ilk girişte hiçbir şey silinmez (iPhone/Mac adoptAccountId, Windows AdoptAccountId).
 */
object PsnAccountSwitch {
    fun dropsPairing(previous: ByteArray?, next: ByteArray, hasConsole: Boolean, hasPasscode: Boolean): Boolean =
        previous != null && !previous.contentEquals(next) && (hasConsole || hasPasscode)
}
