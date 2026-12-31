package com.pureflow.app.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pureflow.app.R
import com.pureflow.core.*
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

private val longDay = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH)
private val mediumDay = DateTimeFormatter.ofPattern("EEE, d MMMM", Locale.ENGLISH)
/** Below the status bar. */
private val CoverHeight = 122.dp
private val RingSize = 108.dp
/** How far the photo reaches up into the cover. */
private val RingLift = 54.dp

enum class Verdict(val tone: Tone, @DrawableRes val icon: Int) {
    GOOD(Tone.GOOD, R.drawable.ic_check_circle), LATE(Tone.WARN, R.drawable.ic_warning), BAD(Tone.BAD, R.drawable.ic_warning), UNKNOWN(Tone.QUIET, R.drawable.ic_schedule);
    val needsLook get() = this == BAD || this == LATE
}

/** The ring around the photo, one arc for each of [parts], and the line under the name. */
class FrontStatus(val parts: List<Pair<String, Verdict>>, val name: String, val good: String, val checking: String = "Checking") {
    val waiting = parts.filter { it.second.needsLook }
    val trouble = if (waiting.isEmpty()) null else if (waiting.any { it.second == Verdict.BAD }) Verdict.BAD else Verdict.LATE
}
class FrontFigure(val value: String, val label: String, val route: String)

/** The tab and the open sections, kept on this phone so the page comes back the way it was left. */
private class FrontMemory(private val prefs: SharedPreferences, val tabs: List<String>) {
    private val tabState = mutableStateOf(tabs.firstOrNull { it.equals(prefs.getString("tab", null), true) } ?: tabs.first())
    var tab: String
        get() = tabState.value
        set(value) { tabState.value = value; prefs.edit().putString("tab", value).apply() }
    private val open = mutableStateMapOf<String, Boolean>()
    fun isOpen(section: String, usually: Boolean) = open[section] ?: prefs.getBoolean("open $section", usually)
    fun setOpen(section: String, value: Boolean) { open[section] = value; prefs.edit().putBoolean("open $section", value).apply() }
}
private val LocalFront = staticCompositionLocalOf<FrontMemory> { error("Only on the front page") }

