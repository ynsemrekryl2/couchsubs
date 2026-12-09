// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.tv.lg

/**
 * LG kurulum düğmesi ("Kur ve aç") neden basılamıyor: düğme pasifken altında bu neden yazılır (#1788). Kullanıcı
 * düğmenin neden basılmadığını göremiyordu; en sık neden seçili adres için kayıtlı LG anahtarı olmaması (anahtar adrese
 * bağlı: TV'nin adresi değişince, geliştirici modu yenilenince ya da uygulama yeniden kurulunca parola yeniden gerekir).
 * iPhone/Mac'te CouchSubsCore `LGInstallBlock` aynı kuralı uygular.
 */
enum class LgInstallBlock {
    /** Kurulum sürüyor: ilerleme zaten görünür, not yazılmaz. */
    WORKING,
    /** TV seçilmedi, adres yazılmadı. */
    NO_ADDRESS,
    /** Yazılan adres telefonun kendisi. */
    PHONE_ADDRESS,
    /** Passphrase yazılmadı ve bu adres için kayıtlı anahtar yok. */
    PASSPHRASE;

    companion object {
        /** Düğme basılabiliyorsa null. Sıra düğmenin pasif koşullarıyla aynı. */
        fun reason(working: Boolean, host: String, isPhoneAddress: Boolean, passphrase: String, hasKey: Boolean): LgInstallBlock? = when {
            working -> WORKING
            host.isBlank() -> NO_ADDRESS
            isPhoneAddress -> PHONE_ADDRESS
            passphrase.isBlank() && !hasKey -> PASSPHRASE
            else -> null
        }
    }
}
