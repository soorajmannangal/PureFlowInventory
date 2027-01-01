package com.pureflow.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pureflow.app.R
import com.pureflow.core.RequestStatus
import com.pureflow.core.ServiceRequest
import kotlin.math.absoluteValue

/** The deep-water header behind every page title. Its content is always light, in both themes. */
val HeaderBrush = Brush.linearGradient(listOf(Color(0xFF003B57), Color(0xFF006A8E)))
val OnHeader = Color.White
val OnHeaderSoft = Color(0xFFC3E3F2)

enum class Tone { WATER, GOOD, WARN, BAD, QUIET, VIOLET }

@Composable
fun Tone.soft(): Color = if (isSystemInDarkTheme()) when (this) {
    Tone.WATER -> Color(0xFF0B3F57); Tone.GOOD -> Color(0xFF123F2B); Tone.WARN -> Color(0xFF4A3410)
    Tone.BAD -> Color(0xFF54211F); Tone.QUIET -> Color(0xFF2C343A); Tone.VIOLET -> Color(0xFF352F5B)
} else when (this) {
    Tone.WATER -> Color(0xFFDCF0FA); Tone.GOOD -> Color(0xFFDDF3E6); Tone.WARN -> Color(0xFFFDEBCB)
    Tone.BAD -> Color(0xFFFCE1DE); Tone.QUIET -> Color(0xFFE8EDF1); Tone.VIOLET -> Color(0xFFE8E4FA)
}

@Composable
fun Tone.strong(): Color = if (isSystemInDarkTheme()) when (this) {
    Tone.WATER -> Color(0xFF9ED8F5); Tone.GOOD -> Color(0xFF93DDB4); Tone.WARN -> Color(0xFFF7C876)
    Tone.BAD -> Color(0xFFFFB4AC); Tone.QUIET -> Color(0xFFC3CDD4); Tone.VIOLET -> Color(0xFFCBC2FF)
} else when (this) {
    Tone.WATER -> Color(0xFF005A7D); Tone.GOOD -> Color(0xFF136B3D); Tone.WARN -> Color(0xFF7D4F00)
    Tone.BAD -> Color(0xFFA62B22); Tone.QUIET -> Color(0xFF47545E); Tone.VIOLET -> Color(0xFF4C3FA0)
}

@Composable
fun Ic(@DrawableRes id: Int, size: Dp = 24.dp, tint: Color = LocalContentColor.current, label: String? = null) =
    Icon(painterResource(id), label?.let { tr(it) }, Modifier.size(size), tint)

@Composable
fun Chip(text: String, tone: Tone, @DrawableRes icon: Int? = null) = Row(
    Modifier.clip(RoundedCornerShape(8.dp)).background(tone.soft()).padding(horizontal = 8.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
) {
    if (icon != null) Ic(icon, 14.dp, tone.strong())
    Text(text, color = tone.strong(), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
fun StatusChip(r: ServiceRequest) = when (r.status) {
    RequestStatus.PLACED -> if (r.technicianId == null) Chip("Not assigned", Tone.WARN, R.drawable.ic_schedule) else Chip("Assigned", Tone.WATER, R.drawable.ic_engineering)
    RequestStatus.RESOLVED -> Chip("Resolved", Tone.GOOD, R.drawable.ic_check_circle)
    RequestStatus.REJECTED -> Chip("Rejected", Tone.QUIET, R.drawable.ic_cancel)
}

private val avatarTones = listOf(Tone.WATER, Tone.VIOLET, Tone.GOOD, Tone.WARN)

@Composable
fun Avatar(name: String, size: Dp = 44.dp, photo: String? = null) {
    val picture = rememberPicture(photo)
    if (picture != null) return Image(picture, null, Modifier.size(size).clip(CircleShape), contentScale = ContentScale.Crop)
    val tone = avatarTones[name.hashCode().absoluteValue % avatarTones.size]
    val initials = name.split(' ').filter { it.isNotBlank() }.let { words ->
        if (words.size > 1) "${words.first().first()}${words.last().first()}" else name.trim().take(2)
    }.uppercase()
    Box(Modifier.size(size).clip(CircleShape).background(tone.soft()), Alignment.Center) {
        Text(initials, color = tone.strong(), fontWeight = FontWeight.SemiBold, fontSize = (size.value * 0.36f).sp)
    }
}

@Composable
fun IconTile(@DrawableRes icon: Int, tone: Tone = Tone.WATER, size: Dp = 44.dp) =
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(tone.soft()), Alignment.Center) { Ic(icon, size * 0.52f, tone.strong()) }

/** Marks the record that is open beside its list, on a tablet. */
@Composable
fun isPicked(route: String) = LocalPicked.current == route

@Composable
private fun cardColor(selected: Boolean) = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLowest

/** A white card. Everything on a page sits in one of these. */
@Composable
fun Panel(
    title: String? = null, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {},
    onClick: (() -> Unit)? = null, selected: Boolean = false, content: @Composable ColumnScope.() -> Unit,
) {
    val body: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (title != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (action != null) TextButton(onAction, contentPadding = PaddingValues(horizontal = 8.dp)) { Text(action) }
            }
            content()
        }
    }
    val shape = RoundedCornerShape(20.dp)
    val color = cardColor(selected)
    if (onClick == null) Surface(modifier.fillMaxWidth(), shape, color, content = body)
    else Surface(onClick, modifier.fillMaxWidth(), shape = shape, color = color, content = body)
}

