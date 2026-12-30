package com.pureflow.core

import java.io.File
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class MoveTest {
    private val dir = Files.createTempDirectory("pureflow").toFile()
    private val old = FakeGitHub(File(dir, "old").also { it.mkdirs() }, seed() + ("README.md" to "old"))
    private val new = FakeGitHub(File(dir, "new").also { it.mkdirs() }, null, "shop/data", "new-key")

    @AfterTest fun stop() { old.close(); new.close(); dir.deleteRecursively() }

    /** A phone with everything the app would keep for it. */
    private inner class Phone(val name: String) {
        private val keys = IdVault.create()
        val publicKey = keys.first.publicKey
        val file = File(dir, "$name.json")
        var address = Address("o/data", "main", "token")
        var followed: String? = null
        var online = true
        var engine = start()

        fun hub() = if (address.repo == "o/data") old else new
        fun start(): SyncEngine = SyncEngine(
            GitHubRemote(address.repo, address.branch, address.token, if (online) hub().url else "http://127.0.0.1:1"), file, retryDelay = { 5L * it },
            follow = { move ->
                move.takeIf { it.id != followed }?.addressFor(name, keys.second)?.let { next ->
                    Follow(GitHubRemote(next.repo, next.branch, next.token, (if (next.repo == "o/data") old else new).url)) { address = next; followed = move.id }
                }
            },
        )
        fun restart(online: Boolean = true) = apply { this.online = online; engine = start() }
        val state get() = engine.state.value
        val db get() = state.db
    }

    private fun target() = GitHubRemote.connect("shop/data", "new-key", new.url)
    private fun move(to: Address, vararg phones: Phone, by: String = "admin") = Move.create(id(), by, AT, to, phones.associate { it.name to it.publicKey })
    private suspend fun Phone.moveAll(vararg phones: Phone) = target().let { engine.moveTo(it, move(it.address, this, *phones)); assertTrue(engine.sync()) }

    @Test fun `every phone follows, and saves go only to the new place`() = runBlocking {
        val admin = Phone("a"); val office = Phone("b"); admin.engine.sync(); office.engine.sync()
        val before = admin.db.files
        admin.moveAll(office)
        assertEquals("shop/data", admin.address.repo)
        assertEquals(before, admin.db.files - Folders.MOVE)
        assertTrue(office.engine.sync()); assertEquals(Address("shop/data", "main", "new-key"), office.address)
        val oldLog = old.log()
        assertEquals(SaveResult.SAVED, office.engine.submit(invoice(qty = 2)))
        assertEquals(oldLog, old.log()); assertEquals("office|New invoice (office)", new.log().first())
        admin.engine.sync(); assertEquals(8, admin.db.stock("p1"))
        assertTrue(office.restart().engine.sync()); assertEquals(8, office.db.stock("p1"))
        assertTrue(new.remote().history(java.time.Instant.EPOCH).filter { it.isWork }.none { it.what.startsWith("Copy") })
    }

    @Test fun `the new key is not readable in the old place`() = runBlocking {
        val admin = Phone("a"); val stranger = Phone("x"); admin.engine.sync(); admin.moveAll()
        val files = old.remote().pull(null).files
        assertTrue(files.values.none { "new-key" in it })
        val moved = Move.of(files)!!
        assertNull(moved.copy(to = mapOf("x" to moved.to.getValue("a"))).addressFor("x", "k:" + "AAAA"))
        stranger.engine.sync()
        assertContains(stranger.state.accessProblem!!, "new setup code"); assertEquals("o/data", stranger.address.repo)
    }

    @Test fun `a phone that was offline during the move sends its saves to the new place`() = runBlocking {
        val admin = Phone("a"); val office = Phone("b"); admin.engine.sync(); office.engine.sync()
        office.restart(online = false)
        assertEquals(SaveResult.WAITING, office.engine.submit(invoice(qty = 3)))
        admin.moveAll(office)
        assertTrue(office.restart().engine.sync())
        assertTrue(office.state.pending.isEmpty()); admin.engine.sync(); assertEquals(7, admin.db.stock("p1"))
        assertEquals(10, Db(old.remote().pull(null).files).stock("p1"))
    }

    @Test fun `a save that slips in during the copy is copied too`() = runBlocking {
        val admin = Phone("a"); val office = Phone("b"); admin.engine.sync(); office.engine.sync()
        old.beforeRefUpdate = { runBlocking { office.engine.submit(invoice(qty = 4)) } }
        admin.moveAll(office)
        assertEquals(6, admin.db.stock("p1")); assertEquals(1, admin.db.invoices.size)
    }

    @Test fun `a save caught by the move while being sent goes to the new place`() = runBlocking {
        val admin = Phone("a"); val office = Phone("b"); admin.engine.sync(); office.engine.sync()
        old.beforeRefUpdate = { runBlocking { admin.moveAll(office) } }
        assertEquals(SaveResult.SAVED, office.engine.submit(invoice(qty = 1)))
        assertEquals("shop/data", office.address.repo)
        admin.engine.sync(); assertEquals(9, admin.db.stock("p1"))
        assertEquals(10, Db(old.remote().pull(null).files).stock("p1"))
    }

    @Test fun `a phone stays where it is until it can open the new place`() = runBlocking {
        val admin = Phone("a"); val office = Phone("b"); admin.engine.sync(); office.engine.sync(); admin.moveAll(office)
        new.status = 500
        assertFalse(office.engine.sync()); assertEquals("o/data", office.address.repo); assertTrue(office.state.offline)
        assertEquals(SaveResult.WAITING, office.engine.submit(invoice(qty = 1)))
        new.status = null
        assertTrue(office.engine.sync()); assertEquals("shop/data", office.address.repo); assertEquals(9, office.db.stock("p1"))
    }

    @Test fun `a broken copy changes nothing and can be repeated`() = runBlocking {
        val admin = Phone("a"); val office = Phone("b"); admin.engine.sync(); office.engine.sync()
        val target = target()
        // The copy is complete, but the connection breaks before the announcement is accepted.
        old.refuseRefUpdate = true
        assertFails { admin.engine.moveTo(target, move(target.address, admin, office)) }
        old.refuseRefUpdate = false
        assertNull(Move.of(old.remote().pull(null).files))
        assertEquals("o/data", admin.address.repo); assertEquals(SaveResult.SAVED, office.engine.submit(invoice(qty = 5)))
        new.refuseRefUpdate = true
        assertFails { admin.engine.moveTo(target, move(target.address, admin, office)) }
        new.refuseRefUpdate = false
        assertNull(Move.of(old.remote().pull(null).files))
        office.engine.submit(invoice(qty = 1))
        admin.moveAll(office); assertEquals(4, admin.db.stock("p1"))
    }

    @Test fun `a repository that holds other data is refused`() = runBlocking {
        val admin = Phone("a"); admin.engine.sync(); admin.moveAll()
        val other = FakeGitHub(File(dir, "other").also { it.mkdirs() }, seed(3), "x/other")
        other.use {
            val target = GitHubRemote.connect("x/other", "token", it.url)
            assertContains(assertFailsWith<RuleException> { admin.engine.moveTo(target, move(target.address, admin)) }.message!!, "already holds data")
            assertEquals(1, it.log().size)
        }
        assertTrue(admin.engine.sync())
    }

    @Test fun `only the engineering admin can move the data`() = runBlocking {
        val owner = Phone("a"); owner.engine.sync(); val target = target()
        assertFailsWith<RuleException> { owner.engine.moveTo(target, move(target.address, owner, by = "owner")) }
        assertNull(Move.of(old.remote().pull(null).files))
    }

    @Test fun `problems with the repository or key are explained`() {
        fun problem(repo: String = "shop/data", key: String = "new-key") = assertFailsWith<AccessException> { GitHubRemote.connect(repo, key, new.url) }.message!!
        assertContains(problem(key = "wrong"), "does not accept this key")
        new.public = true; assertContains(problem(), "is public"); new.public = false
        new.readOnly = true; assertContains(problem(), "not save"); new.readOnly = false
        target(); new.readOnly = true; assertContains(problem(), "not save")
    }

    @Test fun `a new key reaches all phones except the lost one`() = runBlocking {
        val admin = Phone("a"); val office = Phone("b"); val lost = Phone("c")
        for (p in listOf(admin, office, lost)) p.engine.sync()
        old.extraToken = "second-key"
        val target = GitHubRemote.connect("o/data", "second-key", old.url)
        admin.engine.moveTo(target, move(target.address, admin, office)); assertTrue(admin.engine.sync())
        assertTrue(office.engine.sync()); assertTrue(lost.engine.sync())
        assertEquals(listOf("second-key", "second-key", "token"), listOf(admin, office, lost).map { it.address.token })
        assertEquals(SaveResult.SAVED, office.engine.submit(invoice(qty = 1)))
    }

    @Test fun `a new setup code after the move keeps unsent saves, any other one does not`() = runBlocking {
        val admin = Phone("a"); val office = Phone("b"); admin.engine.sync(); office.engine.sync()
        admin.moveAll()
        assertEquals(SaveResult.WAITING, office.engine.submit(invoice(qty = 2)))
        SyncEngine.changePlace(office.file); office.address = Address("shop/data", "main", "new-key")
        assertTrue(office.restart().engine.sync()); assertEquals(8, office.db.stock("p1")); assertTrue(office.state.pending.isEmpty())
        SyncEngine.changePlace(office.file); assertFalse(office.file.exists())
    }

    @Test fun `large copies are split and arrive complete`() = runBlocking {
        val admin = Phone("a"); admin.engine.sync()
        val big = "വെ".repeat(400_000)
        repeat(3) { i -> old.remote().let { r -> r.commit(r.pull(null), mapOf("data/id-cards/u$i.json" to "\"$i$big\""), "x", "admin") } }
        new.calls.clear(); admin.moveAll()
        assertTrue(new.calls.count { it == "POST /git/trees" } >= 2)
        assertTrue(admin.db.files.getValue("data/id-cards/u2.json").endsWith("$big\""))
    }

    @Test fun `repository names are read from links too`() {
        for (text in listOf("shop/data", " https://github.com/shop/data/ ", "github.com/shop/data.git")) assertEquals("shop/data", Address.repoName(text))
        assertNull(Address.repoName("shop"))
    }
}
