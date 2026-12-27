package com.pureflow.core

import kotlin.test.*

class OpsTest {
    private var db = Db(seed())
    private fun run(op: Op) { db = db.with(op.apply(db)) }
    private fun refused(op: Op): String = assertFailsWith<RuleException> { op.apply(db) }.message!!

    @Test fun `invoice closes the request, uses stock and numbers itself`() {
        val r = request(); run(r)
        val i = invoice(qty = 3, request = r.id); run(i)
        assertEquals(7, db.stock("p1"))
        assertEquals("INV-0001", db.invoices.getValue(i.id).label)
        assertEquals(RequestStatus.RESOLVED, db.requests.getValue(r.id).status)
        assertEquals(2, db.nextInvoiceNumber)
        assertEquals(45_000, db.invoices.getValue(i.id).totalPaise)
    }

    @Test fun `applying any op twice changes nothing`() {
        val r = request(); val i = invoice(request = r.id); val i2 = invoice(); val r2 = request()
        val ops = listOf(
            r, i, i2, r2, AdjustStock(id(), "office", AT, "p1", 5), RejectRequest(id(), "office", AT, r2.id, "Duplicate"),
            CancelInvoice(id(), "owner", AT, i2.id, "Wrong customer"),
            SavePart("p9", "office", AT, Part("p9", "Membrane"), 4),
            ChangePassword(id(), "kiran", AT, null, PasswordHash("a", 1, "b")),
        )
        for (op in ops) { run(op); assertEquals(emptyMap(), op.apply(db), op.summary) }
    }

    @Test fun `stock cannot go below zero, across lines or by hand`() {
        val two = invoice().copy(lines = listOf(InvoiceLine("w1", "p1", 6, 1), InvoiceLine("w1", "p1", 6, 1)))
        assertContains(refused(two), "Only 10")
        assertContains(refused(AdjustStock(id(), "office", AT, "p1", -11)), "Only 10")
        assertContains(refused(AdjustStock(id(), "office", AT, "p1", Int.MIN_VALUE)), "Only 10")
    }

    @Test fun `new customer is saved with the invoice and a known phone is reused`() {
        val new = invoice().copy(customerId = null, newCustomer = NewCustomer("Ravi", "98950 11111")); run(new)
        assertEquals("Ravi", db.customers.getValue(new.id).name)
        val same = invoice().copy(customerId = null, newCustomer = NewCustomer("Ravi K", "+91 9895011111")); run(same)
        assertEquals(new.id, db.invoices.getValue(same.id).customerId)
        assertEquals(2, db.customers.size)
    }

    @Test fun `labour only line needs no part`() {
        run(invoice().copy(lines = listOf(InvoiceLine("w1", amountPaise = 20_000))))
        assertEquals(10, db.stock("p1"))
    }

    @Test fun `cancelling returns stock, reopens the request and keeps the number used`() {
        val r = request(); run(r); val i = invoice(qty = 4, request = r.id); run(i)
        run(CancelInvoice(id(), "owner", AT, i.id, "Mistake"))
        assertEquals(10, db.stock("p1"))
        assertEquals(RequestStatus.PLACED, db.requests.getValue(r.id).status)
        assertEquals(2, db.nextInvoiceNumber)
        assertEquals(0, db.invoices.values.toList().salesPaise())
    }

    @Test fun `roles limit what can be saved`() {
        val mine = request(by = "kiran"); run(mine)
        val other = request(technician = "t2"); run(other)
        run(invoice(by = "kiran", request = mine.id))
        assertContains(refused(invoice(by = "kiran", request = other.id)), "assigned to you")
        assertContains(refused(invoice(by = "kiran")), "assigned to you")
        assertContains(refused(AdjustStock(id(), "kiran", AT, "p1", 1)), "role")
        assertContains(refused(SaveBrand("x", "kiran", AT, Brand("x", "X"))), "role")
        assertContains(refused(RejectRequest(id(), "kiran", AT, other.id, "No")), "role")
        assertContains(refused(CancelInvoice(id(), "office", AT, db.invoices.keys.first(), "No")), "role")
        assertContains(refused(request(by = "gone")), "no longer active")
        assertFalse(db.users.getValue("kiran").canSee(db.requests.getValue(other.id)))
        assertFalse(db.users.getValue("office").can(Action.SEE_SALES))
    }

    @Test fun `a request is invoiced once and names are unique`() {
        val r = request(); run(r); run(invoice(request = r.id))
        assertContains(refused(invoice(request = r.id)), "already resolved")
        assertContains(refused(SaveBrand("b2", "office", AT, Brand("b2", "aqua guard "))), "already exists")
    }

    @Test fun `password change notices a reset`() {
        val old = PasswordHash("s", 1, "old"); val new = PasswordHash("s", 1, "new")
        assertContains(refused(ChangePassword(id(), "kiran", AT, old, new)), "changed somewhere else")
        run(ChangePassword(id(), "kiran", AT, null, new))
        assertEquals(new, db.users.getValue("kiran").password)
        assertEquals("t1", db.users.getValue("kiran").technicianId)
    }

    @Test fun `password hashing`() {
        val h = Passwords.hash("correct horse", 1000)
        assertTrue(Passwords.matches("correct horse", h))
        assertFalse(Passwords.matches("Correct horse", h))
        assertNotNull(Passwords.problem("short")); assertNotNull(Passwords.problem("11111111")); assertNull(Passwords.problem("filter-2026"))
    }

    @Test fun `damaged file is reported, not ignored`() {
        assertEquals(listOf("data/movements/x.json"), Db(seed() + ("data/movements/x.json" to "{oops")).unreadable)
    }

    @Test fun `setup code`() {
        val json = """{"r":"someone/pureflow-data","b":"main","u":"kiran","t":"tok"}"""
        val code = "PF1." + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(json.toByteArray())
        assertEquals(SetupCode("someone/pureflow-data", "main", "kiran", "tok"), SetupCode.parse(" ${code.chunked(20).joinToString("\n")} "))
        assertEquals(code, SetupCode.parse(code)!!.encode())
        assertNull(SetupCode.parse("https://example.com")); assertNull(SetupCode.parse("PF1.%%%")); assertNull(SetupCode.parse("PF1.e30"))
    }
}
