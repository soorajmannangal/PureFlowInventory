package com.pureflow.app.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pureflow.app.R
import com.pureflow.core.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val longDay = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH)
private val shortDay = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private fun invoices(n: Int) = if (n == 1) "1 invoice" else "$n invoices"
private fun jobs(n: Int) = if (n == 1) "1 job" else "$n jobs"

/**
 * Work in the shop that may be waiting. [waiting] names what needs a look, each under a key that changes when
 * it gets worse. [counts] is false for what is only worth knowing.
 */
private class ShopTile(val value: String, val title: String, val detail: String, val icon: Int, val waiting: Map<String, String>, val route: String, val counts: Boolean = true) {
    val names get() = waiting.values.distinct().let { all -> all.take(3).joinToString() + if (all.size > 3) " and ${all.size - 3} more" else "" }
}

private fun shopToday(db: Db, today: LocalDate): List<ShopTile> {
    fun customer(id: String) = db.customers[id]?.name ?: "Unknown customer"
    val open = db.requests.values.filter { it.status == RequestStatus.PLACED }
    val unassigned = open.filter { it.technicianId == null }
    val inquiries = db.inquiries.values.count { it.status == InquiryStatus.OPEN }
    val calls = db.inquiriesToCall(today)
    val overdue = db.servicesOverdue(today)
    val toBook = overdue.filter { it.openRequest == null }
    val low = db.lowStock()
    val amcs = db.amcsToRenew(today)
    val unpaid = db.unpaid()
    return listOf(
        ShopTile(
            "${open.size}", "Open requests", when { open.isEmpty() -> "Nothing waiting"; unassigned.isEmpty() -> "All have a technician"; unassigned.size == 1 -> "1 has no technician"; else -> "${unassigned.size} have no technician" },
            R.drawable.ic_build, unassigned.associate { it.id to customer(it.customerId) }, "requests",
        ),
        ShopTile("$inquiries", "Open inquiries", if (calls.isEmpty()) "Nobody to call today" else "${calls.size} to call today", R.drawable.ic_storefront, calls.associate { "${it.id} ${it.followUpDate}" to it.name }, "inquiries"),
        ShopTile(
            "${overdue.size}", "Overdue services", if (overdue.isEmpty()) "Nothing overdue" else if (toBook.isEmpty()) "All have a request" else "${toBook.size} not booked yet",
            R.drawable.ic_event_repeat, toBook.associate { "${it.invoice.id} ${it.date}" to customer(it.invoice.customerId) }, "due",
        ),
        ShopTile(
            "${low.size}", "Low stock", if (low.isEmpty()) "Nothing running out" else "Parts running out", R.drawable.ic_inventory_2,
            buildMap { for (p in low) { val left = db.stock(p.id); val text = "${p.name} $left left"; put(p.id, text); if (left <= 0) put("${p.id} out", text) } }, "stock",
        ),
        ShopTile(
            "${amcs.size}", "AMC to renew", amcs.firstOrNull()?.let { val end = LocalDate.parse(it.to); (if (end < today) "Ended " else "Ends ") + end.format(shortDay) } ?: "None ending soon",
            R.drawable.ic_verified_user, buildMap { for (a in amcs) { put(a.id, customer(a.customerId)); if (LocalDate.parse(a.to) < today) put("${a.id} ended", customer(a.customerId)) } }, "amcs",
        ),
        ShopTile(rupees(unpaid.sumOf(db::duePaise)), "To collect", if (unpaid.isEmpty()) "Everything is paid" else "From ${invoices(unpaid.size)}", R.drawable.ic_currency_rupee, emptyMap(), "payments", counts = false),
    )
}

/**
 * What this person has looked at and closed, kept on this phone. A closed tile stays closed until something in it
 * is new. What is no longer waiting is forgotten, so it counts again if it returns.
 */
