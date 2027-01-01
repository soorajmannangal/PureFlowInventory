package com.pureflow.app.ui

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
import java.math.BigDecimal
import java.time.LocalDate

/** An amount as someone would type it. */
fun typed(paise: Long): String = BigDecimal.valueOf(paise, 2).let { if (paise % 100 == 0L) it.setScale(0) else it }.toPlainString()

/** Money received while an invoice is made. The full amount is filled in, and follows the total until it is changed. */
class PayForm {
    var method by mutableStateOf<PayMethod?>(null)
    var text by mutableStateOf<String?>(null)
    fun paise(total: Long): Long = if (method == null) 0 else text?.let { paise(it) } ?: total
    fun missing(total: Long): String? {
        if (method == null) return null
        val amount = text?.let { paise(it) ?: return "Check the amount received" } ?: total
        return if (amount > total) "The payment is more than the invoice" else null
    }
}

@Composable
fun PayPanel(form: PayForm, total: Long) = Panel("Payment received now") {
    Choices(listOf<PayMethod?>(null) + PayMethod.entries, form.method, { it?.label ?: "Not paid yet" }) { form.method = it }
    if (form.method != null) {
        Field("Amount received (₹)", form.text ?: typed(total), { form.text = it }, KeyboardType.Decimal)
        val left = total - form.paise(total)
        if (left > 0) Hint("Still to pay: ${rupees(left)}")
    }
}

@Composable
fun DueChip(paise: Long) = Chip("${rupees(paise)} to pay", Tone.WARN, R.drawable.ic_currency_rupee)

@Composable
fun InvoicePayments(s: Session, i: Invoice, pending: Boolean) {
    val context = LocalContext.current
    var paying by remember { mutableStateOf(false) }
    var cancelling by remember { mutableStateOf<Payment?>(null) }
    val due = s.db.duePaise(i)
    val c = s.db.customers[i.customerId]
    Panel("Payment") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Hint(if (due > 0) "Still to pay" else "Received")
                Text(rupees(if (due > 0) due else s.db.paidPaise(i)), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            }
            if (i.cancelledAt == null) if (due > 0) Chip("Not fully paid", Tone.WARN, R.drawable.ic_schedule) else Chip("Paid", Tone.GOOD, R.drawable.ic_check_circle)
        }
        for (p in s.db.paymentsOf(i.id)) PaymentItem(s, p, showCustomer = false, onCancel = if (s.can(Action.CANCEL_PAYMENT) && p.cancelledAt == null) ({ cancelling = p }) else null)
        if (due > 0) {
            Button({ paying = true }, Modifier.fillMaxWidth(), enabled = !s.busy) { Text("Record payment") }
            if (c != null && !pending) OutlinedButton({ context.whatsApp(c.phone, s.db.paymentText(i)) }, Modifier.fillMaxWidth()) { Ic(R.drawable.ic_chat, 18.dp); Spacer(Modifier.width(8.dp)); Text("Ask for payment on WhatsApp") }
        }
    }
    if (paying) PaymentDialog(s, i) { paying = false }
    cancelling?.let { p ->
        ReasonDialog("Cancel this payment?", "${rupees(p.amountPaise)} counts as not paid again.", "Cancel payment", { cancelling = null }) {
            cancelling = null
            s.save(CancelPayment(newId(), s.user.username, nowIso(), p.id, it)) {}
        }
    }
}

@Composable
private fun PaymentDialog(s: Session, i: Invoice, onClose: () -> Unit) {
    val opId = remember { newId() }
    val due = s.db.duePaise(i)
    var amount by remember { mutableStateOf(typed(due)) }
    var method by remember { mutableStateOf(PayMethod.CASH) }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var note by remember { mutableStateOf("") }
    var taker by remember { mutableStateOf<Technician?>(null) }
    val money = paise(amount)
    val error = if (money == null || money == 0L) "Enter an amount like 450" else if (money > due) "Only ${rupees(due)} is still to be paid" else null
    FormDialog("Record payment", "Save", error == null && !s.busy, onClose, {
        s.save(RecordPayment(opId, s.user.username, nowIso(), i.id, money!!, method, date.toString(), note, taker?.id), onClose)
    }) {
        Field("Amount received (₹)", amount, { amount = it }, KeyboardType.Decimal, error = error)
        Choices(PayMethod.entries, method, { it.label }) { method = it }
        DateField("Received on", date, Modifier.fillMaxWidth()) { date = it }
        if (s.can(Action.INVOICE_ANYONE)) Picker("Taken by", listOf<Technician?>(null) + s.db.activeTechnicians(), taker, { it?.name ?: "Office" }) { taker = it }
        Field("Note (optional)", note, { note = it })
    }
}

@Composable
private fun PaymentItem(s: Session, p: Payment, showCustomer: Boolean, onCancel: (() -> Unit)? = null, onClick: (() -> Unit)? = null) {
    val invoice = s.db.invoices[p.invoiceId]
    val who = s.db.technicians[p.technicianId]?.name ?: s.db.personName(p.createdBy, s.user)
    Item(
        if (showCustomer) s.db.customers[p.customerId]?.name ?: "Unknown customer" else "${p.method.label}, ${day(p.date)}",
        listOf(if (showCustomer) "${invoice?.label ?: "?"}, ${p.method.label}, ${day(p.date)}" else "", "Taken by $who", p.note, p.cancelReason ?: "").filter(String::isNotBlank).joinToString("\n"),
        leading = { IconTile(R.drawable.ic_currency_rupee, if (p.cancelledAt != null) Tone.QUIET else Tone.GOOD, 40.dp) },
        end = {
            Text(rupees(p.amountPaise), style = MaterialTheme.typography.titleSmall)
            if (onCancel != null) IconButton(onCancel) { Ic(R.drawable.ic_delete, 20.dp, label = "Cancel payment") }
        },
        chips = if (p.cancelledAt == null) null else ({ Chip("Cancelled", Tone.BAD, R.drawable.ic_cancel) }), onClick = onClick,
    )
}

