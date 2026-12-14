// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile

import com.couchsubs.mobile.account.MeasurementPolicy
import com.couchsubs.mobile.packs.PackDownloadException
import com.couchsubs.mobile.packs.PackServer
import com.couchsubs.mobile.packs.PackStore
import com.couchsubs.mobile.packs.RemotePack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class MeasurementPolicyTest {
    @Test
    fun usageDataSwitchControlsEverything() {
        val off = MeasurementPolicy.flags(usageData = false, welcomeSeen = true)
        assertFalse(off.analyticsCollection)
        assertFalse(off.crashReports)
        assertFalse(off.metaEvents)

        val on = MeasurementPolicy.flags(usageData = true, welcomeSeen = true)
        assertTrue(on.analyticsCollection)
        assertTrue(on.crashReports)
        assertTrue(on.metaEvents)
    }

    @Test
    fun metaEventsWaitForWelcome() {
        val flags = MeasurementPolicy.flags(usageData = true, welcomeSeen = false)
        assertTrue(flags.analyticsCollection)
        assertFalse(flags.metaEvents)
    }
}

class PackStoreTest {
    private class FakeServer(var packs: List<RemotePack>, val files: MutableMap<String, ByteArray>) : PackServer {
        val downloads = mutableListOf<String>()
        var status: Int? = null
        /** GET /v1/known; null: alınamadı. */
        var known: List<RemotePack>? = null
        override fun list() = packs
        override fun known() = known
        override fun download(id: String): ByteArray {
            status?.let { throw PackDownloadException(it, "HTTP $it") }
            downloads.add(id)
            return files[id] ?: throw PackDownloadException(404, "missing")
        }
    }

    private fun remote(id: String, data: ByteArray, version: Long = 1) = RemotePack(id, id.uppercase(), version, PackStore.sha256(data), data.size.toLong(), 1)

    private val gta = "gta".toByteArray()
    private val rdr = "rdr".toByteArray()

    @Test
    fun downloadsVerifiesAndReusesPacks() {
        val dir = Files.createTempDirectory("packs").toFile()
        var now = 1_000L
        val server = FakeServer(listOf(remote("gta-v", gta), remote("rdr2", rdr)), mutableMapOf("gta-v" to gta, "rdr2" to rdr))
        val store = PackStore(dir, server, { now })
        assertEquals(listOf("gta-v", "rdr2"), store.refresh().downloaded)
        assertEquals(setOf("gta-v.json.gz", "rdr2.json.gz"), store.files().map { it.name }.toSet())
        // Haftası dolmadan sunucuya bakılmaz.
        now += 60_000
        assertTrue(store.refresh().skipped)
        // Zorla yenilemede aynı sürüm yeniden inmez.
        assertEquals(emptyList<String>(), store.refresh(force = true).downloaded)
        assertEquals(listOf("gta-v", "rdr2"), server.downloads)
    }

    /** Bilinen satır kümeleri kendi listesinden iner; o liste alınamazsa inmiş küme kalır, sunucudan kalkınca silinir. */
    @Test
    fun knownLinesSetsComeFromTheirOwnList() {
        val dir = Files.createTempDirectory("packs").toFile()
        val set = "set".toByteArray()
        val stray = "stray".toByteArray()
        val server = FakeServer(listOf(remote("gta-v", gta), remote("other-known", stray)),
            mutableMapOf("gta-v" to gta, "other-known" to stray, "gta-6-known" to set))
        server.known = listOf(remote("gta-6-known", set))
        val store = PackStore(dir, server, { 1_000L })
        assertEquals(setOf("gta-v", "gta-6-known"), store.refresh().downloaded.toSet())
        assertFalse(File(dir, "other-known.json.gz").exists())

        server.known = null
        assertEquals(emptyList<String>(), store.refresh(force = true).removed)
        assertTrue(File(dir, "gta-6-known.json.gz").isFile)
        assertEquals(setOf("gta-v", "gta-6-known"), store.installed().map { it.id }.toSet())

        server.known = emptyList()
        assertEquals(listOf("gta-6-known"), store.refresh(force = true).removed)
        assertFalse(File(dir, "gta-6-known.json.gz").exists())
        assertTrue(File(dir, "gta-v.json.gz").isFile)
    }

