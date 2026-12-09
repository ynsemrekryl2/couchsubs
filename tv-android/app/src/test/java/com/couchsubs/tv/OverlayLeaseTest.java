// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Katman açıkken süreç öldürülünce yeniden başlatma ve "overlay lost" satırı (#1757, CS-WEQ5RY). */
public class OverlayLeaseTest {
    private static final class Memory implements OverlayLease.Store {
        String value = "";
        @Override public String read() { return value; }
        @Override public void write(String value) { this.value = value; }
    }

    private static final String PARAMS = "{\"server\":\"http://192.168.1.40:8787\",\"hdmi\":2}";

    @Test
    public void killedOverlayIsReportedOnceAndRestartsWithLastAddress() {
        Memory store = new Memory();
        OverlayLease lease = new OverlayLease(store);
        lease.opened("{\"server\":\"http://192.168.1.30:8787\"}", 1_000_000);
        lease.update(PARAMS);
        // Süreç öldürüldü (onDestroy yok): kayıt kalır, sistem servisi yeniden başlatır.
        OverlayLease after = new OverlayLease(store);
        assertTrue(after.open());
        assertEquals(PARAMS, after.params());
        assertEquals("overlay lost (process killed, open 95s, restarted)", after.takeLost(1_095_500, "restarted"));
        assertNull(after.takeLost(1_100_000, "app opened"));
        assertFalse(after.open());
    }

    @Test
    public void closedOverlayIsNotRestartedOrReported() {
        Memory store = new Memory();
        OverlayLease lease = new OverlayLease(store);
        lease.opened(PARAMS, 1_000);
        // Kullanıcı katmanı kapattı / boşta kapandı / CouchSubs kapattı: onDestroy kaydı siler.
        lease.closed();
        assertFalse(lease.open());
        assertEquals("", lease.params());
        assertNull(lease.takeLost(5_000, "restarted"));
    }

    @Test
    public void updateWithoutOpenOverlayDoesNothingAndBrokenRecordIsIgnored() {
        Memory store = new Memory();
        OverlayLease lease = new OverlayLease(store);
        lease.update(PARAMS);
        assertFalse(lease.open());
        store.value = "bozuk|x";
        assertFalse(lease.open());
        assertNull(lease.takeLost(1, "app opened"));
    }

    @Test
    public void emptyUpdateKeepsLastAddress() {
        Memory store = new Memory();
        OverlayLease lease = new OverlayLease(store);
        lease.opened(PARAMS, 0);
        lease.update("");
        assertEquals(PARAMS, lease.params());
    }
}
