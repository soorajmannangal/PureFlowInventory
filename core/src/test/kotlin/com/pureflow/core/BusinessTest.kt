package com.pureflow.core

import java.time.LocalDate
import kotlin.test.*

class BusinessTest {
    private var db = Db(seed())
    private fun go(op: Op) { db = db.with(op.apply(db)); assertEquals(emptyMap(), op.apply(db).filterKeys { "follow-ups" !in it }, "${op.summary} is not repeatable") }
    private fun refused(text: String, op: Op) = assertContains(assertFailsWith<RuleException> { op.apply(db) }.message!!, text)
    private fun purifier(id: String, model: String = "m1", serial: String = "") = SavePurifier(id, "office", AT, Purifier(id, "c1", "b1", model, serial, createdBy = "", createdAt = ""))

    @Test fun `customer details can be corrected, but not to another customer's number`() {
        db = db.with(mapOf(Folders.customers.write(Customer("c2", "Ravi", "9895011111"))))
        go(SaveCustomer(id(), "office", AT, Customer("c1", " Asha Nair ", "9847099999", "New road")))
        assertEquals("Asha Nair", db.customers.getValue("c1").name)
        refused("Ravi already has this number", SaveCustomer(id(), "office", AT, Customer("c1", "Asha", "+91 98950 11111")))
        refused("role", SaveCustomer(id(), "kiran", AT, Customer("c1", "Asha", "9847099999")))
    }

    @Test fun `only the latest visit of each purifier counts as due`() {
        fun visit(date: String, next: String, purifier: String?) { val i = invoice(); go(i.copy(date = date, nextServiceDate = next, purifierId = purifier)) }
        go(purifier("a")); go(purifier("b"))
        visit("2026-01-01", "2026-07-01", "a"); visit("2026-06-01", "2026-12-01", "a"); visit("2026-02-01", "2026-08-01", "b"); visit("2026-01-05", "2026-07-05", null)
        val far = LocalDate.parse("2027-12-31")
        assertEquals(listOf("b" to "2026-08-01", "a" to "2026-12-01"), db.servicesOverdue(far).map { it.purifier?.id to it.date.toString() })
        val first = db.servicesOverdue(far).first().invoice.id
        go(SaveFollowUp(id(), "office", AT, FollowUp(first, "2027-02-01", by = "", at = "")))
        assertEquals("2027-02-01", db.nextServices().last().date.toString())
        go(SaveFollowUp(id(), "office", AT, FollowUp(first, stopped = true, by = "", at = "")))
        assertEquals(listOf("a"), db.nextServices().map { it.purifier?.id })
        go(request()); assertNotNull(db.nextServices().single().openRequest)
    }

    @Test fun `payments, dues and cash with a technician`() {
        val r = request(technician = "t1"); go(r)
        val i = invoice("kiran", request = r.id); go(i.copy(paidPaise = 20_000))
        val made = db.invoices.getValue(i.id)
        assertEquals(25_000, db.duePaise(made)); assertEquals(mapOf("t1" to 20_000L), db.cashWithTechnicians())
        refused("Only ₹250", RecordPayment(id(), "office", AT, i.id, 25_001, PayMethod.UPI, "2026-12-28"))
        go(RecordPayment("p2", "office", AT, i.id, 25_000, PayMethod.UPI, "2026-12-28"))
        assertEquals(0, db.duePaise(made)); assertTrue(db.unpaid().isEmpty())
        refused("more than the cash", HandOverCash(id(), "office", AT, "t1", 20_001)); refused("role", HandOverCash(id(), "kiran", AT, "t1", 1))
        go(HandOverCash(id(), "office", AT, "t1", 20_000)); assertTrue(db.cashWithTechnicians().isEmpty())
        refused("payments first", CancelInvoice(id(), "owner", AT, i.id, "Wrong"))
        refused("role", CancelPayment(id(), "office", AT, "p2", "Wrong")); go(CancelPayment(id(), "owner", AT, "p2", "Wrong"))
        assertEquals(25_000, db.duePaise(made))
        val other = invoice(technician = "t2"); go(other); refused("Invoice not found", RecordPayment(id(), "kiran", AT, other.id, 1, PayMethod.CASH, "2026-12-28"))
    }

    @Test fun `an AMC is sold with an invoice and counts its visits`() {
        go(purifier("a"))
        val amc = CreateAmc("amc1", "office", AT, "a", "t1", "2026-12-27", "2026-12-27", "2027-12-26", 2, false, "2027-06-27", 300_000, 100_000)
        go(amc)
        val sold = db.invoices.getValue("amc1")
        assertEquals(200_000, db.duePaise(sold)); assertEquals("AMC", db.workTypes.getValue(sold.lines.single().workTypeId).name)
        assertEquals("amc1", db.amcFor("a", LocalDate.parse("2027-03-01"))?.id); assertNull(db.amcFor("a", LocalDate.parse("2028-01-01")))
        refused("already has an AMC", amc.copy(id = id()))
        go(invoice().copy(purifierId = "a", amcId = "amc1", lines = listOf(InvoiceLine("w1", "p1", 1, 0))))
        assertEquals(1, db.visitsDone(db.amcs.getValue("amc1")))
        assertEquals(listOf("amc1"), db.amcsToRenew(LocalDate.parse("2027-12-01")).map { it.id }); assertTrue(db.amcsToRenew(LocalDate.parse("2027-06-01")).isEmpty())
        go(CancelPayment(id(), "owner", AT, "amc1-paid", "x")); refused("Visits were already", CancelInvoice(id(), "owner", AT, "amc1", "x"))
    }

