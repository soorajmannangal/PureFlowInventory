package com.pureflow.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pureflow.app.R
import com.pureflow.core.*
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val longDay = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH)
private val shortDay = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

fun List<Bar>.toColumns() = map {
    val dates = if (it.from == it.to) it.from.format(shortDay) else "${it.from.format(shortDay)} to ${it.to.format(shortDay)}"
    ChartColumn(it.from.format(shortDay), it.paise, "$dates: ${rupees(it.paise)}")
}

/** Each role starts with its own work. */
@Composable
fun HomeScreen(s: Session, go: (String) -> Unit) = when {
    s.user.admin -> AdminHome(s, go)
    s.user.role == Role.OWNER -> OwnerHome(s, go)
    s.user.role == Role.ACCOUNTANT -> AccountantHome(s, go)
    else -> TechnicianHome(s, go)
}

/** The shared frame: greeting and [figures] on the header, notices, then the role's own panels. */
@Composable
fun HomePage(s: Session, go: (String) -> Unit, figures: List<Pair<String, String>>, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Hero(s, figures, go)
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            UpdateCard(s)
            SyncBanner(s)
            NewMessages(s, go)
            content()
        }
    }

class Shortcut(val text: String, @DrawableRes val icon: Int, val route: String)

@Composable
fun QuickGrid(go: (String) -> Unit, shortcuts: List<Shortcut>) {
    for (row in shortcuts.chunked(3)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (q in row) Quick(q.text, q.icon) { go(q.route) }
        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
    }
}

private fun Db.openRequests() = requests.values.filter { it.status == RequestStatus.PLACED }.sortedBy { it.requestDate + it.id }

