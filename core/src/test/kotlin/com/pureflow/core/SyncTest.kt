package com.pureflow.core

import java.io.File
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking

class SyncTest {
    private val dir = Files.createTempDirectory("pureflow").toFile()
    private val hub = FakeGitHub(File(dir, "repo").also { it.mkdirs() }, seed(filters = 10))
    private var phones = 0
    private fun phone(file: File = File(dir, "phone${++phones}.json"), remote: Remote = hub.remote()) =
        SyncEngine(remote, file, retryDelay = { 5L * it })

    @AfterTest fun stop() { hub.close(); dir.deleteRecursively() }

    @Test fun `a save on one phone reaches another in a single commit`() = runBlocking {
        val a = phone(); val b = phone()
        assertTrue(a.sync()); assertTrue(b.sync())
        val r = request(); a.submit(r)
        val i = invoice(qty = 2, request = r.id)
        val before = hub.log().size
        assertEquals(SaveResult.SAVED, a.submit(i))
        assertEquals(before + 1, hub.log().size)
        assertEquals("office|New invoice (office)", hub.log().first())
        b.sync()
        assertEquals(8, b.state.value.db.stock("p1"))
        assertEquals(RequestStatus.RESOLVED, b.state.value.db.requests.getValue(r.id).status)
    }

    @Test fun `two phones saving at once both succeed with different invoice numbers`() = runBlocking {
        val engines = List(5) { phone().also { e -> e.sync() } }
        val ids = engines.map { e -> async(Dispatchers.IO) { invoice(qty = 2).also { e.submit(it) }.id } }.awaitAll()
        for (e in engines) while (!e.sync()) Unit
        val fresh = phone().also { it.sync() }.state.value.db
        assertEquals(0, fresh.stock("p1"))
        assertEquals((1..5).toList(), ids.map { fresh.invoices.getValue(it).number }.sorted())
    }

    @Test fun `last filter sold elsewhere is refused, not made negative`() = runBlocking {
        val a = phone(); val b = phone(); a.sync(); b.sync()
        hub.beforeRefUpdate = { runBlocking { b.submit(invoice(qty = 10)) } }
        val e = assertFailsWith<RuleException> { a.submit(invoice(qty = 1)) }
        assertContains(e.message!!, "Only 0 of Carbon Filter")
        assertEquals(0, a.state.value.db.stock("p1"))
        assertTrue(a.state.value.pending.isEmpty() && a.state.value.rejected.isEmpty())
    }

    @Test fun `a lost reply does not save twice`() = runBlocking {
        val a = phone(); a.sync()
        hub.dropReplyAfterRefUpdate = true
        a.submit(invoice(qty = 3)); a.sync()
        assertEquals(7, a.state.value.db.stock("p1"))
        assertEquals(1, a.state.value.db.invoices.size)
        assertEquals(2, hub.log().size)
        assertTrue(a.state.value.pending.isEmpty())
    }

    @Test fun `offline saves survive a restart and are sent later`() = runBlocking {
        val file = File(dir, "p.json")
        phone(file).sync()
        val offline = phone(file, GitHubRemote("o/data", "main", "token", "http://127.0.0.1:1"))
        val op = invoice(qty = 1)
        assertEquals(SaveResult.WAITING, offline.submit(op))
        assertEquals(9, offline.state.value.db.stock("p1"))
        assertTrue(offline.state.value.offline)
        val back = phone(file)
        assertTrue(back.state.value.isPending(op.id))
        assertTrue(back.sync())
        assertEquals(9, phone().also { it.sync() }.state.value.db.stock("p1"))
    }

    @Test fun `an offline save that no longer fits is reported and later ones still go`() = runBlocking {
        val file = File(dir, "p.json"); phone(file).sync()
        val offline = phone(file, GitHubRemote("o/data", "main", "token", "http://127.0.0.1:1"))
        offline.submit(invoice(qty = 8)); offline.submit(request())
        phone().also { it.sync() }.submit(invoice(qty = 5))
        val back = phone(file); assertTrue(back.sync())
        assertContains(back.state.value.rejected.single().reason, "Only 5")
        assertEquals(1, back.state.value.db.requests.size)
    }

    @Test fun `checking for news is one unchanged request, and only changed files are fetched`() = runBlocking {
        val a = phone(); val b = phone(); a.sync(); b.sync()
        hub.calls.clear(); a.sync()
        assertEquals(listOf("GET /git/ref/heads/main"), hub.calls.toList())
        b.submit(AdjustStock(id(), "office", AT, "p1", 4))
        hub.calls.clear(); a.sync()
        assertEquals(1, hub.calls.count { "/blobs/" in it })
        assertEquals(14, a.state.value.db.stock("p1"))
    }

    @Test fun `many new files arrive as one download`() = runBlocking {
        val a = phone(); val b = phone(); a.sync(); b.sync()
        repeat(25) { b.submit(AdjustStock(id(), "office", AT, "p1", 1)) }
        hub.calls.clear(); a.sync()
        assertEquals(1, hub.calls.count { "/zipball/" in it })
        assertEquals(35, a.state.value.db.stock("p1"))
    }

    @Test fun `a deleted key is explained and nothing is lost`() = runBlocking {
        val a = phone(); a.sync()
        hub.status = 401
        assertEquals(SaveResult.WAITING, a.submit(invoice()))
        assertContains(a.state.value.accessProblem!!, "new setup code")
        hub.status = null
        assertTrue(a.sync()); assertNull(a.state.value.accessProblem)
        assertEquals(1, a.state.value.db.invoices.size)
    }

    @Test fun `non-English text is kept`() = runBlocking {
        val a = phone(); a.sync()
        a.submit(request().copy(details = "വെള്ളം ചോരുന്നു \"₹50\""))
        val b = phone().also { it.sync() }
        assertEquals("വെള്ളം ചോരുന്നു \"₹50\"", b.state.value.db.requests.values.single().details)
    }

    @Test fun `the history says who worked as someone else`() = runBlocking {
        val p = phone(); p.sync(); p.submit(AdjustStock(id(), "office", AT, "p1", 1).helpedBy("admin")); p.submit(AdjustStock(id(), "office", AT, "p1", 1))
        val (own, helped) = hub.remote().history(java.time.Instant.EPOCH).filter { it.by == "office" }.take(2)
        assertEquals(own.what, helped.what); assertNull(own.helper); assertEquals("admin", helped.helper); assertEquals("admin", helped.doneBy); assertTrue(helped.isWork)
    }

    @Test fun `reset removes the files on GitHub and refuses saves made before it`() = runBlocking {
        val office = phone(); val admin = phone(); office.sync(); admin.sync()
        val later = java.time.Instant.parse(AT).plusSeconds(60).toString()
        val early = invoice(qty = 2); office.submit(early)
        admin.submit(SetTestMode(id(), "admin", AT, true))
        assertEquals(SaveResult.SAVED, admin.submit(ResetData(id(), "admin", later, lists = false)))
        office.sync()
        val db = office.state.value.db
        assertEquals(emptyMap(), db.invoices); assertEquals(emptyMap(), db.customers); assertEquals(0, db.stock("p1")); assertEquals(1, db.parts.size)
        assertEquals(db.files.keys, phone().also { it.sync() }.state.value.db.files.keys)
        assertContains(assertFailsWith<RuleException> { office.submit(invoice()) }.message!!, "reset to zero")
        val saves = hub.remote().history(java.time.Instant.EPOCH)
        assertEquals("admin" to "Reset to zero", saves.first().let { it.by to it.what }); assertEquals(4, saves.size)
        assertEquals(Usage(4990, 5000, 12), hub.remote().usage())
    }
}
