package com.pureflow.core

import java.io.File
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class PhotoAndBackupTest {
    private val dir: File = Files.createTempDirectory("pf").toFile()
    private fun folder(name: String) = File(dir, name).apply { mkdirs() }
    private fun phone(hub: FakeGitHub, name: String) = SyncEngine(hub.remote(), File(dir, "$name.json"), retryDelay = { 1 }, outbox = File(dir, "$name-out"), photoCache = File(dir, "$name-cache"))
    @AfterTest fun clean() { dir.deleteRecursively() }

    @Test fun `a photo taken offline reaches the other phones and stays out of their sync`() = runBlocking {
        FakeGitHub(folder("a"), seed()).use { hub ->
            val a = phone(hub, "a"); val b = phone(hub, "b"); a.sync(); val r = request(technician = "t1"); a.submit(r)
            hub.status = 500; assertEquals(SaveResult.WAITING, a.addPhoto(AddJobPhoto("ph", "kiran", AT, r.id, false), "cGljdHVyZQ=="))
            assertEquals("cGljdHVyZQ==", a.photo("ph")); hub.status = null
            assertTrue(a.sync()); assertTrue(b.sync())
            assertEquals("ph", b.state.value.db.job(r.id).photos.single().id); assertEquals("cGljdHVyZQ==", b.photo("ph")); assertNull(b.photo("other"))
            assertTrue(b.state.value.db.files.keys.none { "photos" in it }); assertEquals(0, File(dir, "a-out").list()!!.size)
        }
    }

    @Test fun `photos from two phones at once are all kept`() = runBlocking {
        FakeGitHub(folder("a"), seed()).use { hub ->
            hub.remote().savePhotos(mapOf("x" to "1")); hub.beforeRefUpdate = { hub.remote().savePhotos(mapOf("y" to "2")) }
            hub.remote().savePhotos(mapOf("z" to "3")); assertEquals(listOf("1", "2", "3"), listOf("x", "y", "z").map { hub.remote().photo(it) })
        }
    }

    @Test fun `nightly backups keep every night and one can be restored`() = runBlocking {
        FakeGitHub(folder("a"), seed()).use { live -> FakeGitHub(folder("b"), null, "o/backup").use { store ->
            val a = phone(live, "a"); a.sync(); val r = request(technician = "t1"); a.submit(r); a.addPhoto(AddJobPhoto("ph", "kiran", AT, r.id, false), "cA==")
            val target = GitHubRemote.connect("o/backup", "token", store.url)
            a.backUpTo(target, "admin"); a.submit(invoice()); a.backUpTo(target, "admin"); a.backUpTo(target, "admin")
            val nights = target.versions(); assertEquals(2, nights.size); assertEquals("cA==", target.photo("ph"))
            assertFailsWith<RuleException> { a.restore(target.filesAt(nights.last()), "owner") }
            a.restore(target.filesAt(nights.last()), "admin"); assertTrue(a.state.value.db.invoices.isEmpty()); assertTrue(r.id in a.state.value.db.requests)
            val b = phone(live, "b"); b.sync(); assertEquals(a.state.value.db.files, b.state.value.db.files)
            assertFailsWith<RuleException> { a.backUpTo(live.remote(), "admin") }
            assertFailsWith<RuleException> { a.backUpTo(FakeGitHub(folder("c"), seed(), "o/other").remote(), "admin") }
            Unit
        } }
    }

    @Test fun `a move takes the photos along, also when there are many`() = runBlocking {
        FakeGitHub(folder("a"), seed()).use { old -> FakeGitHub(folder("b"), null, "o/new").use { new ->
            val a = phone(old, "a"); a.sync(); old.remote().savePhotos((1..25).associate { "p$it" to "text$it" })
            val target = GitHubRemote.connect("o/new", "token", new.url)
            a.moveTo(target, Move.create("m", "admin", AT, target.address, emptyMap())); assertEquals("text25", target.photo("p25")); assertEquals("text1", target.photo("p1"))
        } }
    }

    @Test fun `data volume counts every file once, and photos separately`() = runBlocking {
        FakeGitHub(folder("a"), seed()).use { hub ->
            assertEquals(OnlineVolume(0, 0, 12), hub.remote().volume())
            hub.remote().savePhotos(mapOf("x" to "12345", "y" to "123")); assertEquals(OnlineVolume(2, 8, 12), hub.remote().volume())
        }
        val files = seed() + ("data/new-kind/1.json" to "വെ"); val rows = DataVolume.rows(files)
        assertEquals(files.size, rows.sumOf { it.files }); assertEquals(files.values.sumOf { it.encodeToByteArray().size.toLong() }, rows.sumOf { it.bytes })
        assertEquals(VolumeRow("Settings and other", 1, 6), rows.single { it.label == "Settings and other" })
        assertEquals("Phones and logins" to 5, DataVolume.fullestFolder(files))
        assertEquals(listOf("900 bytes", "2 KB", "1.5 MB", "2.00 GB"), listOf(900L, 2_100L, 1_572_864L, 2_147_483_648L).map(DataVolume::size))
    }
}
