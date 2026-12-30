package com.pureflow.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.*

class OwnerReportsTest {
    private var db = Db(seed())
    private val from = LocalDate.parse("2026-12-01"); private val to = LocalDate.parse("2026-12-31")
    private fun go(op: Op) { db = db.with(op.apply(db)) }
    private fun report(kind: ReportKind) = db.report(kind, from, to, to, ZoneOffset.UTC)
    private fun Report.row(first: String) = sections.flatMap { it.rows }.first { it.first() == Words(first) }

    init {
        go(SaveShop("s", "owner", AT, Shop("PureFlow", gstin = "32ABCDE1234F1Z5", gstRate = 1800)))
        go(AdjustStock("buy", "office", AT, "p1", 5, unitCostPaise = 10_000))
        val r = request(technician = "t1"); go(r)
        go(invoice("kiran", request = r.id).copy(id = "a", date = "2026-12-10", paidPaise = 20_000))
        go(invoice().copy(id = "b", date = "2026-12-20")); go(invoice().copy(id = "gone", date = "2026-12-20")); go(CancelInvoice("x", "owner", AT, "gone", "Wrong"))
        go(invoice().copy(id = "old", date = "2026-11-10"))
    }

    @Test fun `sales leave out cancelled invoices and other months`() {
        val sales = report(ReportKind.DAILY).row("Sales")[1] as Money
        assertEquals(db.invoices.getValue("a").totalPaise + db.invoices.getValue("b").totalPaise, sales.paise)
        assertEquals(Money(sales.paise - 20_000), report(ReportKind.DAILY).row("Not paid on these invoices")[1])
    }

    @Test fun `dues include every unpaid invoice whatever its date`() {
        assertEquals(Money(listOf("a", "b", "old").sumOf { db.duePaise(db.invoices.getValue(it)) }), report(ReportKind.COLLECT).row("Total").last())
    }

    @Test fun `GST and value add up to the sales`() {
        val total = report(ReportKind.GST).row("Total").drop(1).map { (it as Money).paise }
        assertEquals(total.last(), total.dropLast(1).sum()); assertEquals(90_000, total.last())
    }

    @Test fun `the period before a whole month is the whole month before`() {
        assertEquals(LocalDate.parse("2026-11-01") to LocalDate.parse("2026-11-30"), periodBefore(from, to))
        assertEquals(LocalDate.parse("2026-12-03") to LocalDate.parse("2026-12-09"), periodBefore(LocalDate.parse("2026-12-10"), LocalDate.parse("2026-12-16")))
    }

    @Test fun `only owners set a target`() {
        for (who in listOf("office", "kiran")) assertContains(assertFailsWith<RuleException> { SaveTarget("t", who, AT, Target(1)).apply(db) }.message!!, "role")
        go(SaveTarget("t", "owner", AT, Target(100_000))); assertEquals(100_000, db.target.monthlyPaise)
    }

    @Test fun `a missed visit is remembered after the status changes`() {
        val r = request(technician = "t1"); go(r)
        go(UpdateJob("n1", "kiran", AT, r.id, "2026-12-28", "", JobStatus.NOT_HOME)); go(UpdateJob("n1", "kiran", AT, r.id, "2026-12-28", "", JobStatus.NOT_HOME)); go(UpdateJob("n2", "kiran", AT, r.id, "2026-12-29", "", JobStatus.ON_THE_WAY))
        assertEquals(1, db.job(r.id).notHomeAt.size)
    }

    @Test fun `every report works with no data and makes a readable Excel file`() {
        for (data in listOf(db, Db(emptyMap()))) for (kind in ReportKind.entries) {
            val out = ByteArrayOutputStream(); Xlsx.write(data.report(kind, from, to, to, ZoneOffset.UTC), "A & <B>", out)
            val zip = ZipInputStream(ByteArrayInputStream(out.toByteArray())); var parts = 0
            generateSequence { zip.nextEntry }.forEach { _ -> DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(zip.readBytes())); parts++ }
            assertTrue(parts >= 5, "$kind")
        }
    }
}
