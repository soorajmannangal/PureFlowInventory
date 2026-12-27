package com.pureflow.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pureflow.app.R
import com.pureflow.core.*
import java.time.LocalDate

private fun signed(n: Int) = if (n > 0) "+$n" else "$n"

private enum class StockFilter(val label: String) { ALL("All"), LOW("Low"), OUT("Out of stock") }

@Composable
fun StockChip(have: Int, p: Part) = when {
    have <= 0 -> Chip("Out of stock", Tone.BAD, R.drawable.ic_cancel)
    have <= p.lowStockAt -> Chip("$have left", Tone.WARN, R.drawable.ic_warning)
    else -> Chip("$have in stock", Tone.GOOD, R.drawable.ic_check_circle)
}

@Composable
fun StockScreen(s: Session, go: (String) -> Unit, back: (() -> Unit)? = null) {
    var search by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(StockFilter.ALL) }
    var editing by remember { mutableStateOf(false) }
    val low = remember(s.db) { s.db.lowStock() }
    fun matches(p: Part, f: StockFilter) = when (f) {
        StockFilter.ALL -> true
        StockFilter.LOW -> p in low && s.db.stock(p.id) > 0
        StockFilter.OUT -> s.db.stock(p.id) <= 0
    }
    val list = remember(s.db, search, filter) {
        s.db.parts.values.filter { matches(it, filter) && (it.name + " " + it.details).contains(search.trim(), true) }.sortedBy { it.name.lowercase() }
    }
    Page("Stock", back, actions = {
        if (s.can(Action.CHANGE_STOCK)) IconButton({ go("movements") }) { Ic(R.drawable.ic_history, label = "Stock movements") }
    }, fab = {
        if (s.can(Action.EDIT_LISTS)) AddButton("New part") { editing = true }
    }) { padding ->
        PageList(padding) {
            item { SearchField("Search parts", search) { search = it } }
            item { Choices(StockFilter.entries, filter, { f -> "${f.label} (${s.db.parts.values.count { matches(it, f) }})" }) { filter = it } }
            if (list.isEmpty()) item {
                if (s.db.parts.isEmpty()) Empty(R.drawable.ic_inventory_2, "No parts yet", "Add the parts you use, with how many you have now.")
                else Empty(R.drawable.ic_search, "No parts found", "Try a shorter word, or another filter.")
            }
            items(list, key = { it.id }) { p ->
                val have = s.db.stock(p.id)
                Panel(onClick = { go("part/${p.id}") }) {
                    Item(p.name, p.details, leading = { IconTile(R.drawable.ic_inventory_2) }, end = { StockChip(have, p) })
                    StockMeter(have, p)
                }
            }
        }
    }
    if (editing) PartDialog(s, null) { editing = false }
}

/** Full means four times the warning level or more, so a part near its warning level looks near empty. */
@Composable
private fun StockMeter(have: Int, p: Part) =
    Meter(have / (maxOf(p.lowStockAt, 1) * 4f), if (have <= 0) Tone.BAD else if (have <= p.lowStockAt) Tone.WARN else Tone.GOOD)

@Composable
fun PartScreen(s: Session, id: String, back: () -> Unit) {
    val p = s.db.parts[id]
    var editing by remember { mutableStateOf(false) }
    var changing by remember { mutableStateOf(0) }
    val history = remember(s.db, id) { s.db.movements.values.filter { it.partId == id }.sortedByDescending { it.at } }
    Page(p?.name ?: "Part", back, actions = {
        if (p != null && s.can(Action.EDIT_LISTS)) IconButton({ editing = true }) { Ic(R.drawable.ic_edit, label = "Edit part") }
    }) { padding ->
        PageList(padding) {
            if (p != null) item {
                val have = s.db.stock(id)
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("$have", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
                            Hint("in stock, warning at ${p.lowStockAt}")
                        }
                        StockChip(have, p)
                    }
                    StockMeter(have, p)
                    if (p.details.isNotBlank()) Text(p.details)
                    if (s.can(Action.CHANGE_STOCK)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button({ changing = 1 }, Modifier.weight(1f)) { Text("Add stock") }
                        FilledTonalButton({ changing = -1 }, Modifier.weight(1f)) { Text("Remove stock") }
                    }
                }
            }
            item { Heading("History") }
            if (history.isEmpty()) item { Hint("Nothing has gone in or out yet.") }
            items(history, key = { it.id }) { Panel { MovementItem(s, it, showPart = false) } }
        }
    }
    if (editing && p != null) PartDialog(s, p) { editing = false }
    if (changing != 0) StockDialog(s, id, changing) { changing = 0 }
}

