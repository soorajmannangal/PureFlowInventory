package com.pureflow.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pureflow.core.*
import java.time.LocalDate

private fun signed(n: Int) = if (n > 0) "+$n" else "$n"

@Composable
fun StockScreen(s: Session, go: (String) -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    val list = remember(s.db, search) { s.db.parts.values.filter { it.name.contains(search.trim(), true) }.sortedBy { it.name.lowercase() } }
    Page("Stock", fab = {
        if (s.can(Action.EDIT_LISTS)) AddButton("New part") { editing = true }
    }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(bottom = 88.dp)) {
            item { Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { Field("Search parts", search, { search = it }) } }
            if (list.isEmpty()) item { Hint("No parts found.", Modifier.padding(16.dp)) }
            items(list, key = { it.id }) { p ->
                val have = s.db.stock(p.id)
                RecordRow(p.name, p.details, "$have", if (have == 0) "Out of stock" else if (have <= p.lowStockAt) "Low stock" else null, true) { go("part/${p.id}") }
            }
        }
    }
    if (editing) PartDialog(s, null) { editing = false }
}

@Composable
fun PartScreen(s: Session, id: String, back: () -> Unit) {
    val p = s.db.parts[id]
    var editing by remember { mutableStateOf(false) }
    var changing by remember { mutableStateOf(0) }
    val history = remember(s.db, id) { s.db.movements.values.filter { it.partId == id }.sortedByDescending { it.at } }
    Page(p?.name ?: "Part", back, actions = { if (p != null && s.can(Action.EDIT_LISTS)) TextButton({ editing = true }) { Text("Edit") } }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            if (p != null) item {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("${s.db.stock(id)} in stock", style = MaterialTheme.typography.headlineMedium)
                    Hint("Low-stock warning at ${p.lowStockAt}")
                    if (p.details.isNotBlank()) Text(p.details)
                    if (s.can(Action.CHANGE_STOCK)) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button({ changing = 1 }, Modifier.weight(1f)) { Text("Add stock") }
                        OutlinedButton({ changing = -1 }, Modifier.weight(1f)) { Text("Remove stock") }
                    }
                    Heading("History")
                }
            }
            items(history, key = { it.id }) { MovementRow(s.db, it, showPart = false) }
        }
    }
    if (editing && p != null) PartDialog(s, p) { editing = false }
    if (changing != 0) StockDialog(s, id, changing) { changing = 0 }
}

@Composable
private fun MovementRow(db: Db, m: Movement, showPart: Boolean) = RecordRow(
    if (showPart) db.parts[m.partId]?.name ?: "?" else m.reason,
    (if (showPart) m.reason + "\n" else "") + "${db.users[m.by]?.name ?: m.by}, ${time(m.at)}", signed(m.qty),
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
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            item {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    DateRange(from, to) { a, b -> from = a; to = b }
                    if (list.isEmpty()) Hint("No stock movements in these dates.")
                }
            }
            items(list, key = { it.id }) { MovementRow(s.db, it, showPart = true) }
        }
    }
}
