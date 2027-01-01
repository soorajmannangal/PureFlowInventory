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

private enum class StockFilter(val label: String) { ALL("All"), LOW("Low"), OUT("Out of stock"), MINE("With me") }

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
        StockFilter.MINE -> s.db.stockAt(p.id, s.user.technicianId) > 0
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
            item { Choices(StockFilter.entries.filter { it != StockFilter.MINE || s.user.technicianId != null }, filter, { f -> "${f.label} (${s.db.parts.values.count { matches(it, f) }})" }) { filter = it } }
            if (list.isEmpty()) item {
                if (s.db.parts.isEmpty()) Empty(R.drawable.ic_inventory_2, "No parts yet", "Add the parts you use, with how many you have now.")
                else Empty(R.drawable.ic_search, "No parts found", "Try a shorter word, or another filter.")
            }
            items(list, key = { it.id }) { p ->
                val have = s.db.stock(p.id)
                Panel(selected = isPicked("part/${p.id}"), onClick = { go("part/${p.id}") }) {
                    Item(p.name, p.details, leading = { IconTile(R.drawable.ic_inventory_2) }, end = { StockChip(have, p) }, chips = s.user.technicianId?.let { s.db.stockAt(p.id, it) }?.takeIf { it > 0 }?.let { n -> { Chip("$n with you", Tone.VIOLET, R.drawable.ic_engineering) } })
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
    var moving by remember { mutableStateOf(0) }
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
            if (p != null) item {
                val carriers = s.db.carriers(id).toList().sortedBy { (t, _) -> s.db.technicians[t]?.name ?: "" }
                if (s.can(Action.CHANGE_STOCK) || carriers.isNotEmpty()) Panel("Where it is") {
                    Fact("On the shelf", "${s.db.stockAt(id, null)}")
                    for ((t, n) in carriers) Fact(s.db.technicians[t]?.name ?: "?", "$n")
                    if (s.can(Action.CHANGE_STOCK)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilledTonalButton({ moving = 1 }, Modifier.weight(1f)) { Text("Give to technician") }
                        if (carriers.isNotEmpty()) OutlinedButton({ moving = -1 }, Modifier.weight(1f)) { Text("Take back") }
                    }
                }
            }
            val price = s.db.partPrices[id]
            if (price != null && s.can(Action.SEE_SALES)) item {
                Panel("Prices") {
                    Fact("Purchase price", price.costPaise?.let(::rupees) ?: "")
                    Fact("Selling price", price.salePaise?.let(::rupees) ?: "")
                    if (price.costPaise != null) Fact("Stock value", rupees(price.costPaise!! * s.db.stock(id)))
                    s.db.suppliers[price.supplierId]?.let { sup -> Item(sup.name, sup.phone, leading = { IconTile(R.drawable.ic_storefront, Tone.QUIET, 40.dp) }, end = { if (sup.phone.isNotBlank()) CallButton(sup.phone) }) }
                }
            }
            item { Heading("History") }
            if (history.isEmpty()) item { Hint("Nothing has gone in or out yet.") }
            items(history, key = { it.id }) { Panel { MovementItem(s, it, showPart = false) } }
        }
    }
    if (editing && p != null) PartDialog(s, p) { editing = false }
    if (changing != 0) StockDialog(s, id, changing) { changing = 0 }
    if (moving != 0) MoveDialog(s, id, moving) { moving = 0 }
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
    var cost by remember { mutableStateOf("") }
    var supplier by remember { mutableStateOf(s.db.suppliers[s.db.partPrices[partId]?.supplierId]) }
    val n = qty.toIntOrNull()?.takeIf { it > 0 }
    val costOk = cost.isBlank() || paise(cost) != null
    FormDialog(if (sign > 0) "Add stock" else "Remove stock", "Save", n != null && costOk && !s.busy, onClose, {
        s.save(AdjustStock(opId, s.user.username, nowIso(), partId, sign * n!!, reason, paise(cost), supplier?.id.takeIf { sign > 0 && cost.isNotBlank() }), onClose)
    }) {
        Field("Quantity", qty, { qty = it }, KeyboardType.Number)
        if (sign > 0) {
            Field("Purchase price of one (₹, optional)", cost, { cost = it }, KeyboardType.Decimal, error = "Enter an amount like 450".takeIf { !costOk })
            if (cost.isNotBlank() && s.db.suppliers.isNotEmpty()) Picker("Supplier", listOf<Supplier?>(null) + s.db.suppliers.values.sortedBy { it.name }, supplier, { it?.name ?: "Not chosen" }) { supplier = it }
        }
        Field("Reason (optional)", reason, { reason = it })
    }
}