@Composable
private fun MovementItem(s: Session, m: Movement, showPart: Boolean) = Item(
    if (showPart) s.db.parts[m.partId]?.name ?: "?" else m.reason,
    (if (showPart) m.reason + "\n" else "") + "${s.db.personName(m.by, s.user)}, ${time(m.at)}",
    leading = { if (m.qty > 0) IconTile(R.drawable.ic_arrow_downward, Tone.GOOD, 40.dp) else IconTile(R.drawable.ic_arrow_upward, Tone.WARN, 40.dp) },
    end = { Text(signed(m.qty), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) },
)

@Composable
private fun StockDialog(s: Session, partId: String, sign: Int, onClose: () -> Unit) {
    val opId = remember { newId() }
    var qty by remember { mutableStateOf("") }
    var reason by remember { mutableStateOf("") }
    val n = qty.toIntOrNull()?.takeIf { it > 0 }
    FormDialog(if (sign > 0) "Add stock" else "Remove stock", "Save", n != null && !s.busy, onClose, {
        s.save(AdjustStock(opId, s.user.username, nowIso(), partId, sign * n!!, reason), onClose)
    }) {
        Field("Quantity", qty, { qty = it }, KeyboardType.Number)
        Field("Reason (optional)", reason, { reason = it })
    }
}

@Composable
private fun PartDialog(s: Session, part: Part?, onClose: () -> Unit) {
    val opId = remember { newId() }
    var name by remember { mutableStateOf(part?.name ?: "") }
    var details by remember { mutableStateOf(part?.details ?: "") }
    var qty by remember { mutableStateOf("0") }
    var low by remember { mutableStateOf("${part?.lowStockAt ?: 5}") }
    val opening = if (part == null) qty.toIntOrNull() else 0
    val lowAt = low.toIntOrNull()
    FormDialog(if (part == null) "New part" else "Edit part", "Save", name.isNotBlank() && opening != null && lowAt != null && !s.busy, onClose, {
        s.save(SavePart(opId, s.user.username, nowIso(), Part(part?.id ?: opId, name, details.trim(), lowAt!!), opening!!), onClose)
    }) {
        Field("Name", name, { name = it })
        Field("Details (optional)", details, { details = it })
        if (part == null) Field("Quantity in stock now", qty, { qty = it }, KeyboardType.Number)
        Field("Warn when stock falls to", low, { low = it }, KeyboardType.Number)
    }
}

@Composable
fun MovementsScreen(s: Session, back: () -> Unit) {
    val today = LocalDate.now()
    var from by rememberSaveable { mutableStateOf(today.minusDays(7)) }
    var to by rememberSaveable { mutableStateOf(today) }
    val list = remember(s.db, from, to) { s.db.movementsBetween(from, to) }
    Page("Stock movements", back) { padding ->
        PageList(padding) {
            item { Panel { DateRange(from, to) { a, b -> from = a; to = b } } }
            if (list.isEmpty()) item { Empty(R.drawable.ic_swap_vert, "No stock movements", "Nothing went in or out in these dates.") }
            items(list, key = { it.id }) { Panel { MovementItem(s, it, showPart = true) } }
        }
    }
}
