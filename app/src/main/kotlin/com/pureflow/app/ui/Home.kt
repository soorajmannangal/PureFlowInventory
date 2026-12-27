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

@Composable
fun HomeScreen(s: Session, go: (String) -> Unit) {
    val today = LocalDate.now()
    val open = remember(s.db, s.user) {
        s.db.requests.values.filter { it.status == RequestStatus.PLACED && s.user.canSee(it) }.sortedBy { it.requestDate + it.id }
    }
    val due = remember(s.db, s.user, today) { s.db.servicesDue(today, today.plusDays(14)).filter { s.user.canSee(it) } }
    val overdue = remember(s.db, s.user, today) { s.db.servicesOverdue(today).count { s.user.canSee(it) } }
    val low = remember(s.db) { s.db.lowStock() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Hero(s, today, open.size, go)
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            UpdateCard(s)
            SyncBanner(s)
            val quick = listOfNotNull(
                Shortcut("New request", R.drawable.ic_build, "request/new"),
                Shortcut("New invoice", R.drawable.ic_receipt_long, "invoice/new").takeIf { s.can(Action.INVOICE_ANYONE) },
                Shortcut("New inquiry", R.drawable.ic_storefront, "inquiry/new").takeIf { s.can(Action.MANAGE_INQUIRIES) },
                Shortcut("Customers", R.drawable.ic_groups, "customers").takeIf { s.can(Action.SEE_CUSTOMERS) },
                Shortcut("Services due", R.drawable.ic_event_repeat, "due"),
                Shortcut("Users", R.drawable.ic_person_add, "users").takeIf { s.can(Action.MANAGE_USERS) },
            )
            for (row in quick.chunked(3)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (q in row) Quick(q.text, q.icon) { go(q.route) }
            }
            ProfilePrompt(s, go)
            if (s.can(Action.EDIT_LISTS)) GettingStarted(s, go)
            // Technicians already have this number in the header.
            if (s.can(Action.ASSIGN_REQUEST)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Stat("${open.size}", "Open requests", R.drawable.ic_build, Tone.WATER, Modifier.weight(1f)) { go("requests") }
                Stat("${open.count { it.technicianId == null }}", "Not assigned", R.drawable.ic_schedule, Tone.WARN, Modifier.weight(1f)) { go("requests") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Stat("$overdue", "Overdue services", R.drawable.ic_event_repeat, Tone.VIOLET, Modifier.weight(1f)) { go("due") }
                Stat("${low.size}", "Low stock", R.drawable.ic_inventory_2, Tone.BAD, Modifier.weight(1f)) { go("stock") }
            }
            if (s.can(Action.SEE_SALES) && s.db.invoices.isNotEmpty()) Panel("Sales, last 7 days", action = "Reports", onAction = { go("reports") }) {
                ColumnChart(remember(s.db, today) { s.db.salesBars(today.minusDays(6), today).toColumns() })
            }
            if (s.can(Action.MANAGE_INQUIRIES) && s.db.inquiries.isNotEmpty()) {
                val calls = remember(s.db, today) { s.db.inquiriesToCall(today) }
                val openInquiries = s.db.inquiries.values.count { it.status == InquiryStatus.OPEN }
                Panel("Sale inquiries", action = "See all ($openInquiries)", onAction = { go("inquiries") }) {
                    if (calls.isEmpty()) Hint("Nobody to call back today.")
                    for (q in calls.take(3)) InquiryItem(s, q) { go("inquiry/${q.id}") }
                }
            }
            Panel("Waiting longest", action = "All requests", onAction = { go("requests") }) {
                if (open.isEmpty()) Hint("No open requests. You are all caught up.")
                for (r in open.take(3)) RequestItem(s, r) { go("request/${r.id}") }
            }
            Panel("Services due soon", action = "See all", onAction = { go("due") }) {
                if (due.isEmpty()) Hint("Nothing due in the next 14 days.")
                for (i in due.take(3)) DueItem(s, i) { go("invoice/${i.id}") }
            }
            if (low.isNotEmpty()) Panel("Running low", action = "Stock", onAction = { go("stock") }) {
                for (p in low.take(3)) Item(p.name, p.details, leading = { IconTile(R.drawable.ic_inventory_2, Tone.QUIET) }, end = { StockChip(s.db.stock(p.id), p) }) { go("part/${p.id}") }
            }
        }
    }
}