/** One record: a picture, two lines of text, labels under them, and something at the end. */
@Composable
fun Item(
    title: String, detail: String = "", modifier: Modifier = Modifier, leading: @Composable () -> Unit = {},
    end: @Composable () -> Unit = {}, chips: (@Composable FlowRowScope.() -> Unit)? = null, onClick: (() -> Unit)? = null,
) = Row(
    modifier.fillMaxWidth().then(if (onClick != null) Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick) else Modifier)
        .heightIn(min = 48.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    leading()
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (chips != null) FlowRow(
            Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = chips,
        )
    }
    end()
}

@Composable
fun Chevron() = Ic(R.drawable.ic_chevron_right, 20.dp, MaterialTheme.colorScheme.outline)

/** A card holding a single [Item]. */
@Composable
fun ItemCard(
    title: String, detail: String = "", leading: @Composable () -> Unit = {}, end: @Composable () -> Unit = {},
    chips: (@Composable FlowRowScope.() -> Unit)? = null, selected: Boolean = false, onClick: () -> Unit,
) = Surface(onClick, Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = cardColor(selected)) {
    Item(title, detail, Modifier.padding(14.dp), leading, end, chips)
}

@Composable
fun Stat(value: String, label: String, @DrawableRes icon: Int, tone: Tone, modifier: Modifier = Modifier, onClick: () -> Unit) = Surface(
    onClick, modifier, shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest,
) {
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        IconTile(icon, tone, 36.dp)
        Column {
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun Empty(@DrawableRes icon: Int, title: String, body: String, action: String? = null, onAction: () -> Unit = {}) = Column(
    Modifier.fillMaxWidth().padding(vertical = 32.dp, horizontal = 24.dp),
    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    IconTile(icon, Tone.WATER, 64.dp)
    Spacer(Modifier.height(4.dp))
    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    if (action != null) FilledTonalButton(onAction) { Text(action) }
}

/** Filters in one row; it scrolls sideways when the labels are long. */
@Composable
fun <T> Choices(options: List<T>, selected: T, text: (T) -> String, onPick: (T) -> Unit) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    for (o in options) FilterChip(
        o == selected, { onPick(o) }, { Text(text(o)) }, shape = CircleShape,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            selectedContainerColor = MaterialTheme.colorScheme.primary, selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
        ),
        border = null,
    )
}

@Composable
fun SearchField(hint: String, value: String, onChange: (String) -> Unit) = TextField(
    value, onChange, Modifier.fillMaxWidth(), placeholder = { Text(hint) }, singleLine = true, shape = RoundedCornerShape(16.dp),
    leadingIcon = { Ic(R.drawable.ic_search) },
    trailingIcon = { if (value.isNotEmpty()) IconButton({ onChange("") }) { Ic(R.drawable.ic_close, label = "Clear search") } },
    colors = TextFieldDefaults.colors(
        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
    ),
)

/** A share of the largest value, used for stock levels and rankings. */
@Composable
fun Meter(fraction: Float, tone: Tone = Tone.WATER) = Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer)) {
    Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(tone.strong()))
}

class ChartColumn(val label: String, val value: Long, val spoken: String)

/** One series of columns. Tap a column to read its value; the largest is selected first. */
@Composable
fun ColumnChart(columns: List<ChartColumn>, modifier: Modifier = Modifier, empty: String = "No sales in this period.") {
    val largest = columns.maxOfOrNull { it.value } ?: 0
    if (largest == 0L) return Hint(empty, modifier)
    var picked by remember(columns) { mutableIntStateOf(columns.indexOfFirst { it.value == largest }.coerceAtLeast(0)) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        columns.getOrNull(picked)?.let { Text(it.spoken, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Row(Modifier.fillMaxWidth().height(132.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
            columns.forEachIndexed { i, c ->
                Box(
                    Modifier.weight(1f).fillMaxHeight().clickable { picked = i }.semantics { contentDescription = c.spoken },
                    Alignment.BottomCenter,
                ) {
                    val share = if (largest == 0L) 0f else c.value.toFloat() / largest
                    Box(
                        Modifier.widthIn(max = 24.dp).fillMaxWidth().fillMaxHeight(share.coerceAtLeast(if (c.value > 0) 0.03f else 0f))
                            .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = if (i == picked) 1f else 0.45f)),
                    )
                }
            }
        }
        HorizontalDivider()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (c in listOfNotNull(columns.firstOrNull(), columns.getOrNull(columns.size / 2).takeIf { columns.size > 4 }, columns.lastOrNull().takeIf { columns.size > 1 })) {
                Text(c.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
