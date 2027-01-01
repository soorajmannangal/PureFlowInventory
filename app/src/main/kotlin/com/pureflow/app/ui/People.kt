package com.pureflow.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pureflow.app.R
import com.pureflow.core.*
import java.time.LocalDate

@Composable
fun CustomersScreen(s: Session, go: (String) -> Unit, back: (() -> Unit)?) {
    var search by rememberSaveable { mutableStateOf("") }
    val list = remember(s.db, search) {
        val q = search.trim()
        s.db.customers.values.filter { it.name.contains(q, true) || it.phone.contains(q) || it.address.contains(q, true) }.sortedBy { it.name.lowercase() }
    }
    val visits = remember(s.db) { s.db.invoices.values.filter { it.cancelledAt == null }.groupBy { it.customerId }.mapValues { (_, l) -> l.maxOf { it.date } } }
    Page("Customers", back, "${s.db.customers.size} in total") { padding ->
        PageList(padding) {
            item { SearchField("Search name, number or address", search) { search = it } }
            if (list.isEmpty()) item {
                if (search.isEmpty()) Empty(R.drawable.ic_groups, "No customers yet", "They are added with their first request or invoice.")
                else Empty(R.drawable.ic_search, "No customers found", "Try part of the name or number.")
            }
            items(list, key = { it.id }) { c ->
                ItemCard(
                    c.name, "${c.phone}\n${c.address}".trim(), { Avatar(c.name) }, { CallButton(c.phone) },
                    visits[c.id]?.let { last -> { Chip("Last visit ${day(last)}", Tone.QUIET, R.drawable.ic_history) } }, isPicked("customer/${c.id}"),
                ) { go("customer/${c.id}") }
            }
        }
    }
}

@Composable
fun CustomerScreen(s: Session, id: String, go: (String) -> Unit, back: () -> Unit) {
    val c = s.db.customers[id]
    val requests = remember(s.db, id) { s.db.requests.values.filter { it.customerId == id }.sortedByDescending { it.requestDate } }
    val invoices = remember(s.db, id) { s.db.invoices.values.filter { it.customerId == id }.sortedByDescending { it.number } }
    var editing by remember { mutableStateOf(false) }
    Page(c?.name ?: "Customer", back, actions = {
        if (c != null && s.can(Action.SEE_CUSTOMERS)) IconButton({ editing = true }) { Ic(R.drawable.ic_edit, label = "Edit customer") }
    }, bottom = if (c == null) null else ({ SaveButton("New request", s) { go("request/new?customer=$id") } })) { padding ->
        PageList(padding) {
            item { CustomerCard(c) }
            item {
                Panel {
                    val valid = invoices.filter { it.cancelledAt == null }
                    if (!c?.email.isNullOrBlank()) Fact("Email", c!!.email)
                    Fact("Next service", s.db.nextServices().firstOrNull { it.invoice.customerId == id }?.let { day(it.date.toString()) } ?: "Not planned")
                    s.db.dueFrom(id).let { if (it > 0) Fact("Still to pay", rupees(it)) }
                    if (s.can(Action.SEE_SALES)) Fact("Total billed", rupees(valid.salesPaise()))
                }
            }
            if (c != null) item { PurifiersPanel(s, id, go) }
            item { Heading("Requests (${requests.size})") }
            items(requests, key = { "r" + it.id }) { r ->
                ItemCard(s.db.product(r), r.details, { IconTile(R.drawable.ic_build) }, chips = {
                    StatusChip(r); Chip(day(r.requestDate), Tone.QUIET, R.drawable.ic_calendar_month)
                }) { go("request/${r.id}") }
            }
            item { Heading("Invoices (${invoices.size})") }
            items(invoices, key = { "i" + it.id }) { i ->
                Panel(onClick = { go("invoice/${i.id}") }) { InvoiceItem(s, i, i.lines.map { s.db.workTypes[it.workTypeId]?.name ?: "?" }.distinct().joinToString(", ")) }
            }
        }
    }
    if (editing && c != null) EditCustomerDialog(s, c) { editing = false }
}

private fun Db.openJobs(technicianId: String) = requests.values.filter { it.technicianId == technicianId && it.status == RequestStatus.PLACED }