@Composable
private fun Hero(s: Session, today: LocalDate, open: Int, go: (String) -> Unit) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp)).background(HeaderBrush).statusBarsPadding().padding(20.dp),
    verticalArrangement = Arrangement.spacedBy(20.dp),
) {
    val greeting = when (LocalTime.now().hour) { in 4..11 -> "Good morning"; in 12..16 -> "Good afternoon"; else -> "Good evening" }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(greeting, color = OnHeaderSoft, style = MaterialTheme.typography.bodyMedium)
            Text(s.user.name, color = OnHeader, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(today.format(longDay), color = OnHeaderSoft, style = MaterialTheme.typography.bodyMedium)
        }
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
        if (s.can(Action.SEE_SALES)) {
            figure("Sales today", rupees(remember(s.db, today) { s.db.invoicesBetween(today, today).salesPaise() }))
            figure("This month", rupees(remember(s.db, today) { s.db.invoicesBetween(today.withDayOfMonth(1), today).salesPaise() }))
        } else {
            figure(if (s.can(Action.SEE_ALL_REQUESTS)) "Open requests" else "Your open jobs", "$open")
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val (icon, text) = when {
            s.sync.syncing -> R.drawable.ic_sync to "Syncing"
            s.sync.accessProblem != null || s.sync.offline -> R.drawable.ic_cloud_off to "Not connected"
            s.sync.pending.isNotEmpty() -> R.drawable.ic_sync to "Waiting to sync"
            else -> R.drawable.ic_cloud_done to "Everything is saved to GitHub"
        }
        Ic(icon, 16.dp, OnHeaderSoft)
        Text(text, color = OnHeaderSoft, style = MaterialTheme.typography.bodySmall)
    }
}

private class Shortcut(val text: String, @DrawableRes val icon: Int, val route: String)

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
fun DueItem(s: Session, i: Invoice, modifier: Modifier = Modifier, onClick: (() -> Unit)?) {
    val c = s.db.customers[i.customerId]
    val days = daysFromToday(i.nextServiceDate)
    Item(
        c?.name ?: "Unknown customer", "Last visit ${day(i.date)}", modifier, leading = { Avatar(c?.name ?: "?") },
        end = { if (c != null) CallButton(c.phone) },
        chips = {
            when {
                days < 0 -> Chip("Overdue since ${day(i.nextServiceDate)}", Tone.BAD, R.drawable.ic_warning)
                days == 0L -> Chip("Due today", Tone.WARN, R.drawable.ic_schedule)
                days == 1L -> Chip("Due tomorrow", Tone.WARN, R.drawable.ic_schedule)
                else -> Chip("Due in $days days, ${day(i.nextServiceDate)}", Tone.WATER, R.drawable.ic_calendar_month)
            }
        },
        onClick = onClick,
    )
}

private enum class Due(val label: String) { OVERDUE("Overdue"), WEEK("Next 7 days"), MONTH("Next 30 days"), DATES("Choose dates") }

@Composable
fun DueScreen(s: Session, go: (String) -> Unit, back: () -> Unit) {
    val today = LocalDate.now()
    var from by rememberSaveable { mutableStateOf(today) }
    var to by rememberSaveable { mutableStateOf(today.plusDays(90)) }
    var pick by rememberSaveable { mutableStateOf(Due.MONTH) }
    val list = remember(s.db, s.user, pick, from, to, today) {
        when (pick) {
            Due.OVERDUE -> s.db.servicesOverdue(today)
            Due.WEEK -> s.db.servicesDue(today, today.plusDays(7))
            Due.MONTH -> s.db.servicesDue(today, today.plusDays(30))
            Due.DATES -> s.db.servicesDue(from, to)
        }.filter { s.user.canSee(it) }
    }
    Page("Services due", back, "Customers to call for their next service") { padding ->
        PageList(padding) {
            item { Choices(Due.entries, pick, { it.label }) { pick = it } }
            if (pick == Due.DATES) item { Panel { DateRange(from, to) { a, b -> from = a; to = b } } }
            if (list.isEmpty()) item { Empty(R.drawable.ic_event_repeat, "No services here", "Service dates come from your invoices.") }
            items(list, key = { it.id }) { i ->
                Panel {
                    DueItem(s, i) { go("invoice/${i.id}") }
                    FilledTonalButton({ go("request/new?customer=${i.customerId}") }, Modifier.fillMaxWidth()) { Text("Create service request") }
                }
            }
        }
    }
}
