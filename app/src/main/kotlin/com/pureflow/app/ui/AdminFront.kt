package com.pureflow.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pureflow.app.Health
import com.pureflow.app.R
import com.pureflow.core.*
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

private val longDay = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH)
private val shortDay = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val CoverHeight = 208.dp
private val RingSize = 140.dp
private fun number(n: Int) = "%,d".format(Locale.ENGLISH, n)
private fun saves(n: Int) = if (n == 1) "1 save" else "${number(n)} saves"

private enum class Verdict(val tone: Tone, @DrawableRes val icon: Int) {
    GOOD(Tone.GOOD, R.drawable.ic_check_circle), LATE(Tone.WARN, R.drawable.ic_warning), BAD(Tone.BAD, R.drawable.ic_warning), UNKNOWN(Tone.QUIET, R.drawable.ic_schedule),
}

/** One thing that is watched. [share] fills its gauge, when it has one. */
private class Check(val title: String, val value: String, val detail: String, val verdict: Verdict, @DrawableRes val icon: Int, val route: String?, val share: Float? = null) {
    val needsLook get() = verdict == Verdict.BAD || verdict == Verdict.LATE
}

private fun checks(s: Session, h: Health?, crashes: Int): List<Check> {
    fun verdict(good: Boolean) = if (good) Verdict.GOOD else Verdict.BAD
    val connected = !s.sync.offline && s.sync.accessProblem == null
    val phones = s.db.devices.values
    val current = h?.latest?.let { new -> phones.count { it.versionCode >= new.versionCode } }
    val left = h?.usage?.let { it.left.toFloat() / it.limit.coerceAtLeast(1) }
    val damaged = s.db.unreadable.size
    return listOf(
        Check("Connection", if (connected) "Working" else "Down", s.sync.syncMs?.let { "Last sync took ${seconds(it)}" } ?: "No sync yet", verdict(connected), R.drawable.ic_cloud_done, null),
        Check("Crashes", if (crashes == 0) "None" else "$crashes", "Last 7 days, all phones", verdict(crashes == 0), R.drawable.ic_bug_report, "phones"),
        Check(
            "Phones up to date", if (current == null) "Checking" else "$current of ${phones.size}", h?.latest?.let { "Newest version is ${it.versionName}" } ?: "Looking for the newest version",
            if (current == null) Verdict.UNKNOWN else if (current == phones.size) Verdict.GOOD else Verdict.LATE, R.drawable.ic_system_update, "phones", current?.takeIf { phones.isNotEmpty() }?.let { it / phones.size.toFloat() },
        ),
        Check(
            "GitHub requests left", left?.let { "${(it * 100).toInt()}%" } ?: "Checking", h?.usage?.let { "${number(it.left)} of ${number(it.limit)} this hour" } ?: "Shared by every phone",
            if (left == null) Verdict.UNKNOWN else verdict(left > 0.2f), R.drawable.ic_speed, null, left,
        ),
        Check(
            "Data files", if (damaged == 0) "Healthy" else "$damaged damaged", "${number(s.db.files.size)} files" + (h?.let { ", ${DataVolume.size(it.usage.sizeKb * 1024L)} on GitHub" } ?: ""),
            verdict(damaged == 0), R.drawable.ic_storage, "volume",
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
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            Identity(s, checks, scroll, go)
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Panel {
                    Row(Modifier.height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
                        Figure("${people.size}", "People") { go("users") }
                        VerticalDivider()
                        Figure("${activeToday.count { it in s.db.users }}", "Active today") { go("activity") }
                        VerticalDivider()
                        Figure(work?.count { it.day() == today }?.let(::number) ?: "…", "Saves today") { go("activity") }
                        VerticalDivider()
                        Figure("${s.db.devices.size}", "Phones") { go("phones") }
                    }
                }
                UpdateCard(s)
                SyncBanner(s)
                NewMessages(s, go)
                HealthTiles(checks, go)
                PeopleRow(s, people, work, activeToday, go)
                Usage(s, work, today, go)
                PhoneCards(s, h, go)
                Latest(s, work, go)
                Records(s, go)
                About(s, go)
                Tools(go)
            }
        }
        SlimHeader(s, scroll, go)
    }
}

