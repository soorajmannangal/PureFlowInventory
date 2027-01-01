package com.pureflow.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pureflow.app.R
import com.pureflow.core.*
import java.time.LocalDate

fun Db.nameOf(p: Purifier) = "${brands[p.brandId]?.name ?: "?"} ${models[p.modelId]?.name ?: "?"}"
/** With its place, to tell two of the same model apart. */
fun Db.labelOf(p: Purifier) = nameOf(p) + if (p.place.isBlank()) "" else " (${p.place})"

@Composable
fun EditCustomerDialog(s: Session, c: Customer, onClose: () -> Unit) {
    val opId = remember { newId() }
    var name by remember { mutableStateOf(c.name) }
    var phone by remember { mutableStateOf(c.phone) }
    var address by remember { mutableStateOf(c.address) }
    var email by remember { mutableStateOf(c.email) }
    FormDialog("Edit customer", "Save", name.isNotBlank() && phoneKey(phone).length >= 6 && !s.busy, onClose, {
        s.save(SaveCustomer(opId, s.user.username, nowIso(), Customer(c.id, name, phone, address, email)), onClose)
    }) {
        Field("Name", name, { name = it })
        Field("Mobile number", phone, { phone = it }, KeyboardType.Phone)
        Field("Address", address, { address = it }, lines = 2)
        Field("Email (optional)", email, { email = it }, KeyboardType.Email)
    }
}

@Composable
private fun AmcChip(db: Db, p: Purifier) {
    val amc = db.amcFor(p.id, LocalDate.now()) ?: return
    Chip("AMC until ${day(amc.to)}", Tone.GOOD, R.drawable.ic_verified_user)
}

@Composable
private fun WarrantyChip(p: Purifier) {
    val until = p.warrantyUntil ?: return
    if (daysFromToday(until) >= 0) Chip("Warranty until ${day(until)}", Tone.VIOLET, R.drawable.ic_shield) else Chip("Warranty ended", Tone.QUIET, R.drawable.ic_shield)
}

@Composable
fun PurifierItem(s: Session, p: Purifier, onClick: () -> Unit) = Item(
    s.db.labelOf(p), if (p.serial.isBlank()) "" else "Serial ${p.serial}", leading = { IconTile(R.drawable.ic_water_drop, if (p.active) Tone.WATER else Tone.QUIET) }, end = { Chevron() },
    chips = { if (!p.active) Chip("Not in use", Tone.QUIET, R.drawable.ic_block) else { AmcChip(s.db, p); WarrantyChip(p) } }, onClick = onClick,
)

@Composable
fun PurifiersPanel(s: Session, customerId: String, go: (String) -> Unit) {
    var adding by remember { mutableStateOf(false) }
    val list = remember(s.db, customerId) { s.db.purifiersOf(customerId) }
    Panel("Purifiers") {
        if (list.isEmpty()) Hint("Add their purifiers, so each one gets its own service reminder and history.")
        for (p in list) PurifierItem(s, p) { go("purifier/${p.id}") }
        FilledTonalButton({ adding = true }, Modifier.fillMaxWidth()) { Text("Add purifier") }
    }
    if (adding) PurifierDialog(s, customerId, null) { adding = false }
}

/** An on/off date, for dates that may be unknown. */
@Composable
private fun OptionalDate(label: String, date: LocalDate?, suggest: LocalDate, onChange: (LocalDate?) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f)); Switch(date != null, { onChange(if (it) suggest else null) })
    }
    if (date != null) DateField(label, date, Modifier.fillMaxWidth(), onPick = onChange)
}

@Composable
private fun PurifierDialog(s: Session, customerId: String, before: Purifier?, onClose: () -> Unit) {
    val opId = remember { newId() }
    val db = s.db
    var brand by remember { mutableStateOf(db.brands[before?.brandId]) }
    var model by remember { mutableStateOf(db.models[before?.modelId]) }
    var serial by remember { mutableStateOf(before?.serial ?: "") }
    var place by remember { mutableStateOf(before?.place ?: "") }
    var installed by remember { mutableStateOf(before?.installedOn?.let(LocalDate::parse)) }
    var warranty by remember { mutableStateOf(before?.warrantyUntil?.let(LocalDate::parse)) }
    var notes by remember { mutableStateOf(before?.notes ?: "") }
    var active by remember { mutableStateOf(before?.active ?: true) }
    FormDialog(if (before == null) "New purifier" else "Edit purifier", "Save", brand != null && model != null && !s.busy, onClose, {
        s.save(SavePurifier(opId, s.user.username, nowIso(), Purifier(
            before?.id ?: opId, customerId, brand!!.id, model!!.id, serial, place, installed?.toString(), warranty?.toString(), notes, active, s.user.username, nowIso(),
        )), onClose)
    }) {
        Picker("Brand", db.brands.values.sortedBy { it.name }, brand, { it.name }) { brand = it; model = null }
        Picker("Model", db.models.values.filter { it.brandId == brand?.id }.sortedBy { it.name }, model, { it.name }, brand != null) { model = it }
        Field("Serial number (optional)", serial, { serial = it })
        Field("Where it stands (optional)", place, { place = it })
        OptionalDate("Installed on", installed, LocalDate.now()) { installed = it }
        OptionalDate("Warranty until", warranty, (installed ?: LocalDate.now()).plusYears(1)) { warranty = it }
        Field("Notes (optional)", notes, { notes = it })
        if (before != null) Row(verticalAlignment = Alignment.CenterVertically) { Text("Still in use", Modifier.weight(1f)); Switch(active, { active = it }) }
    }
}