/** A panel on a front page that folds away when its title is tapped. Folded, it still says the main thing in [summary]. */
@Composable
fun Section(title: String, summary: String, action: String? = null, onAction: () -> Unit = {}, usuallyOpen: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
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

/** A home page like a profile: a cover, the photo in a ring, the main figures, and tabs with sections that fold. */
@Composable
fun FrontPage(
    s: Session, go: (String) -> Unit,
    /** Where this phone keeps the tab and the folded sections. */
    memory: String,
    /** The first tab explains [status]. */
    tabs: List<String>, status: FrontStatus, figures: List<FrontFigure>,
    /** Shows a cloud beside the date while everything is saved online. */
    showSaved: Boolean = false,
    /** What a tap on the line under the name does, when it is not to show the first tab. */
    onStatus: (() -> Unit)? = null, content: @Composable ColumnScope.(tab: String) -> Unit,
) {
    val context = LocalContext.current
    val front = remember { FrontMemory(context.getSharedPreferences(memory, Context.MODE_PRIVATE), tabs) }
    val scroll = rememberScrollState()
    // Where the tabs reach the slim header, which then takes them over.
    var tabsAt by remember { mutableIntStateOf(Int.MAX_VALUE) }
    // Under a page title the status bar is already taken care of.
    var consumed by remember { mutableStateOf(WindowInsets(0)) }
    val top = WindowInsets.statusBars.exclude(consumed).asPaddingValues().calculateTopPadding()
    val slim = with(LocalDensity.current) { (top + 56.dp).roundToPx() }
    val pinAt = if (tabsAt == Int.MAX_VALUE) tabsAt else (tabsAt - slim).coerceAtLeast(0)
    LaunchedEffect(front.tab) { if (pinAt != Int.MAX_VALUE && scroll.value > pinAt) scroll.scrollTo(pinAt + 1) }
    CompositionLocalProvider(LocalFront provides front) {
        Box(Modifier.fillMaxSize().onConsumedWindowInsetsChanged { consumed = it }) {
            Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                Identity(s, status, top, scroll, showSaved, go) { if (onStatus != null) onStatus() else front.tab = tabs.first() }
                Column(Modifier.padding(16.dp, 12.dp, 16.dp, 0.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest) {
                        Row(Modifier.height(IntrinsicSize.Min).padding(8.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            figures.forEachIndexed { i, f -> if (i > 0) VerticalDivider(); Figure(f.value, f.label) { go(f.route) } }
                        }
                    }
                    UpdateCard(s)
                    SyncBanner(s)
                    NewMessages(s, go)
                }
                Box(Modifier.onPlaced { tabsAt = it.positionInParent().y.toInt() }.padding(16.dp, 12.dp)) { Tabs(front, status.trouble) }
                Column(Modifier.padding(16.dp, 0.dp, 16.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content(front.tab) }
            }
            SlimHeader(s, scroll, pinAt, front, status.trouble, go)
        }
    }
}

@Composable
private fun Tabs(front: FrontMemory, trouble: Verdict?) = Row(Modifier.fillMaxWidth().clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerLowest).padding(4.dp).selectableGroup()) {
    for (t in front.tabs) {
        val on = t == front.tab
        val back by animateColorAsState(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primary.copy(alpha = 0f))
        Row(
            Modifier.weight(1f).heightIn(min = 44.dp).clip(CircleShape).background(back).selectable(on, null, null, role = Role.Tab) { front.tab = t },
            Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
        ) {
            Text(t, color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            if (t == front.tabs.first() && trouble != null && !on) Box(Modifier.size(8.dp).clip(CircleShape).background(trouble.tone.strong()))
        }
    }
}

/** The cover, the photo in its ring, and who this is. */
@Composable
private fun Identity(s: Session, status: FrontStatus, top: Dp, scroll: ScrollState, showSaved: Boolean, go: (String) -> Unit, showStatus: () -> Unit) = Box(Modifier.fillMaxWidth()) {
    Cover(scroll, top + CoverHeight)
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(20.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
        val greeting = when (LocalTime.now().hour) { in 4..11 -> "Good morning"; in 12..16 -> "Good afternoon"; else -> "Good evening" }
        Column(Modifier.weight(1f)) {
            Text(greeting, color = OnHeader, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(LocalDate.now().format(if (showSaved && tight()) mediumDay else longDay), Modifier.weight(1f, false), OnHeaderSoft, style = MaterialTheme.typography.bodyMedium)
                if (showSaved) when {
                    s.sync.syncing -> Ic(R.drawable.ic_sync, 16.dp, OnHeaderSoft, "Syncing")
                    s.sync.accessProblem != null || s.sync.offline -> Ic(R.drawable.ic_cloud_off, 16.dp, OnHeaderSoft, "Not connected")
                    s.sync.pending.isNotEmpty() -> Ic(R.drawable.ic_sync, 16.dp, OnHeaderSoft, "Waiting to sync")
                    else -> Ic(R.drawable.ic_cloud_done, 16.dp, OnHeaderSoft, "Everything is saved")
                }
            }
        }
        MessagesButton(s, go)
    }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = top + CoverHeight - RingLift, end = 16.dp), Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(RingSize).clip(CircleShape).background(MaterialTheme.colorScheme.background).clickable(onClickLabel = "Open your profile", role = Role.Button) { go("profile/${s.user.username}") }, Alignment.Center) {
            StatusRing(status)
            Avatar(s.user.name, RingSize - 26.dp, s.db.profile(s.user.username).photo)
        }
        Column(Modifier.weight(1f).padding(top = RingLift)) {
            PlainText(s.user.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            val (line, verdict) = when {
                status.trouble != null -> (if (status.waiting.size == 1) "1 thing needs a look" else "${status.waiting.size} things need a look") to status.trouble
                status.parts.any { it.second == Verdict.UNKNOWN } -> status.checking to Verdict.UNKNOWN
                else -> status.good to Verdict.GOOD
            }
            Row(Modifier.clip(CircleShape).background(verdict.tone.soft()).clickable(onClickLabel = "Show what this is about", role = Role.Button, onClick = showStatus).padding(10.dp, 5.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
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

/** One arc for each part, so trouble shows around the photo before anything is read. */
@Composable
private fun StatusRing(status: FrontStatus) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val drawn by animateFloatAsState(if (shown) 1f else 0f, tween(900, easing = FastOutSlowInEasing))
    val colors = status.parts.map { if (it.second == Verdict.UNKNOWN) MaterialTheme.colorScheme.outlineVariant else it.second.tone.strong() }
    val spoken = status.name + if (status.waiting.isEmpty()) "" else ". Needs a look: ${status.waiting.joinToString { it.first }}"
    Canvas(Modifier.fillMaxSize().padding(6.dp).semantics { contentDescription = spoken }) {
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
    // Large amounts shrink to stay on one line.
    androidx.compose.material3.Text(value, fontWeight = FontWeight.Bold, maxLines = 1, autoSize = TextAutoSize.StepBased(12.sp, 22.sp), style = MaterialTheme.typography.titleLarge)
    Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
}

/** True on a narrow phone or with large text, where words would break in the middle of a tile. */
@Composable
fun tight() = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() / fontScale < 330.dp }

/** A row that scrolls to the edges of its panel. */
@Composable
fun SideScroll(gap: Dp, content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(gap), content = content)

/** A tinted square that opens something. */
class Tile(val icon: Int, val tone: Tone, val label: String, val route: String, val value: String? = null)

@Composable
fun Tiles(tiles: List<Tile>, go: (String) -> Unit) {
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

@Composable
fun About(s: Session, go: (String) -> Unit) = Section(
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