@Composable
private fun OwnerHome(s: Session, go: (String) -> Unit) {
    val today = LocalDate.now()
    val open = remember(s.db) { s.db.openRequests() }
    val low = remember(s.db) { s.db.lowStock() }
    HomePage(s, go, listOf(
        "Sales today" to rupees(remember(s.db, today) { s.db.invoicesBetween(today, today).salesPaise() }),
        "This month" to rupees(remember(s.db, today) { s.db.invoicesBetween(today.withDayOfMonth(1), today).salesPaise() }),
    )) {
        QuickGrid(go, listOf(
            Shortcut("Staff", R.drawable.ic_groups, "users"), Shortcut("Reports", R.drawable.ic_bar_chart, "reports"), Shortcut("Customers", R.drawable.ic_person, "customers"),
            Shortcut("New request", R.drawable.ic_build, "request/new"), Shortcut("New invoice", R.drawable.ic_receipt_long, "invoice/new"), Shortcut("Team", R.drawable.ic_insights, "team"),
        ))
        GettingStarted(s, go)
        Panel("Sales, last 7 days", action = "Reports", onAction = { go("reports") }) {
            ColumnChart(remember(s.db, today) { s.db.salesBars(today.minusDays(6), today).toColumns() })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Stat("${open.size}", "Open requests", R.drawable.ic_build, Tone.WATER, Modifier.weight(1f)) { go("requests") }
            Stat("${s.db.inquiries.values.count { it.status == InquiryStatus.OPEN }}", "Open inquiries", R.drawable.ic_storefront, Tone.GOOD, Modifier.weight(1f)) { go("inquiries") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Stat("${remember(s.db, today) { s.db.servicesOverdue(today).size }}", "Overdue services", R.drawable.ic_event_repeat, Tone.VIOLET, Modifier.weight(1f)) { go("due") }
            Stat("${low.size}", "Low stock", R.drawable.ic_inventory_2, Tone.BAD, Modifier.weight(1f)) { go("stock") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Stat(rupees(remember(s.db) { s.db.unpaid().sumOf(s.db::duePaise) }), "To collect", R.drawable.ic_currency_rupee, Tone.WARN, Modifier.weight(1f)) { go("payments") }
            Stat("${remember(s.db, today) { s.db.amcsToRenew(today).size }}", "AMC to renew", R.drawable.ic_verified_user, Tone.GOOD, Modifier.weight(1f)) { go("amcs") }
        }
        TodayPlan(s, go)
        Panel("Team this week", action = "See all", onAction = { go("team") }) {
            val team = remember(s.db, s.user, today) { s.db.team(s.user).map { it to s.db.performance(it, today.minusDays(6), today) } }
            if (team.isEmpty()) {
                Hint("Add your accountant and technicians, then send them their setup code.")
                FilledTonalButton({ go("users") }, Modifier.fillMaxWidth()) { Text("Add staff") }
            }
            for ((u, p) in team.take(5)) Item(
                u.name, if (u.role == Role.TECHNICIAN) "${p.jobs.size} done, ${p.open.size} open" else "${p.entered} records entered",
                leading = { Avatar(u.name, 44.dp, if (u.technicianId != null) s.db.technicianPhoto(u.technicianId!!) else s.db.profile(u.username).photo) }, end = { Chevron() },
            ) { go("team/${u.username}") }
        }
        LowStock(s, low, go)
    }
}

/** The owner's own home page, for the engineering admin to try. */
@Composable
fun OwnerHomeScreen(s: Session, go: (String) -> Unit, back: () -> Unit) {
    if (!s.can(Action.RUN_APP)) return Page("Not available", back) { padding -> PageColumn(padding) { Hint("This page is only for the engineering admin.") } }
    Page("Owner's home page", back, "Everything here works and saves under your name") { padding ->
        Box(Modifier.padding(padding).consumeWindowInsets(WindowInsets.statusBars)) { OwnerHome(s, go) }
    }
}

@Composable
private fun AccountantHome(s: Session, go: (String) -> Unit) {
    val today = LocalDate.now()
    val open = remember(s.db) { s.db.openRequests() }
    val toAssign = open.filter { it.technicianId == null }
    val calls = remember(s.db, today) { s.db.inquiriesToCall(today) }
    val due = remember(s.db, today) { s.db.servicesOverdue(today) + s.db.servicesDue(today, today.plusDays(7)) }
    HomePage(s, go, listOf("Calls to make" to "${calls.size}", "To assign" to "${toAssign.size}", "Services to book" to "${due.size}")) {
        QuickGrid(go, listOf(
            Shortcut("New inquiry", R.drawable.ic_storefront, "inquiry/new"), Shortcut("New request", R.drawable.ic_build, "request/new"), Shortcut("New invoice", R.drawable.ic_receipt_long, "invoice/new"),
            Shortcut("Customers", R.drawable.ic_groups, "customers"), Shortcut("Services due", R.drawable.ic_event_repeat, "due"), Shortcut("Payments", R.drawable.ic_currency_rupee, "payments"),
        ))
        ProfilePrompt(s, go)
        GettingStarted(s, go)
        TodayPlan(s, go)
        Panel("Call back today", action = "Inquiries", onAction = { go("inquiries") }) {
            if (calls.isEmpty()) Hint("Nobody to call back today.")
            for (q in calls.take(4)) InquiryItem(s, q) { go("inquiry/${q.id}") }
        }
        Panel("Needs a technician", action = "Requests", onAction = { go("requests") }) {
            if (toAssign.isEmpty()) Hint(if (open.isEmpty()) "No open requests." else "All ${open.size} open requests have a technician.")
            for (r in toAssign.take(4)) RequestItem(s, r) { go("request/${r.id}") }
        }
        Panel("Services to book", action = "See all", onAction = { go("due") }) {
            if (due.isEmpty()) Hint("Nothing overdue or due this week.")
            for (d in due.take(4)) DueItem(s, d) { go("invoice/${d.invoice.id}") }
        }
        LowStock(s, remember(s.db) { s.db.lowStock() }, go)
    }
}

@Composable
private fun TechnicianHome(s: Session, go: (String) -> Unit) {
    val today = LocalDate.now()
    val jobs = remember(s.db, s.user) { s.db.inOrder(s.db.openRequests().filter { s.user.isAssigned(it) }) }
    val now = jobs.count { s.db.job(it.id).date == "$today" }
    val cash = remember(s.db, s.user) { s.db.cashWithTechnicians()[s.user.technicianId] ?: 0 }
    val done = remember(s.db, s.user, today) { s.db.invoicesBetween(today.withDayOfMonth(1), today).filter { it.technicianId == s.user.technicianId && it.cancelledAt == null } }
    HomePage(s, go, listOf("Your open jobs" to "${jobs.size}", "Visits today" to "$now", "Done this month" to "${done.size}")) {
        LanguagePrompt(s)
        ProfilePrompt(s, go)
        Heading("Your jobs")
        if (jobs.isEmpty()) Panel { Empty(R.drawable.ic_task_alt, "No open jobs", "New jobs show up here when they are given to you.") }
        for (r in jobs.take(5)) Panel {
            val c = s.db.customers[r.customerId]
            RequestItem(s, r, calls = false) { go("request/${r.id}") }
            if (c != null) ContactRow(c.phone, c.address)
            Button({ go("invoice/new?request=${r.id}") }, Modifier.fillMaxWidth()) { Text("Finish and create invoice") }
        }
        if (jobs.size > 5) TextButton({ go("requests") }, Modifier.align(Alignment.CenterHorizontally)) { Text("See all ${jobs.size} jobs") }
        QuickGrid(go, listOf(
            Shortcut("New request", R.drawable.ic_build, "request/new"), Shortcut("Services due", R.drawable.ic_event_repeat, "due"), Shortcut("Stock", R.drawable.ic_inventory_2, "stock"),
            Shortcut("Day plan", R.drawable.ic_calendar_month, "plan"), Shortcut("Payments", R.drawable.ic_currency_rupee, "payments"),
        ))
        if (cash > 0) Panel(onClick = { go("payments") }) { Item("Cash with you", "Give it to the office", leading = { IconTile(R.drawable.ic_currency_rupee, Tone.WARN) }, end = { Text(rupees(cash), style = MaterialTheme.typography.titleMedium) }) }
        if (done.isNotEmpty()) Panel("Done recently", action = "Invoices", onAction = { go("invoices") }) {
            for (i in done.take(3)) InvoiceItem(s, i, s.db.customers[i.customerId]?.name ?: "Unknown customer") { go("invoice/${i.id}") }
        }
    }
}

@Composable
private fun TodayPlan(s: Session, go: (String) -> Unit) {
    val plan = remember(s.db, LocalDate.now()) { s.db.plan(LocalDate.now()) }
    Panel("Visits today", action = "Day plan", onAction = { go("plan") }) {
        if (plan.isEmpty()) Hint("No visits planned for today.")
        for (j in plan.take(4)) RequestItem(s, j.request, calls = false) { go("request/${j.request.id}") }
        if (plan.size > 4) Hint("${plan.size - 4} more")
    }
}

/** Shown to technicians until they have chosen a language on this phone. */
@Composable
private fun LanguagePrompt(s: Session) {
    if (s.viewing || s.helper != null || s.phone.lang != null) return
    Panel("Language / ഭാഷ") { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (l in Lang.entries) FilledTonalButton({ s.phone.setLang(l) }, Modifier.weight(1f)) { PlainText(l.label) } } }
}

@Composable
private fun LowStock(s: Session, low: List<Part>, go: (String) -> Unit) {
    if (low.isNotEmpty()) Panel("Running low", action = "Stock", onAction = { go("stock") }) {
        for (p in low.take(3)) Item(p.name, p.details, leading = { IconTile(R.drawable.ic_inventory_2, Tone.QUIET) }, end = { StockChip(s.db.stock(p.id), p) }) { go("part/${p.id}") }
    }
}

@Composable
private fun Hero(s: Session, figures: List<Pair<String, String>>, go: (String) -> Unit) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp)).background(HeaderBrush).statusBarsPadding().padding(20.dp),
    verticalArrangement = Arrangement.spacedBy(20.dp),
) {
    val greeting = when (LocalTime.now().hour) { in 4..11 -> "Good morning"; in 12..16 -> "Good afternoon"; else -> "Good evening" }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(greeting, color = OnHeaderSoft, style = MaterialTheme.typography.bodyMedium)
            Text(s.user.name, color = OnHeader, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(LocalDate.now().format(longDay), color = OnHeaderSoft, style = MaterialTheme.typography.bodyMedium)
        }
        MessagesButton(s, go)
        Box(Modifier.clip(CircleShape).clickable(onClickLabel = "Open your profile") { go("profile/${s.user.username}") }) {
            Avatar(s.user.name, 52.dp, s.db.profile(s.user.username).photo)
        }
    }
    Row(verticalAlignment = Alignment.Bottom) {
        @Composable
        fun RowScope.figure(label: String, value: String) = Column(Modifier.weight(1f)) {
            Text(label, color = OnHeaderSoft, style = MaterialTheme.typography.bodySmall)
            Text(value, color = OnHeader, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        }
        for ((label, value) in figures) figure(label, value)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val (icon, text) = when {
            s.sync.syncing -> R.drawable.ic_sync to "Syncing"
            s.sync.accessProblem != null || s.sync.offline -> R.drawable.ic_cloud_off to "Not connected"
            s.sync.pending.isNotEmpty() -> R.drawable.ic_sync to "Waiting to sync"
            else -> R.drawable.ic_cloud_done to "Everything is saved"
        }
        Ic(icon, 16.dp, OnHeaderSoft)
        Text(text, color = OnHeaderSoft, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun RowScope.Quick(text: String, @DrawableRes icon: Int, onClick: () -> Unit) = Surface(
    onClick, Modifier.weight(1f), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest,
) {
    Column(Modifier.padding(6.dp, 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        IconTile(icon, size = 40.dp)
        Text(text, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
    }
}

/** Asks staff to finish their own profile, until it is complete. */
@Composable
private fun ProfilePrompt(s: Session, go: (String) -> Unit) {
    val p = s.db.profile(s.user.username)
    if (p.complete || s.user.role == Role.OWNER) return
    Panel(onClick = { go("profile/${s.user.username}") }) {
        Item(
            "Complete your profile", "Still needed: " + p.steps.filter { !it.second }.joinToString(", ") { it.first.replaceFirstChar(Char::lowercase).replace("iD", "ID") },
            leading = { IconTile(R.drawable.ic_badge, Tone.VIOLET) }, end = { Chevron() },
        )
        Meter(p.done / p.steps.size.toFloat(), Tone.VIOLET)
    }
}

private class Step(val text: String, val done: Boolean, val route: String)

/** What a new shop still has to fill in before requests and invoices can be made. Disappears when complete. */
@Composable
private fun GettingStarted(s: Session, go: (String) -> Unit) {
    val steps = listOfNotNull(
        Step("Add your staff", s.db.users.size > 1, "users").takeIf { s.can(Action.MANAGE_USERS) },
        Step("Add your technicians", s.db.technicians.isNotEmpty(), "technicians"),
        Step("Add the brands you service", s.db.brands.isNotEmpty(), "lists/BRANDS"),
        Step("Add their models", s.db.models.isNotEmpty(), "lists/MODELS"),
        Step("Add your parts and stock", s.db.parts.isNotEmpty(), "stock"),
    )
    if (steps.all { it.done }) return
    Panel("Get your shop ready") {
        Meter(steps.count { it.done } / steps.size.toFloat(), Tone.GOOD)
        for (step in steps) Item(
            step.text, if (step.done) "Done" else "",
            leading = { if (step.done) IconTile(R.drawable.ic_check_circle, Tone.GOOD, 36.dp) else IconTile(R.drawable.ic_add, Tone.WATER, 36.dp) }, end = { Chevron() },
        ) { go(step.route) }
    }
}

@Composable
fun DueItem(s: Session, d: Due, modifier: Modifier = Modifier, onClick: (() -> Unit)?) {
    val c = s.db.customers[d.invoice.customerId]
    val on = d.date.toString()
    val days = daysFromToday(on)
    Item(
        c?.name ?: "Unknown customer", listOfNotNull(d.purifier?.let(s.db::labelOf), "Last visit ${day(d.invoice.date)}", d.followUp?.note?.ifBlank { null }).joinToString("\n"), modifier, leading = { Avatar(c?.name ?: "?") },
        end = { if (c != null) CallButton(c.phone) },
        chips = {
            if (d.openRequest != null) Chip("Request is open", Tone.GOOD, R.drawable.ic_build)
            when {
                d.followUp != null -> Chip(if (days < 0) "Call was due ${day(on)}" else if (days == 0L) "Call today" else "Call on ${day(on)}", if (days < 0) Tone.BAD else Tone.WATER, R.drawable.ic_call)
                days < 0 -> Chip("Overdue since ${day(on)}", Tone.BAD, R.drawable.ic_warning)
                days == 0L -> Chip("Due today", Tone.WARN, R.drawable.ic_schedule)
                days == 1L -> Chip("Due tomorrow", Tone.WARN, R.drawable.ic_schedule)
                else -> Chip("Due in $days days, ${day(on)}", Tone.WATER, R.drawable.ic_calendar_month)
            }
        },
        onClick = onClick,
    )
}

private enum class DueFilter(val label: String) { OVERDUE("Overdue"), WEEK("Next 7 days"), MONTH("Next 30 days"), DATES("Choose dates") }

@Composable
fun DueScreen(s: Session, go: (String) -> Unit, back: () -> Unit) {
    val today = LocalDate.now()
    var from by rememberSaveable { mutableStateOf(today) }
    var to by rememberSaveable { mutableStateOf(today.plusDays(90)) }
    var pick by rememberSaveable { mutableStateOf(DueFilter.MONTH) }
    val list = remember(s.db, s.user, pick, from, to, today) {
        when (pick) {
            DueFilter.OVERDUE -> s.db.servicesOverdue(today)
            DueFilter.WEEK -> s.db.servicesDue(today, today.plusDays(7))
            DueFilter.MONTH -> s.db.servicesDue(today, today.plusDays(30))
            DueFilter.DATES -> s.db.servicesDue(from, to)
        }.filter { s.user.canSee(it.invoice) }
    }
    val context = LocalContext.current
    var calling by remember { mutableStateOf<Due?>(null) }
    var stopping by remember { mutableStateOf<Due?>(null) }
    Page("Services due", back, "Customers to call for their next service") { padding ->
        PageList(padding) {
            item { Choices(DueFilter.entries, pick, { it.label }) { pick = it } }
            if (pick == DueFilter.DATES) item { Panel { DateRange(from, to) { a, b -> from = a; to = b } } }
            if (list.isEmpty()) item { Empty(R.drawable.ic_event_repeat, "No services here", "Service dates come from your invoices.") }
            items(list, key = { it.invoice.id }) { d ->
                Panel {
                    DueItem(s, d) { go("invoice/${d.invoice.id}") }
                    if (d.openRequest != null) FilledTonalButton({ go("request/${d.openRequest!!.id}") }, Modifier.fillMaxWidth()) { Text("Open service request") }
                    else FilledTonalButton({ go("request/new?customer=${d.invoice.customerId}" + (d.purifier?.let { "&purifier=${it.id}" } ?: "")) }, Modifier.fillMaxWidth()) { Text("Create service request") }
                    val c = s.db.customers[d.invoice.customerId]
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (c != null) OutlinedButton({ context.whatsApp(c.phone, s.db.serviceText(d)) }, Modifier.weight(1f), contentPadding = PaddingValues(6.dp)) { Text("WhatsApp") }
                        OutlinedButton({ calling = d }, Modifier.weight(1f), contentPadding = PaddingValues(6.dp)) { Text("Call later") }
                    }
                    TextButton({ stopping = d }, Modifier.align(Alignment.CenterHorizontally)) { Text("Customer is not interested") }
                }
            }
        }
    }
    calling?.let { d ->
        var again by remember { mutableStateOf(today.plusDays(7)) }
        var note by remember { mutableStateOf("") }
        FormDialog("Call again later", "Save", !s.busy, { calling = null }, {
            s.save(SaveFollowUp(newId(), s.user.username, nowIso(), FollowUp(d.invoice.id, again.toString(), note = note, by = "", at = ""))) { calling = null }
        }) { DateField("Call again on", again, Modifier.fillMaxWidth()) { again = it }; Field("Note (optional)", note, { note = it }) }
    }
    stopping?.let { d ->
        ReasonDialog("Stop reminding?", "This service leaves the list. The next invoice for this customer plans a new one.", "Stop reminding", { stopping = null }) {
            stopping = null
            s.save(SaveFollowUp(newId(), s.user.username, nowIso(), FollowUp(d.invoice.id, stopped = true, note = it, by = "", at = ""))) {}
        }
    }
}