private class Closed(private val prefs: SharedPreferences, private val username: String) {
    private val keys = mutableStateMapOf<String, Set<String>>()
    private fun name(t: ShopTile) = "closed $username ${t.title}"
    private fun of(t: ShopTile) = keys[t.title] ?: prefs.getStringSet(name(t), null).orEmpty().toSet()
    private fun set(t: ShopTile, value: Set<String>) { keys[t.title] = value; prefs.edit().putStringSet(name(t), value).apply() }
    fun has(t: ShopTile) = t.waiting.isNotEmpty() && of(t).containsAll(t.waiting.keys)
    fun close(t: ShopTile) = set(t, t.waiting.keys.toSet())
    fun reopen(t: ShopTile) = set(t, emptySet())
    fun forgetOld(tiles: List<ShopTile>) { for (t in tiles) of(t).let { old -> val now = old intersect t.waiting.keys; if (now.size < old.size) set(t, now) } }
}

/** An owner's home page: a profile of the owner and of the shop. */
@Composable
fun OwnerHome(s: Session, go: (String) -> Unit) {
    val today = LocalDate.now()
    val tiles = remember(s.db, today) { shopToday(s.db, today) }
    val plan = remember(s.db, today) { s.db.plan(today) }
    val context = LocalContext.current
    val closed = remember(s.user.username) { Closed(context.getSharedPreferences("owner front", Context.MODE_PRIVATE), s.user.username) }
    LaunchedEffect(tiles, closed) { closed.forgetOld(tiles) }
    val waiting = tiles.filter { it.waiting.isNotEmpty() }
    var looking by rememberSaveable { mutableStateOf(false) }
    if (looking) NeedsALook(waiting, closed, go) { looking = false }
    FrontPage(
        s, go, "owner front", listOf("Today", "Sales", "Team", "Shop"),
        FrontStatus(tiles.filter { it.counts }.map { it.title to if (it.waiting.isEmpty() || closed.has(it)) Verdict.GOOD else Verdict.LATE }, "Your shop today", if (waiting.isEmpty()) "Nothing is waiting" else "Nothing new to look at"),
        listOf(
            FrontFigure(rupees(remember(s.db, today) { s.db.invoicesBetween(today, today).salesPaise() }), "Sales today", "invoices"),
            FrontFigure(rupees(remember(s.db, today) { s.db.invoicesBetween(today.withDayOfMonth(1), today).salesPaise() }), "This month", "reports"),
            FrontFigure("${plan.size}", "Visits today", "plan"),
        ),
        showSaved = true, onStatus = { looking = true }.takeIf { waiting.isNotEmpty() },
    ) { tab ->
        when (tab) {
            "Today" -> { GettingStarted(s, go); ShopToday(tiles, closed, go); Visits(s, plan, go) }
            "Sales" -> { Sales(s, today, go); ToCollect(s, go) }
            "Team" -> TeamWeek(s, today, plan, go)
            "Shop" -> { Shortcuts(go); RunningLow(s, go); About(s, go) }
        }
    }
}

/** What the line under the name is about. Each part can be opened, or closed once it has been seen. */
@Composable
private fun NeedsALook(waiting: List<ShopTile>, closed: Closed, go: (String) -> Unit, onDone: () -> Unit) = FormDialog("Needs a look", "Done", true, onDone, onDone, dismiss = null) {
    val (seen, new) = waiting.partition(closed::has)
    @Composable
    fun part(t: ShopTile, action: String, tone: Tone, onAction: () -> Unit) = Item(
        "${t.title}: ${t.detail.replaceFirstChar(Char::lowercase)}", t.names, leading = { IconTile(t.icon, tone, 40.dp) },
        end = { TextButton(onAction, Modifier.semantics { contentDescription = "$action ${t.title}" }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text(action) } },
    ) { onDone(); go(t.route) }
    if (new.isEmpty()) Hint("Nothing new to look at.") else Hint("Tap one to open it. Close it when you have seen it, and it comes back only if something new needs attention.")
    for (t in new) part(t, "Close", Tone.WARN) { closed.close(t) }
    if (seen.isNotEmpty()) Heading("Closed")
    for (t in seen) part(t, "Show again", Tone.QUIET) { closed.reopen(t) }
}

