package com.pureflow.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pureflow.app.R
import com.pureflow.core.*
import java.time.LocalDate
import java.util.Locale

private enum class TeamSpan(val label: String, val days: Long) { TODAY("Today", 1), WEEK("7 days", 7), MONTH("30 days", 30), QUARTER("90 days", 90) }

private fun count(n: Int, one: String, many: String = "${one}s") = if (n == 1) "1 $one" else "$n $many"
private fun waitingDays(r: ServiceRequest) = -daysFromToday(r.requestDate)
private const val LATE_DAYS = 3

private fun daysText(days: Double) = String.format(Locale.ENGLISH, if (days % 1.0 == 0.0) "%.0f days" else "%.1f days", days)

@Composable
private fun OwnersPage(back: () -> Unit) = Page("Team performance", back) { padding -> PageColumn(padding) { Hint("Only owners can see how the team is doing.") } }

/** How each accountant and technician is doing, side by side. */
@Composable
fun TeamScreen(s: Session, go: (String) -> Unit, back: () -> Unit) {
    if (!s.can(Action.MANAGE_USERS)) return OwnersPage(back)
    var span by rememberSaveable { mutableStateOf(TeamSpan.WEEK) }
    val today = LocalDate.now()
    val from = today.minusDays(span.days - 1)
    val team = remember(s.db, s.user, from) { s.db.team(s.user).map { it to s.db.performance(it, from, today) } }
    val (technicians, office) = team.partition { it.first.role == Role.TECHNICIAN }
    Page("Team performance", back, if (span == TeamSpan.TODAY) "Today" else "${day(from.toString())} to ${day(today.toString())}") { padding ->
        PageList(padding) {
            item { Choices(TeamSpan.entries, span, { it.label }) { span = it } }
            if (team.isEmpty()) item { Empty(R.drawable.ic_insights, "No staff yet", "Add your accountant and technicians to see their work here.", "Add staff") { go("users") } }
            if (technicians.isNotEmpty()) item("technicians") { Heading("Technicians") }
            val most = maxOf(technicians.maxOfOrNull { it.second.jobs.size } ?: 0, 1)
            items(technicians.sortedByDescending { it.second.jobs.size }, key = { it.first.username }) { (u, p) ->
                Panel(onClick = { go("team/${u.username}") }) {
                    Item(
                        u.name, "${count(p.jobs.size, "job")} done, ${rupees(p.jobs.salesPaise())}", leading = { TeamAvatar(s, u) }, end = { Chevron() },
                        chips = {
                            Chip("${p.open.size} open", Tone.WATER, R.drawable.ic_build)
                            val late = p.open.count { waitingDays(it) > LATE_DAYS }
                            if (late > 0) Chip("$late waiting over $LATE_DAYS days", Tone.BAD, R.drawable.ic_schedule)
                            SeenChip(s, u)
                        },
                    )
                    Meter(p.jobs.size / most.toFloat(), Tone.GOOD)
                }
            }
            if (office.isNotEmpty()) item("office") { Heading("Accountants") }
            val busiest = maxOf(office.maxOfOrNull { it.second.entered } ?: 0, 1)
            items(office.sortedByDescending { it.second.entered }, key = { it.first.username }) { (u, p) ->
                Panel(onClick = { go("team/${u.username}") }) {
                    Item(u.name, "${count(p.entered, "record")} entered", leading = { TeamAvatar(s, u) }, end = { Chevron() }, chips = {
                        Chip(count(p.requests, "request"), Tone.WATER, R.drawable.ic_build)
                        Chip(count(p.inquiries, "inquiry", "inquiries"), Tone.GOOD, R.drawable.ic_storefront)
                        Chip(count(p.invoices, "invoice"), Tone.VIOLET, R.drawable.ic_receipt_long)
                        SeenChip(s, u)
                    })
                    Meter(p.entered / busiest.toFloat(), Tone.VIOLET)
                }
            }
        }
    }
}

@Composable
private fun TeamAvatar(s: Session, u: User) = Avatar(u.name, 48.dp, if (u.technicianId != null) s.db.technicianPhoto(u.technicianId!!) else s.db.profile(u.username).photo)

@Composable
private fun SeenChip(s: Session, u: User) {
    if (u.username !in s.db.users) return Chip("No login", Tone.QUIET, R.drawable.ic_lock)
    lastSeen(s.db, u.username)?.let { Chip("Used ${ago(it.toString()).lowercase()}", Tone.QUIET, R.drawable.ic_phone_android) }
}