@Composable
fun PurifierScreen(s: Session, id: String, go: (String) -> Unit, back: () -> Unit) {
    val p = s.db.purifiers[id]?.takeIf { s.user.canSee(it, s.db) }
    var editing by remember { mutableStateOf(false) }
    val today = LocalDate.now()
    Page(if (p == null) "Purifier" else s.db.nameOf(p), back, p?.let { s.db.customers[it.customerId]?.name }, actions = {
        if (p != null) IconButton({ editing = true }) { Ic(R.drawable.ic_edit, label = "Edit purifier") }
    }) { padding ->
        if (p == null) return@Page PageColumn(padding) { Empty(R.drawable.ic_water_drop, "Not available", "This purifier was not found.") }
        val history = remember(s.db, id) { s.db.historyOf(p).filter { s.user.canSee(it) || s.can(Action.SEE_CUSTOMERS) || s.user.canSee(p, s.db) } }
        val due = remember(s.db, id) { s.db.nextServices().firstOrNull { it.purifier?.id == id } }
        PageColumn(padding) {
            Panel("Details") {
                if (!p.active) Chip("Not in use", Tone.QUIET, R.drawable.ic_block)
                Fact("Serial", p.serial)
                Fact("Place", p.place)
                Fact("Installed", p.installedOn?.let(::day) ?: "")
                Fact("Warranty", p.warrantyUntil?.let { (if (daysFromToday(it) >= 0) "Until " else "Ended ") + day(it) } ?: "")
                Fact("Next service", due?.let { day(it.date.toString()) } ?: "Not planned")
                Fact("Notes", p.notes)
            }
            Panel("AMC") {
                val all = s.db.amcs.values.filter { it.purifierId == id && s.db.isValid(it) }.sortedByDescending { it.from }
                if (all.isEmpty()) Hint("No maintenance contract.")
                for (a in all) AmcItem(s, a, today, showCustomer = false) { if (s.can(Action.INVOICE_ANYONE)) go("invoice/${a.invoiceId}") }
                if (p.active && s.can(Action.INVOICE_ANYONE)) FilledTonalButton({ go("amc/new?purifier=$id") }, Modifier.fillMaxWidth()) { Text(if (all.isEmpty()) "Sell an AMC" else "Renew AMC") }
            }
            Panel("Parts and visits") {
                if (history.isEmpty()) Hint("No visits yet.")
                for (i in history) Item(
                    day(i.date), i.lines.joinToString("\n") { l -> l.partId?.let { "${s.db.parts[it]?.name ?: "?"} × ${l.qty}" } ?: s.db.workTypes[l.workTypeId]?.name ?: "?" },
                    leading = { IconTile(R.drawable.ic_build, Tone.QUIET, 36.dp) }, end = { if (s.user.canSee(i)) Chevron() },
                    onClick = if (s.user.canSee(i)) ({ go("invoice/${i.id}") }) else null,
                )
            }
        }
    }
    if (editing && p != null) PurifierDialog(s, p.customerId, p) { editing = false }
}

@Composable
fun AmcItem(s: Session, a: Amc, today: LocalDate, showCustomer: Boolean = true, onClick: () -> Unit) {
    val c = s.db.customers[a.customerId]
    val purifier = s.db.purifiers[a.purifierId]?.let(s.db::labelOf) ?: "?"
    val done = s.db.visitsDone(a)
    Item(
        if (showCustomer) c?.name ?: "Unknown customer" else "${day(a.from)} to ${day(a.to)}", if (showCustomer) "$purifier\n${day(a.from)} to ${day(a.to)}" else "",
        leading = { if (showCustomer) Avatar(c?.name ?: "?") else IconTile(R.drawable.ic_verified_user, Tone.GOOD) },
        chips = {
            val left = daysFromToday(a.to)
            when {
                left < 0 -> Chip("Ended", Tone.QUIET, R.drawable.ic_history)
                LocalDate.parse(a.from) > today -> Chip("Not started", Tone.QUIET, R.drawable.ic_schedule)
                left <= 30 -> Chip(if (left == 0L) "Ends today" else "Ends in $left days", Tone.WARN, R.drawable.ic_schedule)
                else -> Chip("Active", Tone.GOOD, R.drawable.ic_check_circle)
            }
            Chip("$done of ${a.visits} visits done", if (done > a.visits) Tone.BAD else Tone.WATER, R.drawable.ic_build)
            if (a.partsIncluded) Chip("Parts included", Tone.VIOLET, R.drawable.ic_inventory_2)
        },
        onClick = onClick,
    )
}