    @Test fun `parts move to a technician's bag, are used from there first and come back`() {
        go(MoveStock("mv", "office", AT, "p1", "t1", 3))
        assertEquals(listOf(10, 7, 3), listOf(db.stock("p1"), db.stockAt("p1", null), db.stockAt("p1", "t1")))
        refused("Only 7", MoveStock(id(), "office", AT, "p1", "t2", 8)); refused("has only 3", MoveStock(id(), "office", AT, "p1", "t1", -4)); refused("Only 7", AdjustStock(id(), "office", AT, "p1", -8))
        refused("Only 7", invoice(qty = 8, technician = "t2"))
        go(AdjustStock(id(), "office", AT, "p1", 5, unitCostPaise = 10_000))
        val i = invoice(qty = 4); go(i)
        assertEquals(11 to 0, db.stockAt("p1", null) to db.stockAt("p1", "t1"))
        val p = db.profit(db.invoices.values.toList()); assertEquals(listOf(45_000L, 40_000L, 5_000L), listOf(p.salesPaise, p.costPaise, p.profitPaise))
        go(CancelInvoice(id(), "owner", AT, i.id, "x")); assertEquals(12 to 3, db.stockAt("p1", null) to db.stockAt("p1", "t1"))
    }

    @Test fun `a visit is planned, noted and photographed`() {
        val r = request(technician = "t1").copy(visitDate = "2026-12-28", visitTime = "15:00", addPurifier = true); go(r); val early = request().copy(visitDate = "2026-12-28", visitTime = "09:30", addPurifier = true); go(early)
        assertEquals(listOf(early.id, r.id), db.plan(LocalDate.parse("2026-12-28")).map { it.request.id }); assertEquals(1, db.purifiers.size)
        go(UpdateJob(id(), "kiran", AT, r.id, "2026-12-29", "10:00", JobStatus.NOT_HOME, "Call first")); refused("role", UpdateJob(id(), "kiran", AT, early.id, null, null, JobStatus.WAITING))
        go(AddJobPhoto("ph", "kiran", AT, r.id, true)); assertEquals(JobStatus.NOT_HOME, db.job(r.id).status); assertEquals("ph", db.job(r.id).photos.single().id)
    }

    @Test fun `shop details, GST and the UPI link`() {
        refused("role", SaveShop(id(), "office", AT, Shop("PureFlow"))); refused("15 letters", SaveShop(id(), "owner", AT, Shop("PureFlow", gstin = "123")))
        go(SaveShop(id(), "owner", AT, Shop("Pure & Flow", upiId = "shop@okaxis", gstin = "32abcde1234f1z5", gstRate = 1800)))
        val i = invoice(); go(i); assertEquals(1800, db.invoices.getValue(i.id).gstRate)
        val g = Gst(11_800, 1800); assertEquals(listOf(10_000L, 900L, 900L), listOf(g.taxablePaise, g.centralPaise, g.statePaise))
        for (total in 1L..5_000L) Gst(total, 1800).run { assertEquals(total, taxablePaise + centralPaise + statePaise) }
        assertEquals("upi://pay?pa=shop@okaxis&pn=Pure%20%26%20Flow&am=450.05&cu=INR&tn=INV-0001", db.shop.upiLink(45_005, "INV-0001")); assertNull(Shop().upiLink(1, ""))
    }

    @Test fun `restore brings records back but leaves phones, logins and the address alone`() {
        val backup = db.files + ("data/app.json" to "{}") + (Folders.MOVE to "old")
        go(invoice()); go(DeleteUser(id(), "owner", AT, "gone", "Gone"))
        go(CheckIn(id(), "kiran", AT, Device("d", "kiran", "2.8.0", 14, "x", "16", AT)))
        val restored = db.with(Backups.changes(db.files, backup))
        assertTrue(restored.invoices.isEmpty()); assertEquals(10, restored.stock("p1")); assertEquals(2, restored.nextInvoiceNumber)
        assertFalse("gone" in restored.users); assertTrue("d" in restored.devices); assertNull(restored.files[Folders.MOVE]); assertNull(restored.files["data/app.json"])
        assertEquals(emptyMap(), Backups.changes(restored.files, backup))
    }

    @Test fun `files written by 2_7 are still read`() {
        val old = """{"id":"i","number":1,"date":"2026-01-01","customerId":"c1","technicianId":"t1","nextServiceDate":"2026-07-01","lines":[],"createdBy":"o","createdAt":"$AT"}"""
        assertNull(Db(mapOf("data/invoices/i.json" to old)).also { assertTrue(it.unreadable.isEmpty()) }.invoices.getValue("i").gstRate)
    }
}
