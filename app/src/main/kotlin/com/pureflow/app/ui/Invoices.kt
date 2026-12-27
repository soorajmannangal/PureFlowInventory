package com.pureflow.app.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pureflow.app.R
import com.pureflow.core.*
import java.time.LocalDate

private fun Db.lineText(l: InvoiceLine): String {
    val work = workTypes[l.workTypeId]?.name ?: "?"
    return if (l.partId == null) work else "${parts[l.partId]?.name ?: "?"} × ${l.qty}"
}

private enum class Period(val label: String) { TODAY("Today"), MONTH("This month"), LAST_MONTH("Last month"), DATES("Choose dates") }

@Composable
fun InvoiceItem(s: Session, i: Invoice, title: String, onClick: (() -> Unit)? = null) {
    val pending = s.sync.isPending(i.id)
    Item(
        title, "${if (pending) "New invoice" else i.label}, ${day(i.date)}", leading = { IconTile(R.drawable.ic_receipt_long, if (i.cancelledAt != null) Tone.QUIET else Tone.WATER) },
        end = { Text(rupees(i.totalPaise), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) },
        chips = if (i.cancelledAt == null && !pending) null else ({
            if (i.cancelledAt != null) Chip("Cancelled", Tone.BAD, R.drawable.ic_cancel)
            if (pending) Chip("Waiting to sync", Tone.WARN, R.drawable.ic_sync)
        }),
        onClick = onClick,
    )
}

@Composable
fun InvoicesScreen(s: Session, go: (String) -> Unit, back: (() -> Unit)? = null) {
    val today = LocalDate.now()
    val month = today.withDayOfMonth(1)
    var period by rememberSaveable { mutableStateOf(Period.MONTH) }
    var from by rememberSaveable { mutableStateOf(month.minusMonths(2)) }
    var to by rememberSaveable { mutableStateOf(today) }
    var search by rememberSaveable { mutableStateOf("") }
    val (a, b) = when (period) {
        Period.TODAY -> today to today
        Period.MONTH -> month to today
        Period.LAST_MONTH -> month.minusMonths(1) to month.minusDays(1)
        Period.DATES -> from to to
    }
    val list = remember(s.db, s.user, a, b, search) {
        val q = search.trim()
        s.db.invoicesBetween(a, b).filter { i ->
            val c = s.db.customers[i.customerId]
            s.user.canSee(i) && (q.isEmpty() || i.label.contains(q, true) || c?.name?.contains(q, true) == true || c?.phone?.contains(q) == true)
        }
    }
    Page("Invoices", back, fab = {
        if (s.can(Action.INVOICE_ANYONE)) AddButton("New invoice") { go("invoice/new") }
    }) { padding ->
        PageList(padding) {
            item { SearchField("Search customer or number", search) { search = it } }
            item { Choices(Period.entries, period, { it.label }) { period = it } }
            if (period == Period.DATES) item { Panel { DateRange(from, to) { x, y -> from = x; to = y } } }
            if (s.can(Action.SEE_SALES)) item {
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Hint("Total sales")
                            Text(rupees(list.salesPaise()), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                        }
                        val count = list.count { it.cancelledAt == null }
                        Hint(if (count == 1) "1 invoice" else "$count invoices")
                    }
                }
            }
            if (list.isEmpty()) item { Empty(R.drawable.ic_receipt_long, "No invoices here", "Try other dates or a shorter search.") }
            items(list, key = { it.id }) { i ->
                Panel(onClick = { go("invoice/${i.id}") }) { InvoiceItem(s, i, s.db.customers[i.customerId]?.name ?: "Unknown customer") }
            }
        }
    }
}

private fun Context.shareInvoice(db: Db, i: Invoice) {
    val text = buildString {
        appendLine("${i.label}, ${day(i.date)}")
        appendLine(db.customers[i.customerId]?.name ?: "")
        appendLine()
        for (l in i.lines) appendLine("${db.lineText(l)}: ${rupees(l.amountPaise)}")
        appendLine("Total: ${rupees(i.totalPaise)}")
        appendLine()
        append("Next service: ${day(i.nextServiceDate)}")
    }
    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
}