/** The cover, the photo in its health ring, and who this is. */
@Composable
private fun Identity(s: Session, checks: List<Check>, scroll: ScrollState, go: (String) -> Unit) = Box(Modifier.fillMaxWidth()) {
    Cover(scroll)
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(20.dp, 16.dp), verticalAlignment = Alignment.CenterVertically) {
        val greeting = when (LocalTime.now().hour) { in 4..11 -> "Good morning"; in 12..16 -> "Good afternoon"; else -> "Good evening" }
        Column(Modifier.weight(1f)) {
            Text(greeting, color = OnHeader, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(LocalDate.now().format(longDay), color = OnHeaderSoft, style = MaterialTheme.typography.bodyMedium)
        }
        MessagesButton(s, go)
    }
    Column(Modifier.fillMaxWidth().padding(top = CoverHeight - RingSize * 0.62f), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(RingSize).clip(CircleShape).background(MaterialTheme.colorScheme.background).clickable(onClickLabel = "Open your profile", role = Role.Button) { go("profile/${s.user.username}") }, Alignment.Center) {
            HealthRing(checks)
            Avatar(s.user.name, RingSize - 28.dp, s.db.profile(s.user.username).photo)
        }
        Spacer(Modifier.height(8.dp))
        PlainText(s.user.name, Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Hint("Runs PureFlow, version ${s.version}")
        val bad = checks.count { it.needsLook }
        val (line, verdict) = when {
            bad > 0 -> (if (bad == 1) "1 thing needs a look" else "$bad things need a look") to (if (checks.any { it.verdict == Verdict.BAD }) Verdict.BAD else Verdict.LATE)
            checks.any { it.verdict == Verdict.UNKNOWN } -> "Checking the app" to Verdict.UNKNOWN
            else -> "Everything is running well" to Verdict.GOOD
        }
        Row(
            Modifier.padding(top = 10.dp).clip(CircleShape).background(verdict.tone.soft()).padding(14.dp, 7.dp),
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
        ) {
            Ic(verdict.icon, 18.dp, verdict.tone.strong())
            Text(line, color = verdict.tone.strong(), style = MaterialTheme.typography.labelLarge)
        }
        Row(Modifier.fillMaxWidth().padding(16.dp, 16.dp, 16.dp, 0.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button({ go("profile/${s.user.username}") }, Modifier.weight(1f).heightIn(min = 48.dp)) { Ic(R.drawable.ic_person, 18.dp); Spacer(Modifier.width(8.dp)); Text("Your profile") }
            FilledTonalButton(s.shareApp, Modifier.weight(1f).heightIn(min = 48.dp)) { Ic(R.drawable.ic_share, 18.dp); Spacer(Modifier.width(8.dp)); Text("Share the app") }
        }
    }
}

/** Deep water with a moving surface. It stands still once it is scrolled away, or when the phone has animations off. */
@Composable
private fun Cover(scroll: ScrollState) {
    val height = with(LocalDensity.current) { CoverHeight.roundToPx() }
    val onScreen by remember(height) { derivedStateOf { scroll.value < height } }
    val time: State<Float> = if (onScreen) rememberInfiniteTransition().animateFloat(0f, 1f, infiniteRepeatable(tween(12_000, easing = LinearEasing))) else remember { mutableFloatStateOf(0f) }
    val surface = MaterialTheme.colorScheme.background
    Canvas(Modifier.fillMaxWidth().height(CoverHeight).background(Brush.linearGradient(listOf(Color(0xFF002B45), Color(0xFF00658A), Color(0xFF1493A8))))) {
        for ((x, start, radius) in bubbles) {
            val up = (time.value + start) % 1f
            drawCircle(Color.White.copy(alpha = 0.16f * (1 - up)), radius.dp.toPx(), Offset(x * size.width, size.height * (1.05f - up)))
        }
        wave(time.value, 0.72f, 12f, 1, 0f, Color.White.copy(alpha = 0.10f))
        wave(time.value, 0.80f, 10f, -1, 2f, Color.White.copy(alpha = 0.14f))
        wave(time.value, 0.92f, 7f, 1, 4f, surface)
    }
}

/** Where each bubble is across the cover, where in its climb it starts, and its radius. */
private val bubbles = listOf(Triple(0.08f, 0.1f, 7), Triple(0.2f, 0.55f, 12), Triple(0.33f, 0.85f, 5), Triple(0.62f, 0.3f, 6), Triple(0.74f, 0.7f, 14), Triple(0.88f, 0.45f, 8), Triple(0.95f, 0.95f, 5))

/** Fills everything under a wave. [turns] is a whole number, so the loop has no visible jump. */
private fun DrawScope.wave(time: Float, level: Float, swell: Float, turns: Int, shift: Float, color: Color) {
    val path = Path().apply {
        moveTo(0f, size.height)
        for (i in 0..48) {
            val x = i / 48f
            lineTo(x * size.width, level * size.height + swell.dp.toPx() * sin(2 * PI.toFloat() * (x * 1.4f + time * turns) + shift))
        }
        lineTo(size.width, size.height); close()
    }
    drawPath(path, color)
}

/** One arc for each check, so trouble shows around the photo before anything is read. */
@Composable
private fun HealthRing(checks: List<Check>) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val drawn by animateFloatAsState(if (shown) 1f else 0f, tween(900, easing = FastOutSlowInEasing))
    val colors = checks.map { if (it.verdict == Verdict.UNKNOWN) MaterialTheme.colorScheme.outlineVariant else it.verdict.tone.strong() }
    val bad = checks.filter { it.needsLook }.joinToString { it.title }
    Canvas(Modifier.fillMaxSize().padding(6.dp).semantics { contentDescription = if (bad.isEmpty()) "App health" else "App health. Needs a look: $bad" }) {
        val each = 360f / colors.size
        val line = 6.dp.toPx()
        colors.forEachIndexed { i, c ->
            drawArc(c, -90f + each * i + 7f, (each - 14f) * drawn, false, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), style = Stroke(line, cap = StrokeCap.Round))
        }
    }
}