    /** "Yeni bir paket geldiğinde": ilk indirme bildirilmez, sonraki yeni ya da güncellenen paket bildirilir (iPhone ile aynı). */
    @Test
    fun onlyLaterDownloadsAreAnnounced() {
        val dir = Files.createTempDirectory("packs").toFile()
        var now = 1_000L
        val server = FakeServer(listOf(remote("gta-v", gta)), mutableMapOf("gta-v" to gta, "rdr2" to rdr))
        val store = PackStore(dir, server, { now })
        val first = store.refresh()
        assertTrue(first.firstCheck)
        assertFalse(com.couchsubs.mobile.packs.PackNotice.shouldNotify(true, first.firstCheck, first.downloadedPacks.size, appVisible = false))
        server.packs = listOf(remote("gta-v", gta), remote("rdr2", rdr))
        now += PackStore.REFRESH_INTERVAL_MS + 1
        val later = store.refresh()
        assertFalse(later.firstCheck)
        assertEquals(listOf("RDR2"), later.downloadedPacks.map { it.title })
        assertTrue(com.couchsubs.mobile.packs.PackNotice.shouldNotify(true, later.firstCheck, later.downloadedPacks.size, appVisible = false))
        assertFalse(com.couchsubs.mobile.packs.PackNotice.shouldNotify(false, later.firstCheck, later.downloadedPacks.size, appVisible = false))
        assertFalse(com.couchsubs.mobile.packs.PackNotice.shouldNotify(true, later.firstCheck, later.downloadedPacks.size, appVisible = true))
        assertEquals("A, B, C +2", com.couchsubs.mobile.packs.PackNotice.titles(listOf("A", "B", "C", "D", "E")))
    }

    @Test
    fun weeklyRefreshUpdatesChangedAndRemovesDroppedPacks() {
        val dir = Files.createTempDirectory("packs").toFile()
        var now = 1_000L
        val server = FakeServer(listOf(remote("gta-v", gta), remote("rdr2", rdr)), mutableMapOf("gta-v" to gta, "rdr2" to rdr))
        val store = PackStore(dir, server, { now })
        store.refresh()
        val newGta = "gta v2".toByteArray()
        server.files["gta-v"] = newGta
        server.packs = listOf(remote("gta-v", newGta, version = 2))
        now += PackStore.REFRESH_INTERVAL_MS
        val result = store.refresh()
        assertEquals(listOf("gta-v"), result.downloaded)
        assertEquals(listOf("rdr2"), result.removed)
        assertEquals("gta v2", File(dir, "gta-v.json.gz").readText())
        assertFalse(File(dir, "rdr2.json.gz").exists())
        assertEquals(2L, store.installed().single().version)
    }

    @Test
    fun corruptDownloadIsNeverInstalled() {
        val dir = Files.createTempDirectory("packs").toFile()
        val server = FakeServer(listOf(remote("gta-v", gta)), mutableMapOf("gta-v" to "tampered".toByteArray()))
        val store = PackStore(dir, server)
        assertEquals(emptyList<String>(), store.refresh().downloaded)
        assertTrue(store.files().isEmpty())
        assertFalse(File(dir, "gta-v.json.gz").exists())
        // Kontrol zamanı ilerlemez: sonraki açılışta yeniden denenir.
        server.files["gta-v"] = gta
        assertEquals(listOf("gta-v"), store.refresh().downloaded)
    }

    @Test
    fun rateLimitedDownloadKeepsTheOldVersionAndRetries() {
        val dir = Files.createTempDirectory("packs").toFile()
        var now = 1_000L
        val server = FakeServer(listOf(remote("gta-v", gta)), mutableMapOf("gta-v" to gta))
        val store = PackStore(dir, server, { now })
        store.refresh()
        val newGta = "gta v2".toByteArray()
        server.files["gta-v"] = newGta
        server.packs = listOf(remote("gta-v", newGta, version = 2))
        server.status = 429
        now += PackStore.REFRESH_INTERVAL_MS
        assertEquals(emptyList<String>(), store.refresh().downloaded)
        assertEquals("gta", File(dir, "gta-v.json.gz").readText())
        // Kontrol zamanı ilerlemedi: sınır kalkınca hemen yeniden denenir.
        server.status = null
        now += 1000
        assertEquals(listOf("gta-v"), store.refresh().downloaded)
    }

