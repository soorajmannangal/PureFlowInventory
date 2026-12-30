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
        assertTrue(db.users.getValue("office").can(Action.SEE_SALES)); assertFalse(db.users.getValue("office").can(Action.MANAGE_USERS))
        assertFalse(db.users.getValue("kiran").can(Action.SEE_SALES))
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

    private fun user(target: User, new: Boolean, by: String = "owner", tech: Technician? = null) = SaveUser(id(), by, AT, target, new, tech)

    @Test fun `owner adds a technician login with its technician entry, once`() {
        val op = user(User("ravi", "Ravi", Role.TECHNICIAN, technicianId = "t9"), true, tech = Technician("t9", "Ravi"))
        run(op)
        assertEquals("Ravi", db.technicians.getValue("t9").name)
        assertEquals(emptyMap(), op.apply(db))
        run(ChangePassword(id(), "ravi", AT, null, PasswordHash("s", 1, "h")))
        assertEquals(emptyMap(), op.apply(db), "a replay must not clear the password")
        assertContains(refused(user(User("ravi", "Other", Role.ACCOUNTANT), true)), "already taken")
        assertContains(refused(user(User("Ravi K", "Ravi", Role.ACCOUNTANT), true)), "small letters")
        assertContains(refused(user(User("x1", "X", Role.TECHNICIAN), true)), "technician list")
        assertContains(refused(user(User("x1", "X", Role.TECHNICIAN, technicianId = "t1"), true)), "Kiran already uses")
    }

    @Test fun `editing a user keeps the password and protects the owner`() {
        val hash = PasswordHash("s", 1, "h"); run(ChangePassword(id(), "office", AT, null, hash))
        run(SetAdminOwner(id(), "admin", AT, "owner"))
        run(user(User("office", "Office 2", Role.OWNER), false))
        assertEquals(User("office", "Office 2", Role.OWNER, password = hash), db.users.getValue("office"))
        run(user(db.users.getValue("office").copy(active = false), false))
        assertContains(refused(request(by = "office")), "no longer active")
        assertContains(refused(user(db.users.getValue("owner").copy(active = false), false)), "own owner access")
        assertContains(refused(user(db.users.getValue("owner").copy(role = Role.ACCOUNTANT), false)), "own owner access")
        assertContains(refused(user(User("new", "N", Role.OWNER), true, by = "kiran")), "role")
    }

    @Test fun `password reset`() {
        val old = PasswordHash("s", 1, "old"); val new = PasswordHash("s", 1, "new")
        run(ChangePassword(id(), "kiran", AT, null, old))
        assertContains(refused(ResetPassword(id(), "office", AT, "kiran", old)), "role")
        val reset = ResetPassword(id(), "owner", AT, "kiran", old); run(reset)
        assertNull(db.users.getValue("kiran").password); assertEquals(emptyMap(), reset.apply(db))
        run(ChangePassword(id(), "kiran", AT, null, new))
        assertContains(refused(reset), "just chosen")
    }

    @Test fun `report figures`() {
        run(invoice(qty = 2)); run(invoice(qty = 1, technician = "t2")); val c = invoice(qty = 4); run(c)
        run(CancelInvoice(id(), "owner", AT, c.id, "x"))
        val d = java.time.LocalDate.parse("2026-12-27")
        val list = db.invoicesBetween(d, d)
        assertEquals(listOf("Carbon Filter" to 3), db.partsUsed(list).map { it.first.name to it.second })
        assertEquals(listOf(1, 1), db.workByTechnician(list).map { it.jobs })
        for ((back, bars) in listOf(6L to 7, 13L to 14, 29L to 5, 364L to 13)) {
            val b = db.salesBars(d.minusDays(back), d)
            assertEquals(bars, b.size); assertEquals(90_000, b.sumOf { it.paise }); assertEquals(d, b.last().to)
        }
    }

    @Test fun `a later visit settles an overdue service`() {
        val old = invoice().copy(date = "2026-01-10", nextServiceDate = "2026-07-10"); run(old)
        val today = java.time.LocalDate.parse("2026-12-27")
        assertEquals(listOf(old.id), db.servicesOverdue(today).map { it.invoice.id })
        run(invoice().copy(date = "2026-08-01", nextServiceDate = "2027-02-01"))
        assertEquals(emptyList(), db.servicesOverdue(today))
    }

    @Test fun `sale inquiry is added, edited, closed and opened again`() {
        fun q(name: String = " Beena ", phone: String = "9847055555") = Inquiry("q1", name, phone, "Feroke", "Near the bridge", followUpDate = "2026-12-27", createdBy = "", createdAt = "")
        assertContains(refused(SaveInquiry("q1", "kiran", AT, q(), true)), "role")
        assertContains(refused(SaveInquiry("q1", "office", AT, q(phone = "12"), true)), "phone number")
        assertContains(refused(SaveInquiry("q1", "office", AT, q(name = " "), true)), "name")
        val add = SaveInquiry("q1", "office", AT, q(), true); run(add)
        assertEquals("Beena", db.inquiries.getValue("q1").name); assertEquals("office", db.inquiries.getValue("q1").createdBy)
        assertEquals(listOf("q1"), db.inquiriesToCall(java.time.LocalDate.parse("2026-12-27")).map { it.id })
        assertEquals(emptyList(), db.inquiriesToCall(java.time.LocalDate.parse("2026-12-26")))
        run(SaveInquiry(id(), "owner", AT, q(name = "Beena K"), false))
        assertEquals("office", db.inquiries.getValue("q1").createdBy); assertEquals(emptyMap(), add.apply(db))
        assertContains(refused(SetInquiryStatus(id(), "office", AT, "q1", InquiryStatus.LOST)), "reason")
        val lost = SetInquiryStatus(id(), "office", AT, "q1", InquiryStatus.LOST, "Price"); run(lost); assertEquals(emptyMap(), lost.apply(db))
        assertContains(refused(SaveInquiry(id(), "owner", AT, q(), false)), "already closed")
        assertContains(refused(SetInquiryStatus(id(), "office", AT, "q1", InquiryStatus.SOLD)), "already closed")
        run(SetInquiryStatus(id(), "office", AT, "q1", InquiryStatus.OPEN)); assertNull(db.inquiries.getValue("q1").lostReason)
        run(SetInquiryStatus(id(), "office", AT, "q1", InquiryStatus.SOLD)); assertEquals(InquiryStatus.SOLD, db.inquiries.getValue("q1").status)
    }

    @Test fun `engineering admin is out of an owner's reach`() {
        val admin = db.users.getValue("admin"); val hash = PasswordHash("s", 1, "h")
        run(ChangePassword(id(), "admin", AT, null, hash))
        assertContains(refused(user(admin.copy(active = false), false)), "not found")
        assertContains(refused(ResetPassword(id(), "owner", AT, "admin", hash)), "not found")
        assertContains(refused(SaveProfile(id(), "owner", AT, Profile("admin", "9847000001"))), "role")
        assertContains(refused(user(User("me2", "Me", Role.OWNER, admin = true), true)), "role")
        assertContains(refused(user(db.users.getValue("owner").copy(admin = true), false)), "role")
        assertEquals("PureFlow support", db.personName("admin", db.users.getValue("owner"))); assertEquals("Owner", db.personName("owner", admin))
        assertFalse(db.users.getValue("owner").can(Action.RUN_APP)); assertTrue(admin.can(Action.RUN_APP) && admin.can(Action.CANCEL_INVOICE))
        assertContains(refused(user(admin.copy(admin = false), false, by = "admin")), "own owner access")
        run(user(db.users.getValue("owner").copy(active = false), false, by = "admin")); assertFalse(db.users.getValue("owner").active)
        assertNotNull(db.users.getValue("admin").password)
    }

    @Test fun `reset needs test mode, keeps people and runs once`() {
        run(invoice(qty = 2)); run(SaveInquiry("q", "office", AT, Inquiry("q", "B", "9847055555", createdBy = "", createdAt = ""), true))
        assertContains(refused(ResetData(id(), "admin", AT, false)), "test mode"); assertContains(refused(SetTestMode(id(), "owner", AT, true)), "role")
        run(SetTestMode(id(), "admin", AT, true)); assertContains(refused(ResetData(id(), "owner", AT, false)), "role")
        assertContains(refused(ResetData(id(), "admin", "2026-12-27T09:00:00Z", false)), "just saved")
        val reset = ResetData(id(), "admin", AT, true); run(reset)
        for (gone in listOf(db.invoices, db.customers, db.inquiries, db.movements, db.parts, db.brands, db.models)) assertEquals(emptyMap(), gone)
        assertEquals(setOf("t1"), db.technicians.keys, "Kiran has a login, so stays"); assertEquals(5, db.users.size); assertEquals(1, db.workTypes.size)
        assertEquals(1, db.nextInvoiceNumber); assertTrue(db.settings.testMode)
        run(SavePart("p1", "owner", AT, Part("p1", "Real filter"), 40)); assertEquals(emptyMap(), reset.apply(db)); assertEquals(40, db.stock("p1"))
    }

    @Test fun `performance counts each person's own work`() {
        val day = java.time.LocalDate.parse(AT.take(10)); val utc = java.time.ZoneOffset.UTC
        run(invoice(qty = 2)); run(SaveInquiry("q", "office", AT, Inquiry("q", "B", "9847055555", createdBy = "", createdAt = ""), true))
        run(SetInquiryStatus(id(), "office", AT, "q", InquiryStatus.SOLD))
        val made = db.invoices.values.single()
        val tech = db.team(db.users.getValue("owner")).single { it.technicianId == made.technicianId }
        val date = java.time.LocalDate.parse(made.date)
        db.performance(tech, date, date, utc).let { assertEquals(1, it.jobs.size); assertEquals(mapOf(date to 1), it.perDay) }
        assertEquals(0, db.performance(tech, date.minusDays(9), date.minusDays(1), utc).jobs.size)
        db.performance(db.users.getValue("office"), day, day, utc).let { assertEquals(listOf(1, 1), listOf(it.inquiries, it.sold)) }
        assertTrue(db.team(db.users.getValue("owner")).none { it.role == Role.OWNER })
    }

    @Test fun `messages stay between two people and show when they are read`() {
        val m = SendMessage("m1", "owner", AT, "kiran", " Please call Asha "); run(m); assertEquals(emptyMap(), m.apply(db))
        assertFalse("Asha" in m.summary)
        run(SendMessage("m2", "kiran", "2026-12-28T01:00:00Z", "owner", "Done"))
        assertEquals(listOf("Please call Asha", "Done"), db.messages("kiran", "owner").map { it.text }); assertEquals(2, db.chats.size)
        assertEquals(listOf("m1"), db.unreadMessages("kiran").map { it.id }); assertEquals(emptyList(), db.conversations("office"))
        assertEquals(emptyMap(), ReadMessages(id(), "office", AT, "owner", listOf("m1")).apply(db), "others cannot mark it")
        assertEquals(emptyMap(), ReadMessages(id(), "owner", AT, "kiran", listOf("m1")).apply(db), "nor can the sender")
        run(ReadMessages(id(), "kiran", AT, "owner", listOf("m1", "gone")))
        assertEquals(AT, db.messages("owner", "kiran").first().readAt); assertEquals(0, db.unreadMessages("kiran").size); assertEquals(1, db.conversations("owner").single().unread)
        assertContains(refused(SendMessage(id(), "kiran", AT, "owner", "  ")), "Write"); assertContains(refused(SendMessage(id(), "kiran", AT, "kiran", "me")), "cannot")
    }

    @Test fun `the hidden admin can be answered but not written to first`() {
        assertContains(refused(SendMessage(id(), "owner", AT, "admin", "Hello")), "cannot")
        run(SendMessage(id(), "admin", AT, "owner", "Please update")); run(SendMessage(id(), "owner", AT, "admin", "Done"))
        assertEquals(2, db.messages("owner", "admin").size)
        run(SetTestMode(id(), "admin", AT, true)); run(ResetData(id(), "admin", AT, false)); assertTrue(db.chats.isEmpty())
    }

    private fun delete(who: String, by: String) = DeleteUser(id(), by, AT, who, who)

    @Test fun `deleting a technician keeps records and frees open jobs`() {
        run(invoice(qty = 2)); run(SendMessage(id(), "kiran", AT, "owner", "Hi")); run(SaveProfile(id(), "kiran", AT, Profile("kiran", "9847000001")))
        run(CheckIn(id(), "kiran", AT, Device("d1", "kiran", "2.6.0", 9, "Pixel", "16", AT)))
        val r = ServiceRequest("job", db.customers.keys.first(), db.brands.keys.first(), db.models.keys.first(), "Leak", false, AT.take(10), technicianId = "t1", createdBy = "owner", createdAt = AT)
        db = db.with(mapOf(Folders.requests.write(r)))
        run(SetAdminOwner(id(), "admin", AT, "owner"))
        val op = delete("kiran", "owner"); run(op); assertEquals(emptyMap(), op.apply(db))
        assertFalse("kiran" in db.users); assertTrue(db.profiles.isEmpty() && db.devices.isEmpty()); assertNull(db.requests.getValue("job").technicianId)
        assertFalse(db.technicians.getValue("t1").active); assertEquals(1, db.invoices.size)
        val owner = db.users.getValue("owner")
        assertEquals("Kiran", db.personName("kiran", owner)); assertFalse(db.conversations("owner").single().with.active)
        assertTrue(db.team(owner).none { it.technicianId == "t1" })
        assertContains(refused(SendMessage(id(), "kiran", AT, "owner", "Hi")), "no longer active")
        assertContains(refused(user(User("kiran", "Kiran", Role.ACCOUNTANT), true)), "already taken")
        run(SaveUser(id(), "owner", AT, User("kiran2", "Kiran", Role.TECHNICIAN, technicianId = "t9"), true, Technician("t9", "Kiran")))
    }

    @Test fun `who can delete whom`() {
        run(user(User("owner2", "Second", Role.OWNER), true))
        assertContains(refused(delete("kiran", "owner")), "role")
        run(SetAdminOwner(id(), "admin", AT, "owner2")); assertContains(refused(delete("owner2", "owner")), "role")
        run(SetAdminOwner(id(), "admin", AT, "owner")); assertContains(refused(delete("owner", "owner2")), "role")
        assertContains(refused(delete("owner", "owner")), "your own"); assertContains(refused(delete("admin", "admin")), "your own")
        assertContains(refused(delete("admin", "owner")), "not found"); assertContains(refused(delete("owner", "office")), "role"); assertContains(refused(delete("office", "kiran")), "role")
        run(delete("owner2", "owner")); assertContains(refused(delete("owner", "owner2")), "no longer active")
        run(delete("owner", "admin")); assertTrue(db.users.getValue("admin").active)
    }

    @Test fun `only the engineering admin chooses the admin owner, whose login other owners cannot touch`() {
        run(user(User("owner2", "Second", Role.OWNER), true))
        for (by in listOf("owner", "office", "kiran")) assertContains(refused(SetAdminOwner(id(), by, AT, by)), "role")
        for (who in listOf("kiran", "office", "admin", "nobody")) assertContains(refused(SetAdminOwner(id(), "admin", AT, who)), "active owner")
        val op = SetAdminOwner(id(), "admin", AT, "owner"); run(op); assertEquals(emptyMap(), op.apply(db)); assertEquals("owner", db.adminOwner)
        val chosen = PasswordHash("a", 1, "b"); db = db.with(mapOf(Folders.users.write(db.users.getValue("owner").copy(password = chosen))))
        val owner = db.users.getValue("owner")
        assertContains(refused(SaveUser(id(), "owner2", AT, owner.copy(active = false), false)), "role")
        assertContains(refused(SaveUser(id(), "owner2", AT, owner.copy(role = Role.ACCOUNTANT), false)), "role")
        db.users.getValue("kiran").let { k ->
            assertContains(refused(SaveUser(id(), "owner2", AT, k.copy(active = false), false)), "role")
            run(SaveUser(id(), "owner", AT, k.copy(active = false), false)); assertContains(refused(SaveUser(id(), "owner2", AT, k, false)), "role")
            run(SaveUser(id(), "owner", AT, k, false)); run(SaveUser(id(), "owner2", AT, k.copy(name = "Kiran K"), false))
        }
        assertContains(refused(ResetPassword(id(), "owner2", AT, "owner", chosen)), "role")
        run(SaveUser(id(), "owner", AT, owner.copy(name = "New Name"), false)); assertEquals("owner", db.adminOwner)
        run(ResetPassword(id(), "admin", AT, "owner", chosen))
        assertTrue(Backups.changes(db.files, db.files - Folders.ADMIN_OWNER).isEmpty())
        run(SetTestMode(id(), "admin", AT, true)); run(ResetData(id(), "admin", AT, true)); assertEquals("owner", db.adminOwner)
        run(SaveUser(id(), "admin", AT, db.users.getValue("owner").copy(active = false), false)); assertNull(db.adminOwner)
        run(SetAdminOwner(id(), "admin", AT, null)); assertNull(db.adminOwner)
    }

    @Test fun `the engineering admin can work as someone else, with that person's rights and a trace`() {
        val op = invoice().helpedBy("admin"); run(op); assertEquals(op.by, db.invoices.getValue(op.id).createdBy)
        assertFalse(db.files.getValue(Folders.invoices.path(op.id)).contains("admin"))
        assertContains(refused(invoice().helpedBy("owner")), "Only the engineering admin")
        assertContains(refused(AdjustStock(id(), "kiran", AT, "p1", 1).helpedBy("admin")), "role")
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val text = json.encodeToString(Op.serializer(), op); assertEquals("admin", json.decodeFromString(Op.serializer(), text).helper)
        assertNull(json.decodeFromString(Op.serializer(), json.encodeToString(Op.serializer(), invoice())).helper)
    }

    @Test fun `a phone reports only for its own user`() {
        fun d(u: String) = Device("d1", u, "2.4.0", 6, "Pixel", "16", AT)
        run(CheckIn(id(), "kiran", AT, d("kiran"))); assertEquals("kiran", db.devices.getValue("d1").username)
        assertContains(refused(CheckIn(id(), "kiran", AT, d("office"))), "own user")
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

    @Test fun `setup code inside a message`() {
        val code = SetupCode("a/b", username = "kiran", token = "tok")
        assertEquals(code, SetupCode.parse("Hello Kiran,\n1. Install it: https://example.com/x.apk\n\n${code.encode()}"))
        assertEquals(code, SetupCode.parse("Your code: ${code.encode()} (keep it private)"))
    }

    @Test fun `setup code`() {
        val json = """{"r":"someone/pureflow-data","b":"main","u":"kiran","t":"tok"}"""
        val code = "PF1." + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(json.toByteArray())
        assertEquals(SetupCode("someone/pureflow-data", "main", "kiran", "tok"), SetupCode.parse(" ${code.chunked(20).joinToString("\n")} "))
        assertEquals(code, SetupCode.parse(code)!!.encode())
        assertNull(SetupCode.parse("https://example.com")); assertNull(SetupCode.parse("PF1.%%%")); assertNull(SetupCode.parse("PF1.e30"))
    }
}
