// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Yanlış hesapla girip "Yeniden giriş yap"la başka hesaba geçen kullanıcı: eski hesabın PS5 eşleşmesi (kayıt anahtarı o
 * hesaba bağlı) ve giriş şifresi silinir, PS5 yeni hesapla yeniden eşlenir (iPhone/Mac/Windows testleriyle aynı durumlar).
 */
class PsnAccountSwitchTest {
    private val main = ByteArray(8) { 9 }
    private val second = ByteArray(8) { 1 }

    @Test
    fun anotherAccountDropsPairingAndPasscode() {
        assertTrue(PsnAccountSwitch.dropsPairing(main, second, hasConsole = true, hasPasscode = false))
        assertTrue(PsnAccountSwitch.dropsPairing(main, second, hasConsole = false, hasPasscode = true))
    }

    @Test
    fun sameAccountOrFirstSignInKeepsEverything() {
        assertFalse(PsnAccountSwitch.dropsPairing(main, main.copyOf(), hasConsole = true, hasPasscode = true))
        assertFalse(PsnAccountSwitch.dropsPairing(null, second, hasConsole = true, hasPasscode = true))
        assertFalse(PsnAccountSwitch.dropsPairing(main, second, hasConsole = false, hasPasscode = false))
    }
}