@Composable
fun InvoiceScreen(s: Session, id: String, go: (String) -> Unit, back: () -> Unit) {
    val i = s.db.invoices[id]?.takeIf { s.user.canSee(it) }
    var cancelling by remember { mutableStateOf(false) }
    val pending = s.sync.isPending(id)
    val context = LocalContext.current
    Page(if (i == null || pending) "Invoice" else i.label, back, i?.let { day(it.date) }, actions = {
        if (i != null && !pending && i.cancelledAt == null) IconButton({ context.shareInvoice(s.db, i) }) { Ic(R.drawable.ic_share, label = "Share invoice") }
    }) { padding ->
        PageColumn(padding) {
            if (i == null) return@PageColumn Empty(R.drawable.ic_receipt_long, "Not available", "This invoice may belong to someone else.")
            if (pending) Panel { Item("Waiting to sync", "The invoice number is given once it is saved to GitHub.", leading = { IconTile(R.drawable.ic_sync, Tone.WARN) }) }
            if (i.cancelledAt != null) Panel { Item("Cancelled", "${i.cancelReason}\n${time(i.cancelledAt!!)}", leading = { IconTile(R.drawable.ic_cancel, Tone.BAD) }) }
            val c = s.db.customers[i.customerId]
            CustomerCard(c, if (c != null && s.can(Action.SEE_CUSTOMERS)) ({ go("customer/${c.id}") }) else null)
            Panel("Items") {
                for (l in i.lines) LineRow(s.db, l)
                HorizontalDivider()
                TotalRow(i.totalPaise)
            }
            Panel("Details") {
                Fact("Next service", day(i.nextServiceDate))
                Fact("Technician", s.db.technicians[i.technicianId]?.name ?: "?")
                Fact("Entered by", s.db.personName(i.createdBy, s.user))
                Fact("Notes", i.notes)
                i.requestId?.let { FilledTonalButton({ go("request/$it") }, Modifier.fillMaxWidth()) { Text("Open service request") } }
            }
            if (s.can(Action.CANCEL_INVOICE) && i.cancelledAt == null && !pending) {
                TextButton({ cancelling = true }, Modifier.align(Alignment.CenterHorizontally), enabled = !s.busy, colors = ButtonDefaults.textButtonColors(contentColor = Tone.BAD.strong())) {
                    Text("Cancel invoice")
                }
            }
        }
    }
    if (cancelling) ReasonDialog("Cancel this invoice?", "Its parts go back to stock and its service request opens again.", "Cancel invoice", { cancelling = false }) {
        cancelling = false
        s.save(CancelInvoice(newId(), s.user.username, nowIso(), id, it)) {}
    }
}

@Composable
private fun LineRow(db: Db, l: InvoiceLine, onRemove: (() -> Unit)? = null) = Item(
    db.lineText(l), if (l.partId != null) db.workTypes[l.workTypeId]?.name ?: "" else "",
    leading = { IconTile(if (l.partId != null) R.drawable.ic_inventory_2 else R.drawable.ic_handyman, Tone.QUIET, 36.dp) },
    end = {
        Text(rupees(l.amountPaise), style = MaterialTheme.typography.titleSmall)
        if (onRemove != null) IconButton(onRemove) { Ic(R.drawable.ic_delete, 20.dp, label = "Remove ${db.lineText(l)}") }
    },
)