@Composable
fun TechniciansScreen(s: Session, go: (String) -> Unit, back: () -> Unit) {
    var adding by remember { mutableStateOf(false) }
    val list = remember(s.db) { s.db.technicians.values.sortedWith(compareBy({ !it.active }, { it.name.lowercase() })) }
    Page("Technicians", back, "People who visit customers", fab = { AddButton("New technician") { adding = true } }) { padding ->
        PageList(padding) {
            if (list.isEmpty()) item { Empty(R.drawable.ic_engineering, "No technicians yet", "Add the people who visit customers, so you can give them jobs.") }
            items(list, key = { it.id }) { t ->
                val open = s.db.openJobs(t.id).size
                ItemCard(t.name, listOf(t.phone, t.details).filter(String::isNotBlank).joinToString("\n"), { Avatar(t.name, 48.dp, s.db.technicianPhoto(t.id)) }, { if (t.phone.isNotBlank()) CallButton(t.phone) }, {
                    if (!t.active) Chip("Not active", Tone.QUIET, R.drawable.ic_block)
                    else if (open == 0) Chip("Free", Tone.GOOD, R.drawable.ic_check_circle)
                    else Chip(if (open == 1) "1 open job" else "$open open jobs", Tone.WATER, R.drawable.ic_build)
                    if (s.db.users.values.any { it.active && it.technicianId == t.id }) Chip("Has a login", Tone.QUIET, R.drawable.ic_phone_android)
                }) { go("technician/${t.id}") }
            }
        }
    }
    if (adding) EntryDialog(s, ListKind.TECHNICIANS, null) { adding = false }
}

@Composable
fun TechnicianScreen(s: Session, id: String, go: (String) -> Unit, back: () -> Unit) {
    var editing by remember { mutableStateOf(false) }
    val t = s.db.technicians[id]
    val today = LocalDate.now()
    val open = remember(s.db, id) { s.db.openJobs(id).sortedBy { it.requestDate + it.id } }
    val month = remember(s.db, id, today) { s.db.invoicesBetween(today.minusDays(29), today).filter { it.technicianId == id && it.cancelledAt == null } }
    val recent = remember(s.db, id) { s.db.invoices.values.filter { it.technicianId == id }.sortedByDescending { it.number }.take(10) }
    Page(t?.name ?: "Technician", back, actions = { if (t != null) IconButton({ editing = true }) { Ic(R.drawable.ic_edit, label = "Edit technician") } }) { padding ->
        PageList(padding) {
            if (t == null) return@PageList
            item {
                Panel {
                    Item(t.name, listOf(t.phone, t.details).filter(String::isNotBlank).joinToString("\n"), leading = { Avatar(t.name, 56.dp, s.db.technicianPhoto(t.id)) }, chips = {
                        if (t.active) Chip("Active", Tone.GOOD, R.drawable.ic_check_circle) else Chip("Not active", Tone.QUIET, R.drawable.ic_block)
                    })
                    ContactRow(t.phone)
                }
            }
            item {
                Panel("Last 30 days") {
                    Fact("Jobs billed", "${month.size}")
                    if (s.can(Action.SEE_SALES)) Fact("Sales", rupees(month.salesPaise()))
                }
            }
            if (s.can(Action.MANAGE_USERS)) item {
                val login = s.db.users.values.firstOrNull { it.active && it.technicianId == id }
                Panel("PureFlow login") {
                    if (login != null) Item(login.name, "Username ${login.username}", leading = { IconTile(R.drawable.ic_phone_android) }, end = { Chevron() }) { go("user/${login.username}") }
                    else {
                        Hint("${t.name} cannot open PureFlow yet. With a login they see their own jobs and make their own invoices.")
                        FilledTonalButton({ go("user/new?technician=$id") }, Modifier.fillMaxWidth()) { Text("Create login") }
                    }
                }
            }
            item { Heading("Open jobs (${open.size})") }
            if (open.isEmpty()) item { Hint("No open jobs.") }
            items(open, key = { "r" + it.id }) { r -> Panel(onClick = { go("request/${r.id}") }) { RequestItem(s, r, onClick = null) } }
            item { Heading("Recent invoices") }
            if (recent.isEmpty()) item { Hint("No invoices yet.") }
            items(recent, key = { "i" + it.id }) { i -> Panel(onClick = { go("invoice/${i.id}") }) { InvoiceItem(s, i, s.db.customers[i.customerId]?.name ?: "Unknown customer") } }
        }
    }
    if (editing) EntryDialog(s, ListKind.TECHNICIANS, id) { editing = false }
}