    @Test
    fun diskWriteFailureKeepsWorkingPackAndRetriesWithoutWaitingADay() {
        val dir = Files.createTempDirectory("packs-write-fail").toFile()
        var now = 1_000L
        val server = FakeServer(listOf(remote("gta-v", gta)), mutableMapOf("gta-v" to gta))
        val store = PackStore(dir, server, { now })
        assertEquals(listOf("gta-v"), store.refresh().downloaded)

        val updated = "updated-gta".toByteArray()
        server.packs = listOf(remote("gta-v", updated, 2))
        server.files["gta-v"] = updated
        now += PackStore.REFRESH_INTERVAL_MS + 1
        // Simulates a stale/locked staging path or a failed filesystem write.
        val staging = File(dir, "gta-v.download")
        assertTrue(staging.mkdir())
        File(staging, "blocker").writeText("occupied")

        val failed = store.refresh()
        assertEquals(listOf("gta-v"), failed.failed)
        assertTrue(failed.downloaded.isEmpty())
        assertEquals("gta", File(dir, "gta-v.json.gz").readText())
        assertEquals(-1L, store.installed().single().version)

        assertTrue(staging.deleteRecursively())
        now += 1_000L
        val retry = store.refresh()
        assertEquals(listOf("gta-v"), retry.downloaded)
        assertEquals("updated-gta", File(dir, "gta-v.json.gz").readText())
    }

    @Test
    fun manifestReplacementFailureIsReportedInsteadOfPretendingPacksWereSaved() {
        val dir = Files.createTempDirectory("packs-state-blocked").toFile()
        val state = File(dir, "packs.state")
        assertTrue(state.mkdir())
        File(state, "blocker").writeText("do not replace")

        val server = FakeServer(listOf(remote("gta-v", gta)), mutableMapOf("gta-v" to gta))
        val store = PackStore(dir, server)
        assertThrows(java.io.IOException::class.java) { store.refresh() }

        assertTrue(state.isDirectory)
        assertEquals("do not replace", File(state, "blocker").readText())
        assertTrue("failed manifest save must not look committed", store.installed().isEmpty())
    }

    @Test
    fun failedFirstDownloadRetriesWhileAnotherPackIsKept() {
        val dir = Files.createTempDirectory("packs").toFile()
        var now = 1_000L
        val existing = remote("gta-v", gta)
        val newPack = remote("rdr2", rdr)
        val server = FakeServer(listOf(existing), mutableMapOf("gta-v" to gta))
        val store = PackStore(dir, server, { now })
        store.refresh()
        val existingMetadata = store.installed().single()
        val existingFile = File(dir, "gta-v.json.gz")
        val existingContents = existingFile.readBytes()

        server.packs = listOf(existing, newPack)
        now += PackStore.REFRESH_INTERVAL_MS
        assertEquals(emptyList<String>(), store.refresh().downloaded)
        assertEquals(listOf(existingMetadata), store.installed())
        assertTrue(existingFile.readBytes().contentEquals(existingContents))

        server.files["rdr2"] = rdr
        now += 1_000L
        assertEquals(listOf("rdr2"), store.refresh(maxAgeMs = 5_000L).downloaded)
        assertEquals(setOf("gta-v", "rdr2"), store.installed().map { it.id }.toSet())
        assertEquals(existingMetadata, store.installed().first { it.id == "gta-v" })
        assertTrue(existingFile.readBytes().contentEquals(existingContents))
        assertEquals(listOf("gta-v", "rdr2", "rdr2"), server.downloads)
    }

    @Test
    fun checksumMismatchOnFirstDownloadRetriesWhileAnotherPackIsKept() {
        val dir = Files.createTempDirectory("packs").toFile()
        var now = 1_000L
        val existing = remote("gta-v", gta)
        val newPack = remote("rdr2", rdr)
        val server = FakeServer(listOf(existing), mutableMapOf("gta-v" to gta, "rdr2" to "tampered".toByteArray()))
        val store = PackStore(dir, server, { now })
        store.refresh()
        val existingMetadata = store.installed().single()
        val existingFile = File(dir, "gta-v.json.gz")
        val existingContents = existingFile.readBytes()

        server.packs = listOf(existing, newPack)
        now += PackStore.REFRESH_INTERVAL_MS
        assertEquals(emptyList<String>(), store.refresh().downloaded)
        assertEquals(listOf(existingMetadata), store.installed())
        assertTrue(existingFile.readBytes().contentEquals(existingContents))
        assertFalse(File(dir, "rdr2.json.gz").exists())

        server.files["rdr2"] = rdr
        now += 1_000L
        assertEquals(listOf("rdr2"), store.refresh(maxAgeMs = 5_000L).downloaded)
        assertEquals(existingMetadata, store.installed().first { it.id == "gta-v" })
        assertTrue(existingFile.readBytes().contentEquals(existingContents))
        assertEquals(listOf("gta-v", "rdr2", "rdr2"), server.downloads)
    }

