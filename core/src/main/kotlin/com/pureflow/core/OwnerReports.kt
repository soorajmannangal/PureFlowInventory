package com.pureflow.core

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** What the owner can read and share. [today] is true for reports about how things stand now, which have no period. */
enum class ReportKind(val title: String, val about: String, val today: Boolean = false) {
    DAILY("Daily closing", "Sales, money received, dues and jobs of a day"),
    BUSINESS("Business report", "Sales, parts cost, profit and dues, against the period before"),
    COLLECT("Money to collect", "Unpaid customers by age of the bill", true),
    TECHNICIANS("Technician report", "Jobs, sales, speed, missed visits and cash"),
    SERVICE("Service and AMC", "Services done, due and missed, and contracts"),
    STOCK("Stock report", "Value, use, purchases and technicians' bags"),
    CUSTOMERS("Customer report", "New, best and lost customers"),
    INQUIRIES("Sale inquiries", "Sold, lost and why"),
    PROBLEMS("Problems by model", "Which purifiers come back most often"),
    GST("GST summary", "Taxable value, CGST and SGST by month"),
    TARGET("Sales target", "Progress this month and the last six", true),
}

sealed interface Cell
data class Words(val text: String) : Cell
data class Money(val paise: Long) : Cell
data class Figure(val value: Double, val decimals: Int = 0) : Cell

/** The first column says what a row is about; the others are its figures. */
class Section(val title: String, val columns: List<String>, val rows: List<List<Cell>>, val note: String = "")
class Report(val kind: ReportKind, val period: String, val sections: List<Section>)

/** The figures of a period that several reports share. */
class Closing(
    val salesPaise: Long, val invoices: Int, val receivedPaise: Long, val byMethod: Map<PayMethod, Long>, val duePaise: Long,
    val jobsDone: Int, val jobsOpen: Int, val requests: Int, val profit: Profit,
)

fun Db.closing(from: LocalDate, to: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Closing {
    val sold = invoicesBetween(from, to).filter { it.cancelledAt == null }
    val money = received(from, to)
    return Closing(
        sold.salesPaise(), sold.size, money.sumOf { it.amountPaise }, money.groupBy { it.method }.mapValues { (_, l) -> l.sumOf { it.amountPaise } }, sold.sumOf(::duePaise),
        sold.count { !soldAmc(it) }, requests.values.count { it.status == RequestStatus.PLACED }, requests.values.count { LocalDate.parse(it.requestDate) in from..to }, profit(sold),
    )
}

/** True for an invoice that sold a contract, which is not a visit. */
private fun Db.soldAmc(i: Invoice) = amcs[i.amcId]?.invoiceId == i.id

private val DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private val MONTH = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)
private fun show(day: LocalDate) = day.format(DAY)
private fun show(day: String) = show(LocalDate.parse(day))
private fun w(text: String) = Words(text)
private fun n(value: Int) = Figure(value.toDouble())
private fun row(vararg cells: Cell) = cells.toList()

/** The same length just before, or the month before when the period starts with a month. */
fun periodBefore(from: LocalDate, to: LocalDate): Pair<LocalDate, LocalDate> {
    if (from.dayOfMonth == 1 && YearMonth.from(from) == YearMonth.from(to)) {
        val whole = to == YearMonth.from(to).atEndOfMonth()
        val start = from.minusMonths(1)
        return start to if (whole) from.minusDays(1) else to.minusMonths(1)
    }
    val days = ChronoUnit.DAYS.between(from, to) + 1
    return from.minusDays(days) to from.minusDays(1)
}

