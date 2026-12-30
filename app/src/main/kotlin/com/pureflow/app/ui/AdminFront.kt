package com.pureflow.app.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pureflow.app.Health
import com.pureflow.app.R
import com.pureflow.core.*
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val longDay = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH)
private val shortDay = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private fun number(n: Int) = "%,d".format(Locale.ENGLISH, n)
private fun saves(n: Int) = if (n == 1) "1 save" else "${number(n)} saves"

/** One thing that is watched. [share] fills its gauge, when it has one. */
private class Check(val title: String, val value: String, val detail: String, val verdict: Verdict, val route: String?, val share: Float? = null)

private fun checks(s: Session, h: Health?, crashes: Int): List<Check> {
    fun verdict(good: Boolean) = if (good) Verdict.GOOD else Verdict.BAD
    val connected = !s.sync.offline && s.sync.accessProblem == null
    val phones = s.db.devices.values
    val current = h?.latest?.let { new -> phones.count { it.versionCode >= new.versionCode } }
    val left = h?.usage?.let { it.left.toFloat() / it.limit.coerceAtLeast(1) }
    val damaged = s.db.unreadable.size
    return listOf(
        Check("Connection", if (connected) "Working" else "Down", s.sync.syncMs?.let { "Last sync took ${seconds(it)}" } ?: "No sync yet", verdict(connected), null),
        Check("Crashes", if (crashes == 0) "None" else "$crashes", "Last 7 days, all phones", verdict(crashes == 0), "phones"),
        Check(
            "Phones up to date", if (current == null) "Checking" else "$current of ${phones.size}", h?.latest?.let { "Newest version is ${it.versionName}" } ?: "Looking for the newest version",
            if (current == null) Verdict.UNKNOWN else if (current == phones.size) Verdict.GOOD else Verdict.LATE, "phones", current?.takeIf { phones.isNotEmpty() }?.let { it / phones.size.toFloat() },
        ),
        Check(
            "GitHub requests left", left?.let { "${(it * 100).toInt()}%" } ?: "Checking", h?.usage?.let { "${number(it.left)} of ${number(it.limit)} this hour" } ?: "Shared by every phone",
            if (left == null) Verdict.UNKNOWN else verdict(left > 0.2f), null, left,
        ),
        Check(
            "Data files", if (damaged == 0) "Healthy" else "$damaged damaged", "${number(s.db.files.size)} files" + (h?.let { ", ${DataVolume.size(it.usage.sizeKb * 1024L)} on GitHub" } ?: ""),
            verdict(damaged == 0), "volume",
        ),
    )
}

/** The engineering admin's front page: a profile of the person who runs PureFlow, and of PureFlow itself. */
@Composable
fun AdminHome(s: Session, go: (String) -> Unit) {
    val today = LocalDate.now()
    val h = health(s)
    val work = remember(h) { h?.work() }
    val crashes = remember(s.db, today) { s.db.recentCrashes().size }
    val checks = remember(s.db, s.sync, h, crashes) { checks(s, h, crashes) }
    val people = remember(s.db, s.user) { s.db.users.values.filter { it.active && it.username != s.user.username } }
    val activeToday = remember(s.db, work, today) {
        (s.db.devices.values.filter { localDay(it.lastSeen) == today }.map { it.username } + work.orEmpty().filter { it.day() == today }.map { it.doneBy }).toSet()
    }
    FrontPage(
        s, go, "front", listOf("Health", "People", "Usage", "Tools"),
        FrontStatus(checks.map { it.title to it.verdict }, "App health", "Everything is running well", "Checking the app"),
        listOf(
            FrontFigure("${people.size}", "Users", "users"), FrontFigure("${activeToday.count { it in s.db.users }}", "Active today", "activity"),
            FrontFigure(work?.count { it.day() == today }?.let(::number) ?: "…", "Saves today", "activity"), FrontFigure("${s.db.devices.size}", "Phones", "phones"),
        ),
    ) { tab ->
        when (tab) {
            "Health" -> HealthTiles(checks, go)
            "People" -> { PeopleRow(s, people, work, activeToday, go); PhoneCards(s, h, go) }
            "Usage" -> { Usage(s, work, today, go); Latest(s, work, go) }
            "Tools" -> { Tools(s, go); Records(s, go); About(s, go) }
        }
    }
}