    /**
     * #1465: değişmeyen paket her açılışta yeniden inmez; inerse nedeni günlükte yazar (yeni, güncellendi, dosya yoktu,
     * dosya bozuktu). Yerel dosya belleğe alınmadan doğrulanır.
     */
    @Test
    fun redownloadReasonsAreLogged() {
        val dir = Files.createTempDirectory("packs").toFile()
        var now = 1_000L
        val server = FakeServer(listOf(remote("gta-6", gta), remote("rdr2", rdr)), mutableMapOf("gta-6" to gta, "rdr2" to rdr))
        val store = PackStore(dir, server, { now })
        val first = store.refresh(force = true)
        assertEquals(mapOf("gta-6" to PackStore.REASON_NEW, "rdr2" to PackStore.REASON_NEW), first.reasons)
        assertEquals(listOf("Paketler güncellendi: gta-6 (yeni), rdr2 (yeni)"), first.logLines())

        // Her açılıştaki zorla yenileme: hiçbir şey inmez.
        now += 1_000
        val again = store.refresh(force = true)
        assertEquals(emptyList<String>(), again.downloaded)
        assertEquals(listOf("gta-6", "rdr2"), again.unchanged)
        assertEquals(listOf("Paketler güncel: 2 paket değişmedi"), again.logLines())
        assertEquals(listOf("gta-6", "rdr2"), server.downloads)

        // gta-6 yeni sürüm, rdr2 diskte bozulmuş: ikisi de iner, nedenleri ayrı.
        val gta10 = "gta v10".toByteArray()
        server.packs = listOf(remote("gta-6", gta10, version = 10), remote("rdr2", rdr))
        server.files["gta-6"] = gta10
        File(dir, "rdr2.json.gz").writeBytes("bozuk".toByteArray())
        val updated = store.refresh(force = true)
        assertEquals(mapOf("gta-6" to PackStore.REASON_UPDATED, "rdr2" to PackStore.REASON_CORRUPT), updated.reasons)
        assertEquals(listOf("Paketler güncellendi: gta-6 (güncellendi), rdr2 (dosya bozuktu)"), updated.logLines())

        // Dosya silinmiş ve sunucudan kalkan paket: nedenleri yazar.
        File(dir, "gta-6.json.gz").delete()
        server.packs = listOf(remote("gta-6", gta10, version = 10))
        val missing = store.refresh(force = true)
        assertEquals(listOf("Paketler güncellendi: gta-6 (dosya yoktu), rdr2 (kaldırıldı)"), missing.logLines())

        // İnemeyen paket de nedeniyle yazar.
        File(dir, "gta-6.json.gz").delete()
        server.status = 429
        assertEquals(listOf("Paketler inemedi: gta-6 (dosya yoktu)"), store.refresh(force = true).logLines())
    }

    @Test
    fun fileHashMatchesInMemoryHash() {
        val file = Files.createTempFile("pack", ".json.gz").toFile()
        val data = ByteArray(300_000) { (it * 31).toByte() }
        file.writeBytes(data)
        assertEquals(PackStore.sha256(data), PackStore.sha256(file))
    }

    @Test
    fun downloadedPacksLoadIntoTheLibrary() {
        val dir = Files.createTempDirectory("packs").toFile()
        val pack = com.couchsubs.mobile.core.Fixtures.bytes("pack-wrapped.json.gz")
        val store = PackStore(dir, FakeServer(listOf(remote("test-game", pack)), mutableMapOf("test-game" to pack)))
        store.refresh()
        val library = com.couchsubs.mobile.core.GamePackLibrary(null, store.files().first().parentFile)
        assertEquals(listOf("test-game"), library.infos.map { it.id })
        assertEquals("Yere yat!", library.find("Get Down!"))
    }

