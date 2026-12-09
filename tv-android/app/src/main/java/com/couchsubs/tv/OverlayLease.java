// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.tv;

/**
 * Katmanın açık olduğu kaydı (#1757, CS-WEQ5RY). Katman açıkken TV süreci arka planda sessizce öldürülüyordu: "overlay
 * remove" satırı yoktu, sonraki açılışta yalnız "exit intent (keeper, not running)" görünüyordu ve altyazı gelmiyordu.
 * Pencere açılınca kayıt yazılır (açılış anı ve son bilinen telefon/bilgisayar adresi parametreleri), olağan kapanışta
 * (kullanıcı katmanı kapattı, boşta kapandı, CouchSubs kapattı) silinir. Süreç öldürülünce kayıt kalır: sistem servisi
 * yeniden başlatınca (START_STICKY, Intent yok) son parametrelerle katman yeniden açılır ve ilk açılışta (servis ya da
 * ekran) "overlay lost" satırı bir kez TV olaylarına (telefon/bilgisayar günlüğüne) yazılır. Kayıt yoksa yeniden
 * başlatılan servis sessizce kapanır (kullanıcı kapatmıştı ya da ekran kaydı zaten tükettiyse).
 */
final class OverlayLease {
    interface Store {
        String read();
        void write(String value);
    }

    private final Store store;

    OverlayLease(Store store) { this.store = store; }

    /** Pencere açıldı. */
    void opened(String params, long now) { store.write(now + "|" + (params == null ? "" : params)); }

    /** Yeni adres geldi: kayıt açıksa son parametreler güncellenir. */
    void update(String params) {
        if (params == null || params.isEmpty()) return;
        long at = openedAt();
        if (at >= 0) store.write(at + "|" + params);
    }

    /** Katman olağan biçimde kapandı. */
    void closed() { store.write(""); }

    /** Kayıt açık mı (katman açıkken süreç öldürüldü). */
    boolean open() { return openedAt() >= 0; }

    /** Son bilinen parametreler (kayıt yoksa boş). */
    String params() {
        String value = store.read();
        int bar = value == null ? -1 : value.indexOf('|');
        return bar < 0 || openedAt() < 0 ? "" : value.substring(bar + 1);
    }

    /**
     * Kayıt açıksa "overlay lost (process killed, open Ns, how)" döner ve kayıt silinir; değilse null. [how]: ne oldu
     * ("restarted", "app opened").
     */
    String takeLost(long now, String how) {
        long at = openedAt();
        if (at < 0) return null;
        store.write("");
        long seconds = Math.max(0, (now - at) / 1000);
        return "overlay lost (process killed, open " + seconds + "s, " + how + ")";
    }

    private long openedAt() {
        String value = store.read();
        if (value == null) return -1;
        int bar = value.indexOf('|');
        if (bar <= 0) return -1;
        try {
            return Long.parseLong(value.substring(0, bar));
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