@Composable
private fun TotalRow(paise: Long) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text("Total", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
    Text(rupees(paise), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
}

@Composable
fun NewInvoiceScreen(s: Session, fromRequest: String?, fromInquiry: String?, back: () -> Unit) {
    val opId = remember { newId() }
    val start = remember { fromRequest?.let { s.db.requests[it] } }
    val customer = remember {
        CustomerForm().apply {
            start?.let { phone = s.db.customers[it.customerId]?.phone ?: "" }
            s.db.inquiries[fromInquiry]?.let { q ->
                phone = q.phone; name = q.name
                address = listOf(q.address, q.place).filter(String::isNotBlank).joinToString(", ")
            }
        }
    }
    var request by remember { mutableStateOf(start) }
    var technician by remember {
        mutableStateOf(s.db.technicians[if (s.can(Action.INVOICE_ANYONE)) start?.technicianId else s.user.technicianId])
    }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var next by remember { mutableStateOf(LocalDate.now().plusMonths(6)) }
    var notes by remember { mutableStateOf("") }
    val lines = remember { mutableStateListOf<InvoiceLine>() }
    var adding by remember { mutableStateOf(false) }

    val known = customer.found(s.db)
    val open = s.db.requests.values.filter { it.customerId == known?.id && s.user.canInvoice(it) }.sortedByDescending { it.requestDate }
    // A request picked for one customer must not stay on an invoice for another.
    if (request != null && request!!.customerId != known?.id) request = null

    val missing = customer.missing(s.db) ?: if (technician == null) "Choose the technician" else if (lines.isEmpty()) "Add at least one item" else null

    Page("New invoice", back, bottom = {
        SaveButton("Save invoice", s, missing) {
            s.save(
                CreateInvoice(opId, s.user.username, nowIso(), known?.id, if (known == null) customer.new() else null,
                    request?.id, technician!!.id, date.toString(), next.toString(), lines.toList(), notes),
                back,
            )
        }
    }) { padding ->
        PageColumn(padding) {
            if (start == null) CustomerPanel(customer, s.db) else Panel {
                Item(known?.name ?: "Unknown customer", "${s.db.product(start)}\n${start.details}".trim(), leading = { Avatar(known?.name ?: "?") })
            }
            if (s.can(Action.INVOICE_ANYONE) || (start == null && open.isNotEmpty())) Panel("Work done by") {
                if (start == null && open.isNotEmpty()) {
                    Picker("Service request (optional)", listOf<ServiceRequest?>(null) + open, request, { r ->
                        if (r == null) "None" else "${s.db.product(r)}, ${day(r.requestDate)}"
                    }) { r -> request = r; if (r?.technicianId != null) technician = s.db.technicians[r.technicianId] }
                }
                if (s.can(Action.INVOICE_ANYONE)) Picker("Technician", s.db.activeTechnicians(), technician, { it.name }) { technician = it }
            }
            Panel("Items") {
                lines.forEachIndexed { index, l -> LineRow(s.db, l) { lines.removeAt(index) } }
                if (lines.isNotEmpty()) {
                    HorizontalDivider()
                    TotalRow(lines.sumOf { it.amountPaise })
                }
                FilledTonalButton({ adding = true }, Modifier.fillMaxWidth()) { Text("Add item") }
            }
            Panel("Dates and notes") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DateField("Invoice date", date, Modifier.weight(1f)) { date = it; next = it.plusMonths(6) }
                    DateField("Next service", next, Modifier.weight(1f)) { next = it }
                }
                Field("Notes (optional)", notes, { notes = it }, lines = 2)
            }
        }
    }
    if (adding) LineDialog(s.db, lines, { adding = false }) { lines += it; adding = false }
}

@Composable
private fun LineDialog(db: Db, existing: List<InvoiceLine>, onClose: () -> Unit, onAdd: (InvoiceLine) -> Unit) {
    var part by remember { mutableStateOf<Part?>(null) }
    var work by remember { mutableStateOf<WorkType?>(null) }
    var qty by remember { mutableStateOf("1") }
    var amount by remember { mutableStateOf("") }
    fun left(p: Part) = db.stock(p.id) - existing.filter { it.partId == p.id }.sumOf { it.qty }
    val number = qty.toIntOrNull()
    val qtyError = part?.let { p -> if (number == null || number < 1) "Enter a quantity" else if (number > left(p)) "Only ${left(p)} left" else null }
    val money = paise(amount)
    FormDialog("Add item", "Add", work != null && money != null && qtyError == null, onClose, {
        onAdd(InvoiceLine(work!!.id, part?.id, if (part == null) 0 else number!!, money!!))
    }) {
        Picker("Work type", db.workTypes.values.sortedBy { it.name }, work, { it.name }) { work = it }
        Picker("Part", listOf<Part?>(null) + db.parts.values.filter { left(it) > 0 }.sortedBy { it.name }, part, {
            if (it == null) "No part" else "${it.name} (${left(it)} left)"
        }) { part = it }
        if (part != null) Field("Quantity", qty, { qty = it }, KeyboardType.Number, error = qtyError)
        Field("Amount for this item (₹)", amount, { amount = it }, KeyboardType.Decimal, error = if (amount.isNotEmpty() && money == null) "Enter an amount like 450" else null)
    }
}