    @Test
    fun failedDownloadsAreReportedNotSwallowed() {
        // "Paketleri güncelle" hata verince ekranda yazsın diye: hangi paketin inmediği ve ağ hatası olup olmadığı döner.
        val dir = Files.createTempDirectory("packs").toFile()
        val server = FakeServer(listOf(remote("gta-6", gta), remote("gta-v", rdr)), mutableMapOf("gta-v" to rdr))
        val store = PackStore(dir, server)
        val missing = store.refresh(force = true)
        assertEquals(listOf("gta-v"), missing.downloaded)
        assertEquals(listOf("gta-6"), missing.failed)
        assertFalse(missing.offline)
        assertEquals(Services.PackStatus.FAILED, Services.packStatus(missing))

        val offline = object : PackServer {
            override fun list() = server.packs
            override fun download(id: String): ByteArray = throw PackDownloadException(null, "network")
        }
        val result = PackStore(Files.createTempDirectory("packs").toFile(), offline).refresh(force = true)
        assertEquals(listOf("gta-6", "gta-v"), result.failed)
        assertTrue(result.offline)
        assertEquals(Services.PackStatus.OFFLINE, Services.packStatus(result))

        server.files["gta-6"] = gta
        val fixed = store.refresh(force = true)
        assertEquals(listOf("gta-6"), fixed.downloaded)
        assertEquals(Services.PackStatus.READY, Services.packStatus(fixed))
    }

    @Test
    fun packsAlreadyBundledAreNotDownloadedAgain() {
        // Sunucudaki gibi: uygulamayla gelen paket (gta-v) sunucuda aynı özetle durur, yeni paket (gta-6) yalnız sunucuda.
        // Eskiden ilk açılışta bütün paketler iniyor, GTA 6 sırasını onların arkasında bekliyordu.
        val dir = Files.createTempDirectory("packs").toFile()
        var now = 1_000L
        val server = FakeServer(listOf(remote("gta-6", gta), remote("gta-v", rdr)), mutableMapOf("gta-6" to gta, "gta-v" to rdr))
        val store = PackStore(dir, server, { now }, bundledHashes = { mapOf("gta-v" to PackStore.sha256(rdr)) })
        val result = store.refresh(force = true)
        assertEquals(listOf("gta-6"), result.downloaded)
        assertEquals(listOf("gta-6"), server.downloads)
        assertEquals(Services.PackStatus.READY, Services.packStatus(result))
        assertEquals(setOf("gta-6.json.gz"), store.files().map { it.name }.toSet())
        // Sunucudaki sürüm değişince (uygulamadakinden yeni) iner.
        val newer = "gta v2".toByteArray()
        server.files["gta-v"] = newer
        server.packs = listOf(remote("gta-6", gta), remote("gta-v", newer, version = 2))
        assertEquals(listOf("gta-v"), store.refresh(force = true).downloaded)
        // Sunucu uygulamadakine dönerse inmiş kopya silinir, uygulamayla gelen kullanılır.
        server.packs = listOf(remote("gta-6", gta), remote("gta-v", rdr))
        store.refresh(force = true)
        assertFalse(File(dir, "gta-v.json.gz").exists())
        assertEquals(listOf("gta-6"), store.installed().map { it.id })
        // Süresi dolmadan yeniden bakılmaz.
        now += 60_000
        assertTrue(store.refresh().skipped)
    }

    @Test
    fun allBundledStillRemembersTheCheck() {
        val dir = Files.createTempDirectory("packs").toFile()
        var now = 1_000L
        val server = FakeServer(listOf(remote("gta-v", rdr)), mutableMapOf("gta-v" to rdr))
        val store = PackStore(dir, server, { now }, bundledHashes = { mapOf("gta-v" to PackStore.sha256(rdr)) })
        assertTrue(store.refresh(force = true).downloaded.isEmpty())
        now += 60_000
        // Liste boş kalsa da günde bir bakılır (her oyun değişiminde sunucuya gidilmez).
        assertTrue(store.refresh().skipped)
        assertTrue(server.downloads.isEmpty())
    }

    @Test
    fun packListErrorsMapToStatus() {
        assertEquals(Services.PackStatus.OFFLINE, Services.packStatus(PackDownloadException(null, "network")))
        assertEquals(Services.PackStatus.FAILED, Services.packStatus(PackDownloadException(503, "HTTP 503")))
        assertEquals(Services.PackStatus.FAILED, Services.packStatus(IllegalStateException("bad")))
    }

    @Test
    fun catalogShowsServerPacksNotYetDownloaded() {
        val local = listOf(com.couchsubs.mobile.core.GamePackLibrary.Info("gta-v", "Grand Theft Auto V", 190_566, true))
        val remote = listOf(RemotePack("gta-6", "Grand Theft Auto VI", 5, "a".repeat(64), 4_073_079, 86_973),
            RemotePack("gta-v", "Grand Theft Auto V", 1, "b".repeat(64), 8_165_110, 190_566))
        val catalog = Services.merge(local, remote)
        assertEquals(listOf("gta-v" to true, "gta-6" to false), catalog.map { it.id to it.installed })
    }
}