private enum class Span(val label: String, val days: Long) { WEEK("7 days", 7), MONTH("30 days", 30), QUARTER("90 days", 90), YEAR("12 months", 365) }

@Composable
fun ReportsScreen(s: Session, go: (String) -> Unit, back: () -> Unit) {
    if (!s.can(Action.SEE_REPORTS)) return Page("Reports", back) { padding -> PageColumn(padding) { Hint("Only owners can see reports.") } }
    var span by rememberSaveable { mutableStateOf(Span.MONTH) }
    val today = LocalDate.now()
    val from = today.minusDays(span.days - 1)
    val invoices = remember(s.db, from) { s.db.invoicesBetween(from, today).filter { it.cancelledAt == null } }
    val before = remember(s.db, from) { s.db.invoicesBetween(from.minusDays(span.days), from.minusDays(1)).salesPaise() }
    val work = remember(invoices) { s.db.workByTechnician(invoices) }
    val parts = remember(invoices) { s.db.partsUsed(invoices).take(8) }
    val total = invoices.salesPaise()
    Page("Reports", back, "${day(from.toString())} to ${day(today.toString())}") { padding ->
        PageColumn(padding) {
            Panel("Reports to share") {
                for (k in ReportKind.entries) Item(k.title, k.about, leading = { IconTile(R.drawable.ic_bar_chart, size = 40.dp) }, end = { Chevron() }) { go("report/$k") }
            }
            Heading("At a glance")
            Choices(Span.entries, span, { it.label }) { span = it }
            Panel("Sales") {
                Text(rupees(total), style = MaterialTheme.typography.displaySmall)
                Hint("The ${span.label} before: ${rupees(before)}")
                ColumnChart(remember(s.db, from) { s.db.salesBars(from, today).toColumns() })
                HorizontalDivider()
                Fact("Invoices", "${invoices.size}")
                Fact("Average", if (invoices.isEmpty()) "" else rupees(total / invoices.size))
                Fact("New requests", "${s.db.requests.values.count { LocalDate.parse(it.requestDate) in from..today }}")
            }
            Panel("Profit") {
                val p = remember(invoices) { s.db.profit(invoices) }
                Figures("Sales" to rupees(p.salesPaise), "Parts cost" to rupees(p.costPaise), "Profit" to rupees(p.profitPaise))
                Hint("Sales less what the used parts cost. Salaries and other expenses are not counted." + if (p.unknown > 0) " ${p.unknown} parts had no purchase price, so the real profit is lower." else "")
            }
            Panel("Payments") {
                val received = remember(s.db, from) { s.db.received(from, today).sumOf { it.amountPaise } }
                Figures("Received" to rupees(received), "Still to collect" to rupees(remember(s.db) { s.db.unpaid().sumOf(s.db::duePaise) }))
            }
            Panel("Sales by technician") {
                if (work.isEmpty()) Hint("No invoices in this period.")
                for (w in work) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Item(w.technician.name, if (w.jobs == 1) "1 job" else "${w.jobs} jobs", leading = { Avatar(w.technician.name, 36.dp, s.db.technicianPhoto(w.technician.id)) }, end = { Text(rupees(w.paise), style = MaterialTheme.typography.titleSmall) })
                    Meter(w.paise.toFloat() / maxOf(work.first().paise, 1))
                }
            }
            Panel("Most used parts") {
                if (parts.isEmpty()) Hint("No parts used in this period.")
                for ((p, n) in parts) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row { Text(p.name, Modifier.weight(1f)); Text("$n used", style = MaterialTheme.typography.titleSmall) }
                    Meter(n.toFloat() / parts.first().second)
                }
            }
        }
    }
}
