package com.pureflow.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pureflow.core.*
import java.time.LocalDate

private fun Db.lineText(l: InvoiceLine): String {
    val work = workTypes[l.workTypeId]?.name ?: "?"
    return if (l.partId == null) work else "${parts[l.partId]?.name ?: "?"} × ${l.qty}"
}

@Composable
fun InvoicesScreen(s: Session, go: (String) -> Unit) {
    val today = LocalDate.now()
    var from by rememberSaveable { mutableStateOf(today.withDayOfMonth(1)) }
    var to by rememberSaveable { mutableStateOf(today) }
    val list = remember(s.db, s.user, from, to) { s.db.invoicesBetween(from, to).filter { s.user.canSee(it) } }
    Page("Invoices", fab = {
        if (s.can(Action.INVOICE_ANYONE)) AddButton("New invoice") { go("invoice/new") }
    }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(bottom = 88.dp)) {
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    DateRange(from, to) { a, b -> from = a; to = b }
                    if (s.can(Action.SEE_SALES)) Row(verticalAlignment = Alignment.CenterVertically) {
                        Hint("Total sales", Modifier.weight(1f))
                        Text(rupees(list.salesPaise()), style = MaterialTheme.typography.headlineSmall)
                    }
                    if (list.isEmpty()) Hint("No invoices in these dates.")
                }
            }
            items(list, key = { it.id }) { i ->
                RecordRow(
                    s.db.customers[i.customerId]?.name ?: "Unknown customer",
                    "${if (s.sync.isPending(i.id)) "New invoice" else i.label}, ${day(i.date)}", rupees(i.totalPaise),
                    note = if (i.cancelledAt != null) "Cancelled" else if (s.sync.isPending(i.id)) "Waiting to sync" else null,
                    warn = i.cancelledAt != null,
                ) { go("invoice/${i.id}") }
            }
        }
    }
}

@Composable
fun InvoiceScreen(s: Session, id: String, go: (String) -> Unit, back: () -> Unit) {
    val i = s.db.invoices[id]?.takeIf { s.user.canSee(it) }
    var cancelling by remember { mutableStateOf(false) }
    val pending = s.sync.isPending(id)
    Page(if (i == null || pending) "Invoice" else i.label, back) { padding ->
        PageColumn(padding) {
            if (i == null) return@PageColumn Hint("This invoice is not available.")
            val c = s.db.customers[i.customerId]
            if (pending) Text("Waiting to sync. The invoice number is given once it is saved to GitHub.", color = MaterialTheme.colorScheme.primary)
            if (i.cancelledAt != null) Text("Cancelled ${time(i.cancelledAt!!)}: ${i.cancelReason}", color = MaterialTheme.colorScheme.error)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(c?.name ?: "Unknown customer", style = MaterialTheme.typography.titleLarge)
                    Hint(listOfNotNull(c?.phone, c?.address?.ifBlank { null }).joinToString("\n"))
                }
                if (c != null) CallButton(c.phone)
            }
            HorizontalDivider()
            for (l in i.lines) LineRow(s.db, l)
            TotalRow(i.totalPaise)
            HorizontalDivider()
            Fact("Date", day(i.date))
            Fact("Next service", day(i.nextServiceDate))
            Fact("Technician", s.db.technicians[i.technicianId]?.name ?: "?")
            Fact("Entered by", s.db.users[i.createdBy]?.name ?: i.createdBy)
            Fact("Notes", i.notes)
            i.requestId?.let { OutlinedButton({ go("request/$it") }) { Text("Open service request") } }
            if (s.can(Action.CANCEL_INVOICE) && i.cancelledAt == null && !pending) {
                OutlinedButton({ cancelling = true }, Modifier.fillMaxWidth(), enabled = !s.busy) { Text("Cancel invoice") }
            }
        }
    }
    if (cancelling) ReasonDialog("Cancel this invoice?", "Its parts go back to stock and its service request opens again.", "Cancel invoice", { cancelling = false }) {
        cancelling = false
        s.save(CancelInvoice(newId(), s.user.username, nowIso(), id, it)) {}
    }
}

@Composable
private fun LineRow(db: Db, l: InvoiceLine, onRemove: (() -> Unit)? = null) = Row(verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        Text(db.lineText(l))
        if (l.partId != null) Hint(db.workTypes[l.workTypeId]?.name ?: "")
    }
    Text(rupees(l.amountPaise))
    if (onRemove != null) IconButton(onRemove) { Icon(Icons.Default.Delete, "Remove ${db.lineText(l)}") }
}

@Composable
private fun TotalRow(paise: Long) = Row {
    Text("Total", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
    Text(rupees(paise), style = MaterialTheme.typography.titleMedium)
}

@Composable
fun NewInvoiceScreen(s: Session, fromRequest: String?, back: () -> Unit) {
    val opId = remember { newId() }
    val start = remember { fromRequest?.let { s.db.requests[it] } }
    val customer = remember { CustomerForm().apply { start?.let { phone = s.db.customers[it.customerId]?.phone ?: "" } } }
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

    Page("New invoice", back) { padding ->
        PageColumn(padding) {
            if (start == null) CustomerFields(customer, s.db) else {
                Text(known?.name ?: "Unknown customer", style = MaterialTheme.typography.titleLarge)
                Hint("${s.db.product(start)}\n${start.details}".trim())
            }
            if (start == null && open.isNotEmpty()) {
                Picker("Service request (optional)", listOf<ServiceRequest?>(null) + open, request, { r ->
                    if (r == null) "None" else "${s.db.product(r)}, ${day(r.requestDate)}"
                }) { r -> request = r; if (r?.technicianId != null) technician = s.db.technicians[r.technicianId] }
            }
            if (s.can(Action.INVOICE_ANYONE)) Picker("Technician", s.db.activeTechnicians(), technician, { it.name }) { technician = it }
            Heading("Items")
            lines.forEachIndexed { index, l -> LineRow(s.db, l) { lines.removeAt(index) } }
            if (lines.isNotEmpty()) TotalRow(lines.sumOf { it.amountPaise })
            OutlinedButton({ adding = true }, Modifier.fillMaxWidth()) { Text("Add item") }
            Heading("Dates")
            DateField("Invoice date", date) { date = it; next = it.plusMonths(6) }
            DateField("Next service", next) { next = it }
            Field("Notes (optional)", notes, { notes = it }, lines = 2)
            SaveButton("Save invoice", s, customer.complete(s.db) && technician != null && lines.isNotEmpty()) {
                s.save(
                    CreateInvoice(opId, s.user.username, nowIso(), known?.id, if (known == null) customer.new() else null,
                        request?.id, technician!!.id, date.toString(), next.toString(), lines.toList(), notes),
                    back,
                )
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
