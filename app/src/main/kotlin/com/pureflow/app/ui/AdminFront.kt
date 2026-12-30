package com.pureflow.app.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
/** Below the status bar. */
private val CoverHeight = 122.dp
private val RingSize = 108.dp
/** How far the photo reaches up into the cover. */
private val RingLift = 54.dp
private fun number(n: Int) = "%,d".format(Locale.ENGLISH, n)
private fun saves(n: Int) = if (n == 1) "1 save" else "${number(n)} saves"

private enum class Verdict(val tone: Tone, @DrawableRes val icon: Int) {
    GOOD(Tone.GOOD, R.drawable.ic_check_circle), LATE(Tone.WARN, R.drawable.ic_warning), BAD(Tone.BAD, R.drawable.ic_warning), UNKNOWN(Tone.QUIET, R.drawable.ic_schedule),
}

/** One thing that is watched. [share] fills its gauge, when it has one. */
private class Check(val title: String, val value: String, val detail: String, val verdict: Verdict, val route: String?, val share: Float? = null) {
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

private enum class FrontTab(val label: String) { HEALTH("Health"), PEOPLE("People"), USAGE("Usage"), TOOLS("Tools") }

/** The tab and the open sections, kept on this phone so the page comes back the way it was left. */
private class FrontMemory(private val prefs: SharedPreferences) {
    private val tabState = mutableStateOf(FrontTab.entries.firstOrNull { it.name == prefs.getString("tab", null) } ?: FrontTab.HEALTH)
    var tab: FrontTab
        get() = tabState.value
        set(value) { tabState.value = value; prefs.edit().putString("tab", value.name).apply() }
    private val open = mutableStateMapOf<String, Boolean>()
    fun isOpen(section: String, usually: Boolean) = open[section] ?: prefs.getBoolean("open $section", usually)
    fun setOpen(section: String, value: Boolean) { open[section] = value; prefs.edit().putBoolean("open $section", value).apply() }
}
private val LocalFront = staticCompositionLocalOf<FrontMemory> { error("Only on the front page") }

/** A panel that folds away when its title is tapped. Folded, it still says the main thing in [summary]. */
@Composable
private fun Section(title: String, summary: String, action: String? = null, onAction: () -> Unit = {}, usuallyOpen: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    val front = LocalFront.current
    val open = front.isOpen(title, usuallyOpen)
    val turn by animateFloatAsState(if (open) -90f else 90f)
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(20.dp), MaterialTheme.colorScheme.surfaceContainerLowest) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = if (open) "Close" else "Open") { front.setOpen(title, !open) }
                    .semantics { stateDescription = if (open) "Open" else "Closed" }.heightIn(min = 52.dp).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (!open) Text(summary, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (open && action != null) TextButton(onAction, contentPadding = PaddingValues(horizontal = 8.dp)) { Text(action) }
                Spacer(Modifier.width(4.dp))
                Box(Modifier.rotate(turn)) { Ic(R.drawable.ic_chevron_right, 24.dp, MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            AnimatedVisibility(open) { Column(Modifier.fillMaxWidth().padding(16.dp, 0.dp, 16.dp, 16.dp), Arrangement.spacedBy(10.dp), content = content) }
        }
    }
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
    val context = LocalContext.current
    val front = remember { FrontMemory(context.getSharedPreferences("front", Context.MODE_PRIVATE)) }
    val trouble = checks.filter { it.needsLook }.let { bad -> if (bad.isEmpty()) null else if (bad.any { it.verdict == Verdict.BAD }) Verdict.BAD else Verdict.LATE }
    val scroll = rememberScrollState()
    // Where the tabs reach the slim header, which then takes them over.
    var tabsAt by remember { mutableIntStateOf(Int.MAX_VALUE) }
    val slim = with(LocalDensity.current) { (statusBar() + 56.dp).roundToPx() }
    val pinAt = if (tabsAt == Int.MAX_VALUE) tabsAt else (tabsAt - slim).coerceAtLeast(0)
    LaunchedEffect(front.tab) { if (pinAt != Int.MAX_VALUE && scroll.value > pinAt) scroll.scrollTo(pinAt + 1) }
    CompositionLocalProvider(LocalFront provides front) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                Identity(s, checks, trouble, scroll, go) { front.tab = FrontTab.HEALTH }
                Column(Modifier.padding(16.dp, 12.dp, 16.dp, 0.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest) {
                        Row(Modifier.height(IntrinsicSize.Min).padding(8.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Figure("${people.size}", "Users") { go("users") }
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
                }
                Box(Modifier.onPlaced { tabsAt = it.positionInParent().y.toInt() }.padding(16.dp, 12.dp)) { Tabs(front, trouble) }
                Column(Modifier.padding(16.dp, 0.dp, 16.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when (front.tab) {
                        FrontTab.HEALTH -> HealthTiles(checks, go)
                        FrontTab.PEOPLE -> { PeopleRow(s, people, work, activeToday, go); PhoneCards(s, h, go) }
                        FrontTab.USAGE -> { Usage(s, work, today, go); Latest(s, work, go) }
                        FrontTab.TOOLS -> { Tools(s, go); Records(s, go); About(s, go) }
                    }
                }
            }
            SlimHeader(s, scroll, pinAt, front, trouble, go)
        }
    }
}

@Composable
private fun statusBar() = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

@Composable
private fun Tabs(front: FrontMemory, trouble: Verdict?) = Row(Modifier.fillMaxWidth().clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerLowest).padding(4.dp).selectableGroup()) {
    for (t in FrontTab.entries) {
        val on = t == front.tab
        val back by animateColorAsState(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primary.copy(alpha = 0f))
        Row(
            Modifier.weight(1f).heightIn(min = 44.dp).clip(CircleShape).background(back).selectable(on, null, null, role = Role.Tab) { front.tab = t },
            Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
        ) {
            Text(t.label, color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            if (t == FrontTab.HEALTH && trouble != null && !on) Box(Modifier.size(8.dp).clip(CircleShape).background(trouble.tone.strong()))
        }
    }
}

/** The cover, the photo in its health ring, and who this is. */
@Composable
private fun Identity(s: Session, checks: List<Check>, trouble: Verdict?, scroll: ScrollState, go: (String) -> Unit, showHealth: () -> Unit) = Box(Modifier.fillMaxWidth()) {
    val top = statusBar()
    Cover(scroll, top + CoverHeight)
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(20.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
        val greeting = when (LocalTime.now().hour) { in 4..11 -> "Good morning"; in 12..16 -> "Good afternoon"; else -> "Good evening" }
        Column(Modifier.weight(1f)) {
            Text(greeting, color = OnHeader, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(LocalDate.now().format(longDay), color = OnHeaderSoft, style = MaterialTheme.typography.bodyMedium)
        }
        MessagesButton(s, go)
    }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = top + CoverHeight - RingLift, end = 16.dp), Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(RingSize).clip(CircleShape).background(MaterialTheme.colorScheme.background).clickable(onClickLabel = "Open your profile", role = Role.Button) { go("profile/${s.user.username}") }, Alignment.Center) {
            HealthRing(checks)
            Avatar(s.user.name, RingSize - 26.dp, s.db.profile(s.user.username).photo)
        }
        Column(Modifier.weight(1f).padding(top = RingLift)) {
            PlainText(s.user.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            val bad = checks.count { it.needsLook }
            val (line, verdict) = when {
                trouble != null -> (if (bad == 1) "1 thing needs a look" else "$bad things need a look") to trouble
                checks.any { it.verdict == Verdict.UNKNOWN } -> "Checking the app" to Verdict.UNKNOWN
                else -> "Everything is running well" to Verdict.GOOD
            }
            Row(Modifier.clip(CircleShape).background(verdict.tone.soft()).clickable(onClickLabel = "Show app health", role = Role.Button, onClick = showHealth).padding(10.dp, 5.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Ic(verdict.icon, 16.dp, verdict.tone.strong())
                Text(line, color = verdict.tone.strong(), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** Deep water with a moving surface. It stands still once it is scrolled away, or when the phone has animations off. */
@Composable
private fun Cover(scroll: ScrollState, tall: Dp) {
    val height = with(LocalDensity.current) { tall.roundToPx() }
    val onScreen by remember(height) { derivedStateOf { scroll.value < height } }
    val time: State<Float> = if (onScreen) rememberInfiniteTransition().animateFloat(0f, 1f, infiniteRepeatable(tween(12_000, easing = LinearEasing))) else remember { mutableFloatStateOf(0f) }
    val surface = MaterialTheme.colorScheme.background
    Canvas(Modifier.fillMaxWidth().height(tall).background(Brush.linearGradient(listOf(Color(0xFF002B45), Color(0xFF00658A), Color(0xFF1493A8))))) {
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

/** Keeps the name, messages and tabs in reach, and the clock readable, once the cover is scrolled away. */
@Composable
private fun SlimHeader(s: Session, scroll: ScrollState, from: Int, front: FrontMemory, trouble: Verdict?, go: (String) -> Unit) {
    val shown by remember(from) { derivedStateOf { scroll.value > from } }
    AnimatedVisibility(shown, enter = fadeIn(), exit = fadeOut()) {
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).clickable(null, null) {}) {
            Row(Modifier.fillMaxWidth().background(HeaderBrush).statusBarsPadding().height(56.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Avatar(s.user.name, 36.dp, s.db.profile(s.user.username).photo)
                PlainText(s.user.name, Modifier.weight(1f), OnHeader, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                MessagesButton(s, go)
            }
            Box(Modifier.padding(16.dp, 12.dp)) { Tabs(front, trouble) }
        }
    }
}

@Composable
private fun RowScope.Figure(value: String, label: String, onClick: () -> Unit) = Column(
    Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick).padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally,
) {
    Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
}

/** True on a narrow phone or with large text, where words would break in the middle of a tile. */
@Composable
private fun tight() = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() / fontScale < 330.dp }

@Composable
private fun HealthTiles(checks: List<Check>, go: (String) -> Unit) = Section(
    "App health", checks.filter { it.needsLook }.joinToString { "${it.title}: ${it.value}" }.ifEmpty { if (checks.any { it.verdict == Verdict.UNKNOWN }) "Checking" else "All ${checks.size} checks are fine" },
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

/** A row that scrolls to the edges of its panel. */
@Composable
private fun SideScroll(gap: Dp, content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(gap), content = content)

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
private fun About(s: Session, go: (String) -> Unit) = Section(
    "About you", s.db.profile(s.user.username).let { "${it.done} of ${it.steps.size} details added" }, action = "Edit", onAction = { go("profile/${s.user.username}/edit") }, usuallyOpen = false,
) {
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
private fun Tools(s: Session, go: (String) -> Unit) = Section("Your tools", "Storage, team, sharing and reset") {
    Tiles(listOf(
        Tile(R.drawable.ic_storage, Tone.WATER, "Data storage", "storage"), Tile(R.drawable.ic_bar_chart, Tone.VIOLET, "Data volume", "volume"), Tile(R.drawable.ic_insights, Tone.GOOD, "Team performance", "team"),
        Tile(R.drawable.ic_home, Tone.WATER, "Owner's home page", "owner-home"), Tile(R.drawable.ic_share, Tone.GOOD, "Share the app", "share"), Tile(R.drawable.ic_restart_alt, Tone.WARN, "Test mode and reset", "reset"),
    )) { if (it == "share") s.shareApp() else go(it) }
}