/** One person: results, what they are working on now, and what they saved lately. */
@Composable
fun TeamMemberScreen(s: Session, key: String, go: (String) -> Unit, back: () -> Unit) {
    if (!s.can(Action.MANAGE_USERS)) return OwnersPage(back)
    val u = remember(s.db, key) { s.db.team(s.user).firstOrNull { it.username == key } } ?: return Page("Team performance", back) { padding -> PageColumn(padding) { Hint("This person is no longer in the team.") } }
    var span by rememberSaveable { mutableStateOf(TeamSpan.MONTH) }
    val today = LocalDate.now()
    val from = today.minusDays(span.days - 1)
    val p = remember(s.db, u, from) { s.db.performance(u, from, today) }
    val technician = u.role == Role.TECHNICIAN
    val hasLogin = u.username in s.db.users
    if (hasLogin) LaunchedEffect(s.db) { s.loadHealth() }
    Page(u.name, back, u.title) { padding ->
        PageColumn(padding) {
            FilledTonalButton({ go("view-home/$key") }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                Ic(R.drawable.ic_visibility, 18.dp); Spacer(Modifier.width(8.dp)); Text(if (s.user.admin && s.db.users[key]?.active == true) "Work as ${u.name}" else "See their home page")
            }
            Choices(TeamSpan.entries, span, { it.label }) { span = it }
            Panel("Results") {
                if (technician) {
                    Figures("Jobs done" to "${p.jobs.size}", "Sales" to rupees(p.jobs.salesPaise()))
                    Figures("Open jobs" to "${p.open.size}", "Request to finish" to (p.averageDays?.let(::daysText) ?: "No data yet"))
                    if (p.entered > 0) Hint("Also entered ${count(p.requests, "request")} and ${count(p.invoices, "invoice")}.")
                } else {
                    Figures("Requests entered" to "${p.requests}", "Invoices made" to "${p.invoices}")
                    Figures("Inquiries added" to "${p.inquiries}", "Of those, sold" to "${p.sold}")
                }
            }
            if (span != TeamSpan.TODAY) Panel(if (technician) "Jobs done" else "Records entered") {
                ColumnChart(remember(p) { columns(p.perDay, from, today) }, empty = "Nothing in this period.")
            }
            if (technician) Panel("Working on now") {
                if (p.open.isEmpty()) Hint("No open jobs.")
                for (r in p.open.take(10)) {
                    RequestItem(s, r) { go("request/${r.id}") }
                    val days = waitingDays(r)
                    if (days > LATE_DAYS) Chip("Waiting $days days", Tone.BAD, R.drawable.ic_schedule)
                }
            }
            if (hasLogin) Panel("Latest work in the app") {
                val saves = s.health?.saves?.filter { it.by == key && it.isWork }
                if (saves == null) Hint(if (s.sync.offline) "Connect to the internet to see this." else "Loading")
                else if (saves.isEmpty()) Hint("Nothing saved in the last 14 days.")
                for (save in saves.orEmpty().take(10)) Item(save.what, time(save.at.toString()) + save.helper?.let { ", done by ${s.db.personName(it, s.user)}" }.orEmpty(), leading = { IconTile(R.drawable.ic_history, Tone.QUIET, 36.dp) })
            }
        }
    }
}

@Composable
fun Figures(vararg figures: Pair<String, String>) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    for ((label, value) in figures) Column(Modifier.weight(1f)) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** One column a day for up to two weeks, else one a week. */
private fun columns(perDay: Map<LocalDate, Int>, from: LocalDate, to: LocalDate): List<ChartColumn> {
    val step = if (from.plusDays(14) > to) 1L else 7L
    return generateSequence(from) { it.plusDays(step) }.takeWhile { it <= to }.map { start ->
        val end = minOf(start.plusDays(step - 1), to)
        val n = perDay.filterKeys { it in start..end }.values.sum()
        val label = day(start.toString())
        ChartColumn(label.substringBeforeLast(' '), n.toLong(), (if (end == start) label else "$label to ${day(end.toString())}") + ": $n")
    }.toList()
}

/** Someone else's home page as they see it. Only jobs open from here, so nothing is saved under the wrong name. */
@Composable
fun ViewHomeScreen(s: Session, key: String, go: (String) -> Unit, back: () -> Unit) {
    val u = s.db.users[key]?.takeIf { it.active && s.user.canSee(it) } ?: s.db.team(s.user).firstOrNull { it.username == key }
    if (!s.can(Action.MANAGE_USERS) || u == null) return OwnersPage(back)
    Page("${u.name}'s home page", back, "Viewing only. Tap a job to open it.") { padding ->
        Box(Modifier.padding(padding).consumeWindowInsets(WindowInsets.statusBars)) {
            HomeScreen(s.viewedAs(u)) { route -> if (OPENABLE.matches(route)) go(route) }
        }
    }
}

private val OPENABLE = Regex("(request|invoice|inquiry)/(?!new)[^/?]+")