fun Db.report(kind: ReportKind, from: LocalDate, to: LocalDate, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): Report {
    fun on(at: String) = Instant.parse(at).atZone(zone).toLocalDate()
    fun customer(id: String) = customers[id]?.name ?: "Unknown customer"
    fun technician(id: String?) = technicians[id]?.name ?: "Not assigned"
    val sold = invoicesBetween(from, to).filter { it.cancelledAt == null }
    val sections = when (kind) {
        ReportKind.DAILY -> {
            val c = closing(from, to, zone)
            listOf(
                Section("Summary", listOf("", "Amount"), listOf(row(w("Sales"), Money(c.salesPaise)), row(w("Money received"), Money(c.receivedPaise)), row(w("Not paid on these invoices"), Money(c.duePaise)))),
                Section("Received by", listOf("Method", "Amount"), PayMethod.entries.filter { it in c.byMethod }.map { row(w(it.label), Money(c.byMethod.getValue(it))) }),
                Section("Jobs", listOf("", "Number"), listOf(
                    row(w("Done"), n(c.jobsDone)), row(w("New requests"), n(c.requests)), row(w("Still open now"), n(c.jobsOpen)),
                    row(w("Waiting for a technician"), n(requests.values.count { it.status == RequestStatus.PLACED && it.technicianId == null })),
                )),
                Section("Invoices", listOf("Customer", "Invoice", "Technician", "Total", "To pay"), sold.sortedBy { it.number }.map { row(w(customer(it.customerId)), w(it.label), w(technician(it.technicianId)), Money(it.totalPaise), Money(duePaise(it))) }),
            )
        }
        ReportKind.BUSINESS -> {
            val (a, b) = periodBefore(from, to)
            val now = closing(from, to, zone); val then = closing(a, b, zone)
            fun line(name: String, get: (Closing) -> Long) = row(w(name), Money(get(now)), Money(get(then)), change(get(now), get(then)))
            fun counts(name: String, get: (Closing) -> Int) = row(w(name), n(get(now)), n(get(then)), change(get(now).toLong(), get(then).toLong()))
            listOf(
                Section("Compared with ${show(a)} to ${show(b)}", listOf("", "This period", "Before", "Change"), listOf(
                    line("Sales") { it.salesPaise }, line("Parts cost") { it.profit.costPaise }, line("Profit") { it.profit.profitPaise }, line("Money received") { it.receivedPaise }, line("Not paid on these invoices") { it.duePaise },
                ), "Profit is sales less the cost of parts. Salaries and other expenses are not counted." + if (now.profit.unknown > 0) " ${now.profit.unknown} parts had no purchase price, so the real profit is lower." else ""),
                Section("Work", listOf("", "This period", "Before", "Change"), listOf(counts("Invoices") { it.invoices }, counts("Jobs done") { it.jobsDone }, counts("New requests") { it.requests })),
                Section("Sales by work type", listOf("Work type", "Items", "Sales"), sold.flatMap { it.lines }.groupBy { it.workTypeId }.map { (id, l) -> (workTypes[id]?.name ?: "?") to l }
                    .sortedByDescending { (_, l) -> l.sumOf { it.amountPaise } }.map { (name, l) -> row(w(name), n(l.size), Money(l.sumOf { it.amountPaise })) }),
            )
        }
        ReportKind.COLLECT -> {
            val owed = unpaid()
            fun age(i: Invoice) = ChronoUnit.DAYS.between(LocalDate.parse(i.date), today)
            val ages = listOf("0 to 30 days" to 0L..30L, "31 to 60 days" to 31L..60L, "Over 60 days" to 61L..Long.MAX_VALUE)
            listOf(
                Section("By age of the bill", listOf("Age", "Invoices", "To pay"), ages.map { (name, days) -> owed.filter { age(it).coerceAtLeast(0) in days }.let { l -> row(w(name), n(l.size), Money(l.sumOf(::duePaise))) } } + listOf(row(w("Total"), n(owed.size), Money(owed.sumOf(::duePaise))))),
                Section("By customer", listOf("Customer", "Phone", "Oldest bill", "Invoices", "To pay"), owed.groupBy { it.customerId }.toList().sortedByDescending { (_, l) -> l.sumOf(::duePaise) }
                    .map { (id, l) -> row(w(customer(id)), w(customers[id]?.phone ?: ""), w(show(l.first().date)), n(l.size), Money(l.sumOf(::duePaise))) }),
            )
        }
        ReportKind.TECHNICIANS -> {
            val cash = cashWithTechnicians()
            val shown = technicians.values.filter { t -> t.active || t.id in cash || sold.any { it.technicianId == t.id } }.sortedBy { it.name.lowercase() }
            listOf(
                Section("Work", listOf("Technician", "Jobs done", "Sales", "Days to finish", "Not home", "Open now"), shown.map { t ->
                    val jobs = sold.filter { it.technicianId == t.id && !soldAmc(it) }
                    val waits = jobs.mapNotNull { i -> requests[i.requestId]?.let { ChronoUnit.DAYS.between(LocalDate.parse(it.requestDate), LocalDate.parse(i.date)).coerceAtLeast(0) } }
                    val missed = this.jobs.values.filter { requests[it.requestId]?.technicianId == t.id }.sumOf { j -> j.notHomeAt.count { on(it) in from..to } }
                    row(w(t.name), n(jobs.size), Money(sold.filter { it.technicianId == t.id }.salesPaise()), if (waits.isEmpty()) w("") else Figure(waits.average(), 1), n(missed), n(requests.values.count { it.status == RequestStatus.PLACED && it.technicianId == t.id }))
                }, "Days to finish is the average from the request to the invoice."),
                Section("Cash", listOf("Technician", "Cash taken", "Handed over", "Still with them"), shown.map { t ->
                    row(w(t.name), Money(received(from, to).filter { it.technicianId == t.id && it.method == PayMethod.CASH }.sumOf { it.amountPaise }), Money(handovers.values.filter { it.technicianId == t.id && on(it.at) in from..to }.sumOf { it.amountPaise }), Money(cash[t.id] ?: 0))
                }, "Still with them is the amount today, from all days."),
            )
        }
        ReportKind.SERVICE -> {
            val next = nextServices()
            val overdue = next.filter { it.date < today }
            val contracts = amcs.values.filter(::isValid)
            val made = contracts.filter { a -> invoices[a.invoiceId]?.let { LocalDate.parse(it.date) in from..to } == true }
            listOf(
                Section("Services", listOf("", "Number"), listOf(row(w("Visits done"), n(sold.count { !soldAmc(it) })), row(w("Overdue now"), n(overdue.size)), row(w("Due in the next 30 days"), n(next.count { it.date in today..today.plusDays(30) })), row(w("Customers not interested"), n(followUps.values.count { it.stopped && on(it.at) in from..to })))),
                Section("AMC", listOf("", "Number", "Amount"), listOf(row(w("Sold"), n(made.size), Money(made.sumOf { invoices.getValue(it.invoiceId).totalPaise })), row(w("Active now"), n(contracts.count { it.covers(today) }), Money(contracts.filter { it.covers(today) }.sumOf { invoices[it.invoiceId]?.totalPaise ?: 0 })), row(w("To renew"), n(amcsToRenew(today).size), w("")))),
                Section("Contracts to renew", listOf("Customer", "Phone", "Purifier", "Ends", "Visits"), amcsToRenew(today).map { a -> row(w(customer(a.customerId)), w(customers[a.customerId]?.phone ?: ""), w(purifiers[a.purifierId]?.let { model(it.brandId, it.modelId) } ?: ""), w(show(a.to)), w("${visitsDone(a)} of ${a.visits}")) }),
                Section("Overdue services", listOf("Customer", "Phone", "Purifier", "Due on", "Days late"), overdue.map { d -> row(w(customer(d.invoice.customerId)), w(customers[d.invoice.customerId]?.phone ?: ""), w(d.purifier?.let { model(it.brandId, it.modelId) } ?: ""), w(show(d.date)), n(ChronoUnit.DAYS.between(d.date, today).toInt())) }),
            )
        }
        ReportKind.STOCK -> {
            val moved = movementsBetween(from, to, zone)
            val back = moved.filter { it.invoiceId != null }.groupBy { it.partId }.mapValues { (_, l) -> -l.sumOf { it.qty } }
            fun value(p: Part, n: Int) = partPrices[p.id]?.costPaise?.let { it * n }
            val all = parts.values.sortedBy { it.name.lowercase() }
            val bought = moved.filter { it.qty > 0 && it.invoiceId == null && (it.unitCostPaise != null && it.reason != "Opening stock" || it.supplierId != null) }
            listOf(
                Section("Summary", listOf("", "Value"), listOf(row(w("Stock at purchase price"), Money(all.sumOf { value(it, stock(it.id)) ?: 0 })), row(w("Bought in this period"), Money(bought.sumOf { it.qty * (it.unitCostPaise ?: 0) }))),
                    all.count { stock(it.id) > 0 && value(it, 1) == null }.let { if (it > 0) "Parts without a purchase price are not counted in the value: $it." else "" }),
                Section("Parts", listOf("Part", "In stock", "Used", "Value"), all.sortedByDescending { back[it.id] ?: 0 }.map { p -> row(w(p.name), n(stock(p.id)), n(back[p.id] ?: 0), value(p, stock(p.id))?.let(::Money) ?: w("")) }, "Most used first."),
                Section("Not used in this period", listOf("Part", "In stock"), all.filter { stock(it.id) > 0 && (back[it.id] ?: 0) <= 0 }.map { row(w(it.name), n(stock(it.id))) }),
                Section("To buy", listOf("Part", "In stock", "Warning at", "Supplier"), lowStock().map { row(w(it.name), n(stock(it.id)), n(it.lowStockAt), w(suppliers[partPrices[it.id]?.supplierId]?.name ?: "")) }),
                Section("Purchases by supplier", listOf("Supplier", "Pieces", "Amount"), bought.groupBy { it.supplierId }.map { (id, l) -> row(w(suppliers[id]?.name ?: "No supplier noted"), n(l.sumOf { it.qty }), Money(l.sumOf { it.qty * (it.unitCostPaise ?: 0) })) }),
                Section("With technicians", listOf("Technician", "Part", "Pieces"), all.flatMap { p -> carriers(p.id).map { (t, n) -> Triple(technician(t), p.name, n) } }.sortedBy { it.first }.map { (t, p, n) -> row(w(t), w(p), n(n)) }),
            )
        }
        ReportKind.CUSTOMERS -> {
            val valid = invoices.values.filter { it.cancelledAt == null }.groupBy { it.customerId }
            val first = (invoices.values.map { it.customerId to LocalDate.parse(it.date) } + requests.values.map { it.customerId to LocalDate.parse(it.requestDate) }).groupBy({ it.first }, { it.second }).mapValues { it.value.min() }
            val fresh = customers.values.filter { first[it.id]?.let { d -> d in from..to } == true }
            fun quiet(months: Long, until: Long?) = valid.mapValues { (_, l) -> LocalDate.parse(l.maxOf { it.date }) }
                .filter { (id, d) -> id in customers && d < today.minusMonths(months) && (until == null || d >= today.minusMonths(until)) }.toList().sortedBy { it.second }
                .map { (id, d) -> row(w(customer(id)), w(customers[id]?.phone ?: ""), w(show(d))) }
            listOf(
                Section("Summary", listOf("", "Number"), listOf(row(w("All customers"), n(customers.size)), row(w("New in this period"), n(fresh.size)), row(w("Bought in this period"), n(sold.map { it.customerId }.distinct().size)))),
                Section("Best customers", listOf("Customer", "Phone", "Invoices", "Sales"), sold.groupBy { it.customerId }.toList().sortedByDescending { (_, l) -> l.salesPaise() }.take(20).map { (id, l) -> row(w(customer(id)), w(customers[id]?.phone ?: ""), n(l.size), Money(l.salesPaise())) }),
                Section("New customers", listOf("Customer", "Phone", "Since"), fresh.sortedBy { first[it.id] }.map { row(w(it.name), w(it.phone), w(show(first.getValue(it.id)))) }),
                Section("No visit for 6 to 12 months", listOf("Customer", "Phone", "Last visit"), quiet(6, 12)),
                Section("No visit for over 12 months", listOf("Customer", "Phone", "Last visit"), quiet(12, null)),
            )
        }
        ReportKind.INQUIRIES -> {
            val asked = inquiries.values.filter { on(it.createdAt) in from..to }
            val closed = inquiries.values.filter { q -> q.closedAt?.let { on(it) in from..to } == true }
            val won = closed.count { it.status == InquiryStatus.SOLD }; val lost = closed.filter { it.status == InquiryStatus.LOST }
            listOf(
                Section("Summary", listOf("", "Number"), listOf(row(w("New inquiries"), n(asked.size)), row(w("Sold"), n(won)), row(w("Not sold"), n(lost.size)), row(w("Still open now"), n(inquiries.values.count { it.status == InquiryStatus.OPEN })), row(w("Sold out of 100 closed"), if (closed.isEmpty()) w("") else Figure(won * 100.0 / closed.size)))),
                Section("Why they did not buy", listOf("Reason", "Number"), lost.groupBy { it.lostReason.orEmpty().trim().lowercase() }.values.sortedByDescending { it.size }.map { l -> row(w(l.first().lostReason.orEmpty().trim().ifEmpty { "No reason" }), n(l.size)) }),
                Section("By place", listOf("Place", "Inquiries", "Sold"), asked.groupBy { it.place.trim().lowercase() }.values.sortedByDescending { it.size }.map { l -> row(w(l.first().place.trim().ifEmpty { "Not noted" }), n(l.size), n(l.count { it.status == InquiryStatus.SOLD })) }),
            )
        }
        ReportKind.PROBLEMS -> {
            val made = requests.values.filter { LocalDate.parse(it.requestDate) in from..to && it.status != RequestStatus.REJECTED }
            listOf(
                Section("Requests by model", listOf("Purifier", "Requests", "Customers", "Under warranty"), made.groupBy { it.brandId to it.modelId }.toList().sortedByDescending { it.second.size }
                    .map { (key, l) -> row(w(model(key.first, key.second)), n(l.size), n(l.map { it.customerId }.distinct().size), n(l.count { it.underWarranty })) }),
                Section("Most common problems", listOf("Problem", "Requests", "Most often on"), made.filter { it.details.isNotBlank() }.groupBy { it.details.trim().lowercase() }.values.sortedByDescending { it.size }.take(20)
                    .map { l -> row(w(l.first().details.trim()), n(l.size), w(l.groupBy { it.brandId to it.modelId }.maxBy { it.value.size }.key.let { model(it.first, it.second) })) }, "Problems count together when they are written the same way."),
                Section("Came back within 30 days", listOf("Customer", "Purifier", "Visit", "New request"), made.mapNotNull { r ->
                    val asked = LocalDate.parse(r.requestDate)
                    val before = invoices.values.filter { i -> i.cancelledAt == null && i.customerId == r.customerId && i.requestId != r.id && !soldAmc(i) && LocalDate.parse(i.date).let { it < asked && it >= asked.minusDays(30) } &&
                        (purifierOf(i)?.id ?: "") == (purifierOf(r)?.id ?: "") }.maxByOrNull { it.date } ?: return@mapNotNull null
                    row(w(customer(r.customerId)), w(model(r.brandId, r.modelId)), w(show(before.date)), w(show(r.requestDate)))
                }),
            )
        }
        ReportKind.GST -> {
            val taxed = sold.filter { it.gstRate != null }
            fun sums(l: List<Invoice>): List<Cell> { val g = l.map { Gst(it.totalPaise, it.gstRate!!) }; return listOf(Money(g.sumOf { it.taxablePaise }), Money(g.sumOf { it.centralPaise }), Money(g.sumOf { it.statePaise }), Money(l.salesPaise())) }
            val columns = listOf("Taxable value", "CGST", "SGST", "Total")
            listOf(
                Section("By month", listOf("Month") + columns, taxed.groupBy { YearMonth.parse(it.date.take(7)) }.toSortedMap().map { (m, l) -> listOf(w(m.format(MONTH))) + sums(l) } + if (taxed.isEmpty()) emptyList() else listOf(listOf(w("Total")) + sums(taxed)),
                    sold.count { it.gstRate == null }.let { if (it > 0) "$it invoices without GST are left out." else "" }),
                Section("By rate", listOf("Rate") + columns, taxed.groupBy { it.gstRate!! }.toSortedMap().map { (r, l) -> listOf(w("${java.math.BigDecimal.valueOf(r.toLong(), 2).stripTrailingZeros().toPlainString()}%")) + sums(l) }),
                Section("Invoices", listOf("Invoice", "Date", "Customer") + columns, taxed.sortedBy { it.number }.map { listOf(w(it.label), w(show(it.date)), w(customer(it.customerId))) + sums(listOf(it)) }),
            )
        }
        ReportKind.TARGET -> {
            val month = YearMonth.from(today)
            fun sales(m: YearMonth) = invoicesBetween(m.atDay(1), m.atEndOfMonth()).salesPaise()
            val goal = target.monthlyPaise; val done = sales(month)
            val daysLeft = ChronoUnit.DAYS.between(today, month.atEndOfMonth()).toInt() + 1
            fun reached(paise: Long): Cell = if (goal == 0L) w("") else w("${paise * 100 / goal}%")
            listOf(
                Section(month.format(MONTH), listOf("", "Amount"), listOfNotNull(row(w("Sales so far"), Money(done)), row(w("Target"), Money(goal)).takeIf { goal > 0 }, row(w("Reached"), reached(done)).takeIf { goal > 0 },
                    row(w("Still needed"), Money((goal - done).coerceAtLeast(0))).takeIf { goal > 0 }, row(w("Needed per day, $daysLeft days left"), Money((goal - done).coerceAtLeast(0) / daysLeft)).takeIf { goal > 0 }),
                    if (goal == 0L) "Set a target to see your progress." else ""),
                Section("Last six months", listOf("Month", "Sales", "Of today's target"), (1L..6L).map { month.minusMonths(it) }.map { m -> sales(m).let { row(w(m.format(MONTH)), Money(it), reached(it)) } }),
            )
        }
    }
    return Report(kind, if (kind.today) show(today) else if (from == to) show(from) else "${show(from)} to ${show(to)}", sections)
}

private fun Db.model(brandId: String, modelId: String) = "${brands[brandId]?.name ?: "?"} ${models[modelId]?.name ?: "?"}"

private fun change(now: Long, before: Long): Cell =
    if (before <= 0L) Words(if (now == before) "Same" else "New") else ((now - before) * 100 / before).let { Words(if (it > 0) "+$it%" else "$it%") }