/** Between the shelf and a technician's bag. */
@Composable
private fun MoveDialog(s: Session, partId: String, sign: Int, onClose: () -> Unit) {
    val opId = remember { newId() }
    val carriers = s.db.carriers(partId)
    val people = if (sign > 0) s.db.activeTechnicians() else s.db.technicians.values.filter { it.id in carriers }.sortedBy { it.name }
    var who by remember { mutableStateOf(people.singleOrNull()) }
    var qty by remember { mutableStateOf("") }
    val have = if (sign > 0) s.db.stockAt(partId, null) else carriers[who?.id] ?: 0
    val n = qty.toIntOrNull()
    val error = if (n == null || n < 1) "Enter a quantity" else if (n > have) "Only $have left" else null
    FormDialog(if (sign > 0) "Give to technician" else "Take back", "Save", who != null && error == null && !s.busy, onClose, {
        s.save(MoveStock(opId, s.user.username, nowIso(), partId, who!!.id, sign * n!!), onClose)
    }) {
        Picker("Technician", people, who, { it.name }) { who = it }
        Field("Quantity", qty, { qty = it }, KeyboardType.Number, error = error.takeIf { qty.isNotEmpty() })
    }
}

@Composable
private fun PartDialog(s: Session, part: Part?, onClose: () -> Unit) {
    val opId = remember { newId() }
    var name by remember { mutableStateOf(part?.name ?: "") }
    var details by remember { mutableStateOf(part?.details ?: "") }
    var qty by remember { mutableStateOf("0") }
    var low by remember { mutableStateOf("${part?.lowStockAt ?: 5}") }
    val price = s.db.partPrices[part?.id]
    var cost by remember { mutableStateOf(price?.costPaise?.let(::typed) ?: "") }
    var sale by remember { mutableStateOf(price?.salePaise?.let(::typed) ?: "") }
    var code by remember { mutableStateOf(price?.gstCode ?: "") }
    val pricesOk = listOf(cost, sale).all { it.isBlank() || paise(it) != null }
    val opening = if (part == null) qty.toIntOrNull() else 0
    val lowAt = low.toIntOrNull()
    FormDialog(if (part == null) "New part" else "Edit part", "Save", name.isNotBlank() && opening != null && lowAt != null && pricesOk && !s.busy, onClose, {
        s.save(SavePart(opId, s.user.username, nowIso(), Part(part?.id ?: opId, name, details.trim(), lowAt!!), opening!!,
            PartPrice("", paise(cost), paise(sale), price?.supplierId, code)), onClose)
    }) {
        Field("Name", name, { name = it })
        Field("Details (optional)", details, { details = it })
        if (part == null) Field("Quantity in stock now", qty, { qty = it }, KeyboardType.Number)
        Field("Warn when stock falls to", low, { low = it }, KeyboardType.Number)
        Field("Purchase price (₹, optional)", cost, { cost = it }, KeyboardType.Decimal)
        Field("Selling price (₹, optional)", sale, { sale = it }, KeyboardType.Decimal)
        if (s.db.shop.gstin.isNotBlank()) Field("HSN code (optional)", code, { code = it }, KeyboardType.Ascii)
        if (!pricesOk) Text("Enter an amount like 450", color = MaterialTheme.colorScheme.error)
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