@Composable
private fun HealthTiles(checks: List<Check>, go: (String) -> Unit) = Section(
    "App health", checks.filter { it.verdict.needsLook }.joinToString { "${it.title}: ${it.value}" }.ifEmpty { if (checks.any { it.verdict == Verdict.UNKNOWN }) "Checking" else "All ${checks.size} checks are fine" },
) {
    for (pair in checks.chunked(if (tight()) 1 else 2)) Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (c in pair) {
            val color = c.verdict.tone.soft()
            val body: @Composable () -> Unit = {
                Column(Modifier.fillMaxSize().padding(12.dp, 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(c.value, Modifier.weight(1f), c.verdict.tone.strong(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        if (c.share != null) Gauge(c.share, c.verdict.tone) else Ic(c.verdict.icon, 24.dp, c.verdict.tone.strong())
                    }
                    Text(c.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(c.detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
            val modifier = Modifier.weight(1f).fillMaxHeight()
            if (c.route == null) Surface(modifier, RoundedCornerShape(18.dp), color, MaterialTheme.colorScheme.onSurface, content = body)
            else Surface({ go(c.route) }, modifier, shape = RoundedCornerShape(18.dp), color = color, contentColor = MaterialTheme.colorScheme.onSurface, content = body)
        }
    }
}

@Composable
private fun Gauge(share: Float, tone: Tone) {
    val color = tone.strong()
    Canvas(Modifier.size(28.dp)) {
        val line = 4.dp.toPx()
        val at = Offset(line / 2, line / 2); val box = Size(size.width - line, size.height - line)
        drawArc(color.copy(alpha = 0.2f), 0f, 360f, false, at, box, style = Stroke(line))
        drawArc(color, -90f, 360f * share.coerceIn(0f, 1f), false, at, box, style = Stroke(line, cap = StrokeCap.Round))
    }
}

@Composable
private fun PeopleRow(s: Session, people: List<User>, work: List<Save>?, activeToday: Set<String>, go: (String) -> Unit) = Section("Who uses PureFlow", "${people.count { it.username in activeToday }} of ${people.size} active today", action = "Users", onAction = { go("users") }) {
    val counts = remember(work) { work.orEmpty().groupingBy { it.doneBy }.eachCount() }
    val sorted = remember(people, counts, activeToday) { people.sortedWith(compareByDescending<User> { it.username in activeToday }.thenByDescending { counts[it.username] ?: 0 }.thenBy { it.name.lowercase() }) }
    if (people.isEmpty()) Hint("Nobody has been added yet.") else Hint("Blue ring: active today. Saves in the last $DAYS days.")
    SideScroll(8.dp) {
        for (u in sorted) {
            val active = u.username in activeToday
            Column(
                Modifier.width(84.dp).clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button) { go("user/${u.username}") }.padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val ring = if (active) Modifier.border(3.dp, Brush.linearGradient(listOf(Color(0xFF1493A8), Color(0xFF00658A))), CircleShape) else Modifier.border(1.5.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                Box(Modifier.size(72.dp).then(ring), Alignment.Center) { Avatar(u.name, 60.dp, s.db.profile(u.username).photo) }
                Spacer(Modifier.height(6.dp))
                PlainText(u.name.substringBefore(' '), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (work != null) Text(saves(counts[u.username] ?: 0), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Text(if (active) "Today" else lastSeen(s.db, u.username)?.let { ago("$it") } ?: "Not seen yet", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            }
        }
        Column(Modifier.width(84.dp).clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button) { go("users") }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(72.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer), Alignment.Center) { Ic(R.drawable.ic_person_add, 28.dp, MaterialTheme.colorScheme.primary) }
            Spacer(Modifier.height(6.dp))
            Text("Add", style = MaterialTheme.typography.labelLarge)
        }
    }
}

private val dayParts = listOf("Night", "Morning", "Afternoon", "Evening")

/** Saves per day as columns, and under each day the part of the day they were made in. */
@Composable
private fun Usage(s: Session, work: List<Save>?, today: LocalDate, go: (String) -> Unit) = Section("Saves per day", work?.let { "${saves(it.size)} in the last $DAYS days" } ?: "Loading", action = "Activity", onAction = { go("activity") }) {
    if (work == null) return@Section Loading(s)
    val days = remember(today) { (DAYS - 1 downTo 0).map { today.minusDays(it) } }
    val byDay = remember(work) { work.groupBy { it.day() } }
    // Six hours each, from midnight.
    val parts = remember(work) { work.groupingBy { it.day() to it.at.atZone(ZoneId.systemDefault()).hour / 6 }.eachCount() }
    val most = days.maxOf { byDay[it]?.size ?: 0 }
    if (most == 0) return@Section Hint("No saves in the last $DAYS days.")
    val busiest = parts.values.max()
    var picked by remember(today) { mutableStateOf(today) }
    val of = byDay[picked].orEmpty()
    val by = of.distinctBy { it.doneBy }.size
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(saves(of.size), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Hint("${ago("$picked").takeIf { picked >= today.minusDays(1) } ?: picked.format(longDay)}${if (by == 0) "" else if (by == 1) ", by 1 person" else ", by $by people"}", Modifier.padding(bottom = 3.dp))
    }
    val primary = MaterialTheme.colorScheme.primary
    val blank = MaterialTheme.colorScheme.surfaceContainer
    val cell = 18.dp
    Row {
        Column(Modifier.width(76.dp)) {
            Spacer(Modifier.height(88.dp))
            for (p in dayParts) Box(Modifier.height(cell + 3.dp), Alignment.CenterStart) { Text(p, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall) }
        }
        for (d in days) {
            val n = byDay[d]?.size ?: 0
            Column(
                Modifier.weight(1f).clickable(null, null) { picked = d }
                    .semantics { contentDescription = "${d.format(shortDay)}: ${saves(n)}"; selected = d == picked }.padding(horizontal = 1.5.dp),
            ) {
                Box(Modifier.fillMaxWidth().height(84.dp), Alignment.BottomCenter) {
                    Box(
                        Modifier.fillMaxWidth().fillMaxHeight(if (n == 0) 0f else (n / most.toFloat()).coerceAtLeast(0.04f)).clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp))
                            .background(primary.copy(alpha = if (d == picked) 1f else 0.4f)),
                    )
                }
                Spacer(Modifier.height(4.dp))
                for (p in dayParts.indices) {
                    val m = parts[d to p] ?: 0
                    Box(Modifier.fillMaxWidth().height(cell + 3.dp).padding(vertical = 1.5.dp).clip(RoundedCornerShape(4.dp)).background(blank).background(if (m == 0) Color.Transparent else primary.copy(alpha = 0.25f + 0.75f * m / busiest)))
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(start = 76.dp), Arrangement.SpaceBetween) {
        for (d in listOf(days.first(), days[days.size / 2], days.last())) Text(d.format(shortDay), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
    }
    Hint("Tap a day. A stronger blue means more saves.")
}

@Composable
private fun PhoneCards(s: Session, h: Health?, go: (String) -> Unit) = Section("Phones", h?.latest?.let { new -> "${s.db.devices.values.count { it.versionCode >= new.versionCode }} of ${s.db.devices.size} up to date" } ?: "${s.db.devices.size} in use", action = "Details", onAction = { go("phones") }, usuallyOpen = false) {
    val phones = remember(s.db) { s.db.devices.values.sortedByDescending { it.lastSeen } }
    if (phones.isEmpty()) return@Section Hint("A phone shows up here after it is opened while online.")
    SideScroll(12.dp) {
        for (d in phones) {
            val name = s.db.personName(d.username, s.user)
            Surface(
                { go("phones") }, Modifier.width(148.dp), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(3.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(Modifier.padding(12.dp, 10.dp, 12.dp, 14.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                    Box(Modifier.size(36.dp, 5.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outlineVariant))
                    Spacer(Modifier.height(4.dp))
                    Avatar(name, 44.dp, s.db.profile(d.username).photo)
                    PlainText(name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    PlainText(d.model, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val newest = h?.latest?.versionCode
                    when {
                        d.crashes.isNotEmpty() -> Chip(if (d.crashes.size == 1) "1 crash" else "${d.crashes.size} crashes", Tone.BAD, R.drawable.ic_bug_report)
                        newest != null && d.versionCode < newest -> Chip("${d.version}, old", Tone.WARN, R.drawable.ic_system_update)
                        else -> Chip(d.version, if (newest == null) Tone.QUIET else Tone.GOOD, if (newest == null) null else R.drawable.ic_check_circle)
                    }
                    Text(ago("${localDay(d.lastSeen)}"), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private fun since(at: Instant): String {
    val minutes = Duration.between(at, Instant.now()).toMinutes()
    return when {
        minutes < 1 -> "Just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 6 * 60 -> if (minutes < 120) "1 hour ago" else "${minutes / 60} hours ago"
        else -> time("$at")
    }
}

/** The newest saves as a timeline. */
@Composable
private fun Latest(s: Session, work: List<Save>?, go: (String) -> Unit) = Section(
    "Latest", work?.maxByOrNull { it.at }?.let { "${s.db.personName(it.by, s.user)}: ${it.what}" } ?: if (work == null) "Loading" else "Nothing yet",
    action = "See all", onAction = { go("activity") }, usuallyOpen = false,
) {
    if (work == null) return@Section Loading(s)
    val newest = remember(work) { work.sortedByDescending { it.at }.take(5) }
    if (newest.isEmpty()) Hint("Saves show up here as people work.")
    Column {
        newest.forEachIndexed { i, save ->
            val name = s.db.personName(save.by, s.user)
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Avatar(name, 40.dp, s.db.profile(save.by).photo)
                    if (i < newest.lastIndex) Box(Modifier.padding(vertical = 4.dp).width(2.dp).weight(1f).background(MaterialTheme.colorScheme.outlineVariant))
                }
                Column(Modifier.weight(1f).padding(bottom = if (i < newest.lastIndex) 18.dp else 0.dp)) {
                    PlainText(save.what, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Hint("$name, ${since(save.at).replaceFirstChar(Char::lowercase)}" + save.helper?.let { ", done by ${s.db.personName(it, s.user)}" }.orEmpty())
                }
            }
        }
    }
}

/** How much people keep in PureFlow. Amounts of money stay on the owner's pages. */
@Composable
private fun Records(s: Session, go: (String) -> Unit) = Section("What PureFlow holds", "Customers ${number(s.db.customers.size)}, invoices ${number(s.db.invoices.size)}", usuallyOpen = false) {
    Tiles(listOf(
        Tile(R.drawable.ic_groups, Tone.WATER, "Customers", "customers", number(s.db.customers.size)),
        Tile(R.drawable.ic_build, Tone.VIOLET, "Requests", "requests", number(s.db.requests.size)),
        Tile(R.drawable.ic_receipt_long, Tone.GOOD, "Invoices", "invoices", number(s.db.invoices.size)),
        Tile(R.drawable.ic_storefront, Tone.WARN, "Inquiries", "inquiries", number(s.db.inquiries.size)),
        Tile(R.drawable.ic_verified_user, Tone.WATER, "AMC contracts", "amcs", number(s.db.amcs.size)),
        Tile(R.drawable.ic_inventory_2, Tone.VIOLET, "Parts", "stock", number(s.db.parts.size)),
    ), go)
}

@Composable
private fun Tools(s: Session, go: (String) -> Unit) = Section("Your tools", "Storage, team, reports and sharing") {
    Tiles(listOf(
        Tile(R.drawable.ic_storage, Tone.WATER, "Data storage", "storage"), Tile(R.drawable.ic_bar_chart, Tone.VIOLET, "Data volume", "volume"), Tile(R.drawable.ic_insights, Tone.GOOD, "Team performance", "team"),
        Tile(R.drawable.ic_home, Tone.WATER, "Owner's home page", "owner-home"), Tile(R.drawable.ic_share, Tone.GOOD, "Share the app", "share"), Tile(R.drawable.ic_receipt_long, Tone.WARN, "Reports", "reports"),
    )) { if (it == "share") s.shareApp() else go(it) }
}