@Composable
private fun ShopToday(tiles: List<ShopTile>, closed: Closed, go: (String) -> Unit) = Section(
    "Your shop today", tiles.filter { it.waiting.isNotEmpty() }.joinToString { "${it.title} ${it.value}" }.ifEmpty { "Nothing is waiting" },
) {
    for (pair in tiles.chunked(if (tight()) 1 else 2)) Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (t in pair) {
            val tone = if (!t.counts) Tone.WATER else if (t.waiting.isEmpty()) Tone.GOOD else if (closed.has(t)) Tone.QUIET else Tone.WARN
            Surface({ go(t.route) }, Modifier.weight(1f).fillMaxHeight(), shape = RoundedCornerShape(18.dp), color = tone.soft(), contentColor = MaterialTheme.colorScheme.onSurface) {
                Column(Modifier.fillMaxSize().padding(12.dp, 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(t.value, Modifier.weight(1f), tone.strong(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Ic(t.icon, 24.dp, tone.strong())
                    }
                    Text(t.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(t.detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun Visits(s: Session, plan: List<PlannedJob>, go: (String) -> Unit) = Section(
    "Visits today", plan.joinToString { j -> listOfNotNull(j.job.time?.let(::clock), s.db.customers[j.request.customerId]?.name ?: "Unknown customer").joinToString(" ") }.ifEmpty { "No visits planned for today" },
    action = "Day plan", onAction = { go("plan") }, usuallyOpen = false,
) {
    if (plan.isEmpty()) Hint("No visits planned for today.")
    for (j in plan.take(4)) RequestItem(s, j.request, calls = false) { go("request/${j.request.id}") }
    if (plan.size > 4) Hint("${plan.size - 4} more")
}

/** One column a day. Tap a day to read its sales. */
@Composable
private fun Sales(s: Session, today: LocalDate, go: (String) -> Unit) {
    val from = today.minusDays(6)
    val bars = remember(s.db, today) { s.db.salesBars(from, today) }
    val count = remember(s.db, today) { s.db.invoicesBetween(from, today).filter { it.cancelledAt == null }.groupingBy { it.date }.eachCount() }
    Section("Sales, last 7 days", "${rupees(bars.sumOf { it.paise })} in 7 days", action = "Reports", onAction = { go("reports") }) {
        val most = bars.maxOf { it.paise }
        if (most == 0L) return@Section Hint("No sales in the last 7 days.")
        var picked by remember(today) { mutableStateOf(today) }
        val day = when (picked) { today -> "Today"; today.minusDays(1) -> "Yesterday"; else -> picked.format(longDay) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Text(rupees(bars.first { it.from == picked }.paise), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Hint("$day, ${count["$picked"]?.let { "from ${invoices(it)}" } ?: "no invoices"}")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (b in bars) Column(
                Modifier.weight(1f).clip(RoundedCornerShape(5.dp)).clickable(role = Role.Button) { picked = b.from }
                    .semantics { contentDescription = "${b.from.format(shortDay)}: ${rupees(b.paise)}"; selected = b.from == picked }.padding(horizontal = 3.dp),
                Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally,
            ) {
                Box(Modifier.fillMaxWidth().height(104.dp), Alignment.BottomCenter) {
                    Box(
                        Modifier.fillMaxWidth().fillMaxHeight(if (b.paise == 0L) 0f else (b.paise / most.toFloat()).coerceAtLeast(0.04f)).clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = if (b.from == picked) 1f else 0.4f)),
                    )
                }
                PlainText("${b.from.dayOfMonth}", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun ToCollect(s: Session, go: (String) -> Unit) {
    val unpaid = remember(s.db) { s.db.unpaid() }
    Section(
        "To collect", if (unpaid.isEmpty()) "Everything is paid" else "${rupees(unpaid.sumOf(s.db::duePaise))} from ${invoices(unpaid.size)}",
        action = if (unpaid.size > 2) "See all ${unpaid.size}" else "Payments", onAction = { go("payments") },
    ) {
        if (unpaid.isEmpty()) Hint("Everything is paid.")
        for (i in unpaid.take(2)) {
            val name = s.db.customers[i.customerId]?.name ?: "Unknown customer"
            Item(name, day(i.date), leading = { Avatar(name) }, end = { Text(rupees(s.db.duePaise(i)), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold) }) { go("invoice/${i.id}") }
        }
    }
}

@Composable
private fun TeamWeek(s: Session, today: LocalDate, plan: List<PlannedJob>, go: (String) -> Unit) {
    val team = remember(s.db, s.user, today) { s.db.team(s.user).map { it to s.db.performance(it, today.minusDays(6), today) } }
    val technicians = team.filter { it.first.role == com.pureflow.core.Role.TECHNICIAN }.sortedByDescending { it.second.jobs.size }
    val done = jobs(technicians.sumOf { it.second.jobs.size }) + " done in the last 7 days"
    val visiting = plan.mapNotNull { it.request.technicianId }.toSet()
    Section("Team this week", if (team.isEmpty()) "Nobody added yet" else team.joinToString { it.first.name }, action = "See all", onAction = { go("team") }) {
        Hint(if (team.isEmpty()) "Add your accountant and technicians, then send them their setup code." else "Blue ring: has a visit today.")
        SideScroll(8.dp) {
            for ((u, p) in team) {
                val technician = u.role == com.pureflow.core.Role.TECHNICIAN
                Column(Modifier.width(80.dp).clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button) { go("team/${u.username}") }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val out = u.technicianId in visiting
                    Box(
                        Modifier.size(72.dp).border(if (out) 3.dp else 1.5.dp, if (out) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, CircleShape)
                            .semantics { if (out) contentDescription = "Has a visit today" }, Alignment.Center,
                    ) { Avatar(u.name, 60.dp, if (u.technicianId != null) s.db.technicianPhoto(u.technicianId!!) else s.db.profile(u.username).photo) }
                    Spacer(Modifier.height(6.dp))
                    PlainText(u.name.substringBefore(' '), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    for (line in if (technician) listOf("${p.jobs.size} done", "${p.open.size} open") else listOf(if (p.entered == 1) "1 record" else "${p.entered} records", "entered"))
                        Text(line, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                }
            }
            Column(Modifier.width(80.dp).clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button) { go("users") }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(72.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer), Alignment.Center) { Ic(R.drawable.ic_person_add, 28.dp, MaterialTheme.colorScheme.primary) }
                Spacer(Modifier.height(6.dp))
                Text("Add", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    if (technicians.isNotEmpty()) Section("Jobs done this week", done) {
        val most = technicians.first().second.jobs.size
        if (most == 0) return@Section Hint("No jobs done in the last 7 days.")
        for ((u, p) in technicians.take(5)) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row {
                PlainText(u.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Hint(jobs(p.jobs.size))
            }
            Meter(p.jobs.size / most.toFloat())
        }
    }
}

@Composable
private fun Shortcuts(go: (String) -> Unit) = Section("Shortcuts", "New request, new invoice, staff and more") {
    Tiles(listOf(
        Tile(R.drawable.ic_build, Tone.WATER, "New request", "request/new"), Tile(R.drawable.ic_receipt_long, Tone.VIOLET, "New invoice", "invoice/new"), Tile(R.drawable.ic_person, Tone.GOOD, "Customers", "customers"),
        Tile(R.drawable.ic_groups, Tone.WATER, "Staff", "users"), Tile(R.drawable.ic_bar_chart, Tone.VIOLET, "Reports", "reports"), Tile(R.drawable.ic_insights, Tone.GOOD, "Team", "team"),
    ), go)
}

@Composable
private fun RunningLow(s: Session, go: (String) -> Unit) {
    val low = remember(s.db) { s.db.lowStock() }
    if (low.isNotEmpty()) Section("Running low", low.joinToString { "${it.name} ${s.db.stock(it.id)} left" }, action = "Stock", onAction = { go("stock") }, usuallyOpen = false) {
        for (p in low.take(3)) Item(p.name, p.details, leading = { IconTile(R.drawable.ic_inventory_2, Tone.QUIET) }, end = { StockChip(s.db.stock(p.id), p) }) { go("part/${p.id}") }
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