private enum class AmcFilter(val label: String) { ACTIVE("Active"), RENEW("To renew"), ALL("All") }

@Composable
fun AmcsScreen(s: Session, go: (String) -> Unit, back: (() -> Unit)?) {
    if (!s.can(Action.SEE_CUSTOMERS)) return Page("AMC contracts", back) { padding -> PageColumn(padding) { Hint("Only owners and accountants can see this page.") } }
    val today = LocalDate.now()
    val context = LocalContext.current
    var filter by rememberSaveable { mutableStateOf(AmcFilter.ACTIVE) }
    val valid = remember(s.db) { s.db.amcs.values.filter(s.db::isValid) }
    val lists = remember(valid, today) {
        mapOf(AmcFilter.ACTIVE to valid.filter { it.covers(today) }.sortedBy { it.to }, AmcFilter.RENEW to s.db.amcsToRenew(today), AmcFilter.ALL to valid.sortedByDescending { it.from })
    }
    Page("AMC contracts", back, "Sell one from the customer's purifier") { padding ->
        PageList(padding) {
            item { Choices(AmcFilter.entries, filter, { "${it.label} (${lists.getValue(it).size})" }) { filter = it } }
            val list = lists.getValue(filter)
            if (list.isEmpty()) item { Empty(R.drawable.ic_verified_user, "No contracts here", "Open a customer, then their purifier, to sell an AMC.") }
            items(list, key = { it.id }) { a ->
                Panel(selected = isPicked("purifier/${a.purifierId}")) {
                    AmcItem(s, a, today) { go("purifier/${a.purifierId}") }
                    val c = s.db.customers[a.customerId]
                    if (filter == AmcFilter.RENEW && c != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ context.whatsApp(c.phone, s.db.renewalText(a)) }, Modifier.weight(1f)) { Text("WhatsApp") }
                        FilledTonalButton({ go("amc/new?purifier=${a.purifierId}") }, Modifier.weight(1f)) { Text("Renew AMC") }
                    }
                }
            }
        }
    }
}

@Composable
fun NewAmcScreen(s: Session, purifierId: String?, go: (String) -> Unit, back: () -> Unit) {
    val opId = remember { newId() }
    val p = s.db.purifiers[purifierId]
    if (p == null || !s.can(Action.INVOICE_ANYONE)) return Page("New AMC", back) { padding -> PageColumn(padding) { Hint("Open a customer's purifier first.") } }
    val today = LocalDate.now()
    val start = remember { s.db.amcs.values.filter { it.purifierId == p.id && s.db.isValid(it) }.maxOfOrNull { LocalDate.parse(it.to).plusDays(1) }?.takeIf { it > today } ?: today }
    var from by remember { mutableStateOf(start) }
    var to by remember { mutableStateOf(start.plusYears(1).minusDays(1)) }
    var visits by remember { mutableStateOf("3") }
    var first by remember { mutableStateOf(start.plusMonths(4)) }
    var parts by remember { mutableStateOf(false) }
    var price by remember { mutableStateOf("") }
    var technician by remember { mutableStateOf<Technician?>(null) }
    val pay = remember { PayForm() }
    val n = visits.toIntOrNull()?.takeIf { it in 1..52 }
    val money = paise(price)
    val missing = if (n == null) "Enter how many visits are included" else if (money == null) "Enter the price" else if (technician == null) "Choose the technician" else pay.missing(money)
    Page("New AMC", back, s.db.labelOf(p), bottom = {
        SaveButton("Save AMC and invoice", s, missing) {
            s.save(CreateAmc(opId, s.user.username, nowIso(), p.id, technician!!.id, today.toString(), from.toString(), to.toString(), n!!, parts, first.toString(), money!!, pay.paise(money), pay.method ?: PayMethod.CASH), back)
        }
    }) { padding ->
        PageColumn(padding, wide = true) {
            Sides({ Panel("Contract") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DateField("From", from, Modifier.weight(1f)) { from = it; to = it.plusYears(1).minusDays(1); first = it.plusMonths(12L / ((n ?: 3).coerceAtMost(12))) }
                    DateField("To", to, Modifier.weight(1f)) { to = it }
                }
                Field("Visits included", visits, { text -> visits = text; text.toIntOrNull()?.takeIf { it in 1..12 }?.let { first = from.plusMonths(12L / it).coerceAtMost(to) } }, KeyboardType.Number)
                DateField("First visit", first, Modifier.fillMaxWidth()) { first = it }
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Parts are included", Modifier.weight(1f)); Switch(parts, { parts = it }) }
                Picker("Technician", s.db.activeTechnicians(), technician, { it.name }) { technician = it }
            } }, { Panel("Price") { Field("Price (₹)", price, { price = it }, KeyboardType.Decimal) }
            PayPanel(pay, money ?: 0) })
        }
    }
}