private enum class MoneyTab(val label: String) { DUE("To collect"), RECEIVED("Received"), CASH("Cash with technicians") }

@Composable
fun PaymentsScreen(s: Session, go: (String) -> Unit, back: (() -> Unit)?) {
    val today = LocalDate.now()
    val context = LocalContext.current
    val office = s.can(Action.TAKE_CASH)
    var tab by rememberSaveable { mutableStateOf(MoneyTab.DUE) }
    var from by rememberSaveable { mutableStateOf(today.withDayOfMonth(1)) }
    var to by rememberSaveable { mutableStateOf(today) }
    var handing by remember { mutableStateOf<String?>(null) }
    val unpaid = remember(s.db, s.user) { s.db.unpaid().filter { s.user.canSee(it) } }
    val received = remember(s.db, s.user, from, to) { s.db.received(from, to).filter { s.user.canSee(it, s.db) } }
    val cash = remember(s.db, s.user) { s.db.cashWithTechnicians().filterKeys { office || it == s.user.technicianId } }
    Page("Payments", back) { padding ->
        PageList(padding) {
            item { Choices(MoneyTab.entries, tab, { if (it == MoneyTab.CASH && !office) "Cash with you" else it.label }) { tab = it } }
            when (tab) {
                MoneyTab.DUE -> {
                    item { Panel { Hint("Still to collect"); Text(rupees(unpaid.sumOf(s.db::duePaise)), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold) } }
                    if (unpaid.isEmpty()) item { Empty(R.drawable.ic_task_alt, "Everything is paid", "Invoices that are not fully paid show up here.") }
                    items(unpaid, key = { it.id }) { i ->
                        val c = s.db.customers[i.customerId]
                        Panel(selected = isPicked("invoice/${i.id}"), onClick = { go("invoice/${i.id}") }) {
                            Item(c?.name ?: "Unknown customer", "${i.label}, ${day(i.date)}", leading = { Avatar(c?.name ?: "?") }, end = { if (c != null) CallButton(c.phone) }, chips = {
                                DueChip(s.db.duePaise(i)); Chip(ago(i.date), Tone.QUIET, R.drawable.ic_calendar_month)
                            })
                            if (c != null) OutlinedButton({ context.whatsApp(c.phone, s.db.paymentText(i)) }, Modifier.fillMaxWidth()) { Text("Ask for payment on WhatsApp") }
                        }
                    }
                }
                MoneyTab.RECEIVED -> {
                    item { Panel { DateRange(from, to) { a, b -> from = a; to = b } } }
                    item {
                        Panel {
                            Hint("Received"); Text(rupees(received.sumOf { it.amountPaise }), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                            for (m in PayMethod.entries) received.filter { it.method == m }.sumOf { it.amountPaise }.let { if (it > 0) Fact(m.label, rupees(it)) }
                        }
                    }
                    items(received, key = { it.id }) { p -> Panel(selected = isPicked("invoice/${p.invoiceId}"), onClick = { go("invoice/${p.invoiceId}") }) { PaymentItem(s, p, showCustomer = true) } }
                }
                MoneyTab.CASH -> {
                    if (cash.isEmpty()) item { Empty(R.drawable.ic_currency_rupee, "No cash to hand over", "Cash that technicians take from customers shows up here.") }
                    items(cash.entries.sortedByDescending { it.value }, key = { it.key }) { (id, paise) ->
                        Panel {
                            Item(s.db.technicians[id]?.name ?: "?", "", leading = { Avatar(s.db.technicians[id]?.name ?: "?", 44.dp, s.db.technicianPhoto(id)) }, end = { Text(rupees(paise), style = MaterialTheme.typography.titleMedium) })
                            if (office && paise > 0) FilledTonalButton({ handing = id }, Modifier.fillMaxWidth()) { Text("Cash received from them") }
                        }
                    }
                    val given = s.db.handovers.values.filter { office || it.technicianId == s.user.technicianId }.sortedByDescending { it.at }.take(30)
                    if (given.isNotEmpty()) item { Heading("Handed over") }
                    items(given, key = { it.id }) { h ->
                        Panel { Item(s.db.technicians[h.technicianId]?.name ?: "?", "Given to ${s.db.personName(h.by, s.user)}, ${time(h.at)}", leading = { IconTile(R.drawable.ic_check_circle, Tone.GOOD, 40.dp) }, end = { Text(rupees(h.amountPaise)) }) }
                    }
                }
            }
        }
    }
    handing?.let { id -> HandoverDialog(s, id, cash[id] ?: 0) { handing = null } }
}

@Composable
private fun HandoverDialog(s: Session, technicianId: String, have: Long, onClose: () -> Unit) {
    val opId = remember { newId() }
    var amount by remember { mutableStateOf(typed(have)) }
    val money = paise(amount)
    val error = if (money == null || money == 0L) "Enter an amount like 450" else if (money > have) "They have ${rupees(have)}" else null
    FormDialog("Cash from ${s.db.technicians[technicianId]?.name ?: "?"}", "Save", error == null && !s.busy, onClose, {
        s.save(HandOverCash(opId, s.user.username, nowIso(), technicianId, money!!), onClose)
    }) { Field("Amount received (₹)", amount, { amount = it }, KeyboardType.Decimal, error = error) }
}