/** Keeps the name and messages in reach, and the clock readable, once the cover is scrolled away. */
@Composable
private fun SlimHeader(s: Session, scroll: ScrollState, go: (String) -> Unit) {
    val from = with(LocalDensity.current) { (CoverHeight + 72.dp).roundToPx() }
    val shown by remember(from) { derivedStateOf { scroll.value > from } }
    AnimatedVisibility(shown, enter = fadeIn(), exit = fadeOut()) {
        Row(
            Modifier.fillMaxWidth().background(HeaderBrush).clickable(null, null) {}.statusBarsPadding().padding(16.dp, 8.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            Avatar(s.user.name, 36.dp, s.db.profile(s.user.username).photo)
            PlainText(s.user.name, Modifier.weight(1f), OnHeader, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            MessagesButton(s, go)
        }
    }
}

@Composable
private fun RowScope.Figure(value: String, label: String, onClick: () -> Unit) = Column(
    Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick).padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally,
) {
    Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
}

/** True on a narrow phone or with large text, where words would break in the middle of a tile. */
@Composable
private fun tight() = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() / fontScale < 330.dp }

@Composable
private fun HealthTiles(checks: List<Check>, go: (String) -> Unit) = Panel("App health") {
    for (pair in checks.chunked(if (tight()) 1 else 2)) Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (c in pair) {
            val color = c.verdict.tone.soft()
            val body: @Composable () -> Unit = {
                Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { Ic(c.icon, 24.dp, c.verdict.tone.strong()) }
                        if (c.share != null) Gauge(c.share, c.verdict.tone) else Ic(c.verdict.icon, 24.dp, c.verdict.tone.strong())
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(c.value, color = c.verdict.tone.strong(), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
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
    Canvas(Modifier.size(34.dp)) {
        val line = 5.dp.toPx()
        val at = Offset(line / 2, line / 2); val box = Size(size.width - line, size.height - line)
        drawArc(color.copy(alpha = 0.2f), 0f, 360f, false, at, box, style = Stroke(line))
        drawArc(color, -90f, 360f * share.coerceIn(0f, 1f), false, at, box, style = Stroke(line, cap = StrokeCap.Round))
    }
}

/** A row that scrolls to the edges of its panel. */
@Composable
private fun SideScroll(gap: Dp, content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(gap), content = content)

@Composable
private fun PeopleRow(s: Session, people: List<User>, work: List<Save>?, activeToday: Set<String>, go: (String) -> Unit) = Panel("Who uses PureFlow", action = "Users", onAction = { go("users") }) {
    val counts = remember(work) { work.orEmpty().groupingBy { it.doneBy }.eachCount() }
    val sorted = remember(people, counts, activeToday) { people.sortedWith(compareByDescending<User> { it.username in activeToday }.thenByDescending { counts[it.username] ?: 0 }.thenBy { it.name.lowercase() }) }
    if (people.isEmpty()) Hint("Nobody has been added yet.") else Hint("A blue ring means active today. Numbers are for the last $DAYS days.")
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
private fun Usage(s: Session, work: List<Save>?, today: LocalDate, go: (String) -> Unit) = Panel("Saves per day", action = "Activity", onAction = { go("activity") }) {
    if (work == null) return@Panel Loading(s)
    val days = remember(today) { (DAYS - 1 downTo 0).map { today.minusDays(it) } }
    val byDay = remember(work) { work.groupBy { it.day() } }
    // Six hours each, from midnight.
    val parts = remember(work) { work.groupingBy { it.day() to it.at.atZone(ZoneId.systemDefault()).hour / 6 }.eachCount() }
    val most = days.maxOf { byDay[it]?.size ?: 0 }
    if (most == 0) return@Panel Hint("No saves in the last $DAYS days.")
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
            Spacer(Modifier.height(104.dp))
            for (p in dayParts) Box(Modifier.height(cell + 3.dp), Alignment.CenterStart) { Text(p, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall) }
        }
        for (d in days) {
            val n = byDay[d]?.size ?: 0
            Column(
                Modifier.weight(1f).clickable(null, null) { picked = d }
                    .semantics { contentDescription = "${d.format(shortDay)}: ${saves(n)}"; selected = d == picked }.padding(horizontal = 1.5.dp),
            ) {
                Box(Modifier.fillMaxWidth().height(100.dp), Alignment.BottomCenter) {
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
    Hint("A stronger blue means more saves at that time of day. Tap a day to read it.")
}

@Composable
private fun PhoneCards(s: Session, h: Health?, go: (String) -> Unit) = Panel("Phones", action = "Details", onAction = { go("phones") }) {
    val phones = remember(s.db) { s.db.devices.values.sortedByDescending { it.lastSeen } }
    if (phones.isEmpty()) return@Panel Hint("A phone shows up here after it is opened while online.")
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
                    Avatar(name, 52.dp, s.db.profile(d.username).photo)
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
private fun Latest(s: Session, work: List<Save>?, go: (String) -> Unit) = Panel("Latest", action = "See all", onAction = { go("activity") }) {
    if (work == null) return@Panel Loading(s)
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

/** A tinted square that opens something. */
private class Tile(val icon: Int, val tone: Tone, val label: String, val route: String, val value: String? = null)

@Composable
private fun Tiles(tiles: List<Tile>, go: (String) -> Unit) {
    val across = if (tight()) 2 else 3
    for (row in tiles.chunked(across)) Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (t in row) Surface({ go(t.route) }, Modifier.weight(1f).fillMaxHeight(), shape = RoundedCornerShape(18.dp), color = t.tone.soft(), contentColor = t.tone.strong()) {
            Column(Modifier.padding(8.dp, 14.dp), Arrangement.spacedBy(6.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                Ic(t.icon, 26.dp)
                if (t.value != null) Text(t.value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(t.label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
            }
        }
        repeat(across - row.size) { Spacer(Modifier.weight(1f)) }
    }
}

/** How much people keep in PureFlow. Amounts of money stay on the owner's pages. */
@Composable
private fun Records(s: Session, go: (String) -> Unit) = Panel("What PureFlow holds") {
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
private fun About(s: Session, go: (String) -> Unit) = Panel("About you", action = "Edit", onAction = { go("profile/${s.user.username}/edit") }) {
    val p = s.db.profile(s.user.username)
    @Composable
    fun line(icon: Int, title: String, text: String?, route: String) = Item(
        text ?: "Not added yet", title, leading = { IconTile(icon, if (text == null) Tone.QUIET else Tone.WATER, 40.dp) }, end = { Chevron() },
    ) { go(route) }
    line(R.drawable.ic_phone_android, "Phone number", p.phone.ifBlank { null }, "profile/${s.user.username}/edit")
    line(R.drawable.ic_place, "Address", p.address.ifBlank { null }, "profile/${s.user.username}/edit")
    line(R.drawable.ic_badge, "ID card", p.idType?.let { "${it.label} ending ${p.idLast}" }, "profile/${s.user.username}")
    if (!p.complete) { Meter(p.done / p.steps.size.toFloat(), Tone.VIOLET); Hint("${p.done} of ${p.steps.size} complete: photo, phone number and ID card") }
}

@Composable
private fun Tools(go: (String) -> Unit) = Panel("Your tools") {
    Tiles(listOf(
        Tile(R.drawable.ic_storage, Tone.QUIET, "Data storage", "storage"), Tile(R.drawable.ic_bar_chart, Tone.QUIET, "Data volume", "volume"), Tile(R.drawable.ic_insights, Tone.QUIET, "Team performance", "team"),
        Tile(R.drawable.ic_home, Tone.QUIET, "Owner's home page", "owner-home"), Tile(R.drawable.ic_bar_chart, Tone.QUIET, "Reports", "reports"), Tile(R.drawable.ic_restart_alt, Tone.QUIET, "Test mode and reset", "reset"),
    ), go)
}
