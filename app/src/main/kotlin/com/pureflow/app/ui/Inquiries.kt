package com.pureflow.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pureflow.app.R
import com.pureflow.core.*
import java.time.LocalDate

@Composable
private fun NotAllowed(back: (() -> Unit)?) = Page("Sale inquiries", back) { padding -> PageColumn(padding) { Hint("Only owners and accountants can see sale inquiries.") } }

@Composable
private fun InquiryChips(s: Session, q: Inquiry) {
    when (q.status) {
        InquiryStatus.OPEN -> {
            val days = q.followUpDate?.let(::daysFromToday)
            when {
                days == null -> Chip("Open", Tone.WATER, R.drawable.ic_schedule)
                days < 0 -> Chip("Call was due ${day(q.followUpDate!!)}", Tone.BAD, R.drawable.ic_warning)
                days == 0L -> Chip("Call today", Tone.WARN, R.drawable.ic_call)
                else -> Chip("Call on ${day(q.followUpDate!!)}", Tone.WATER, R.drawable.ic_calendar_month)
            }
        }
        InquiryStatus.SOLD -> Chip("Sold", Tone.GOOD, R.drawable.ic_check_circle)
        InquiryStatus.LOST -> Chip("Not sold", Tone.QUIET, R.drawable.ic_cancel)
    }
    if (s.sync.isPending(q.id)) Chip("Waiting to sync", Tone.WARN, R.drawable.ic_sync)
}

@Composable
fun InquiryItem(s: Session, q: Inquiry, onClick: (() -> Unit)?) = Item(
    q.name, listOf(q.place, q.interest).filter(String::isNotBlank).joinToString("\n"), leading = { Avatar(q.name) },
    end = { CallButton(q.phone) }, chips = { InquiryChips(s, q) }, onClick = onClick,
)

@Composable
fun InquiriesScreen(s: Session, go: (String) -> Unit, back: (() -> Unit)?) {
    if (!s.can(Action.MANAGE_INQUIRIES)) return NotAllowed(back)
    var status by rememberSaveable { mutableStateOf(InquiryStatus.OPEN) }
    var search by rememberSaveable { mutableStateOf("") }
    val list = remember(s.db, status, search) {
        val text = search.trim()
        val shown = s.db.inquiries.values.filter { q ->
            q.status == status && listOf(q.name, q.phone, q.place, q.address, q.interest).any { it.contains(text, true) }
        }
        // Open inquiries by who to call first; closed ones by newest.
        if (status == InquiryStatus.OPEN) shown.sortedWith(compareBy({ it.followUpDate ?: "9999" }, { it.id })) else shown.sortedByDescending { it.closedAt }
    }
    Page("Sale inquiries", back, "People who want to buy a purifier", fab = { AddButton("New inquiry") { go("inquiry/new") } }) { padding ->
        PageList(padding) {
            item { SearchField("Search name, number or place", search) { search = it } }
            item { Choices(InquiryStatus.entries, status, { x -> "${x.label} (${s.db.inquiries.values.count { it.status == x }})" }) { status = it } }
            if (list.isEmpty()) item {
                if (search.isBlank()) Empty(R.drawable.ic_storefront, "No inquiries here", "Add one when a customer calls about buying a purifier.")
                else Empty(R.drawable.ic_search, "Nothing found", "Try a shorter word, or another filter.")
            }
            items(list, key = { it.id }) { q -> Panel(selected = isPicked("inquiry/${q.id}"), onClick = { go("inquiry/${q.id}") }) { InquiryItem(s, q, null) } }
        }
    }
}

@Composable
fun InquiryScreen(s: Session, id: String, go: (String) -> Unit, back: () -> Unit) {
    if (!s.can(Action.MANAGE_INQUIRIES)) return NotAllowed(back)
    val q = s.db.inquiries[id]
    var losing by remember { mutableStateOf(false) }
    fun close(status: InquiryStatus, reason: String = "") = s.save(SetInquiryStatus(newId(), s.user.username, nowIso(), id, status, reason)) {}
    val bottom: (@Composable ColumnScope.() -> Unit)? = when (q?.status) {
        InquiryStatus.OPEN -> ({ SaveButton("Mark as sold", s) { close(InquiryStatus.SOLD) } })
        InquiryStatus.SOLD -> ({ SaveButton("Create invoice", s) { go("invoice/new?inquiry=$id") } })
        else -> null
    }
    Page("Sale inquiry", back, q?.let { "Entered ${time(it.createdAt)}" }, actions = {
        if (q?.status == InquiryStatus.OPEN) IconButton({ go("inquiry/$id/edit") }) { Ic(R.drawable.ic_edit, label = "Edit inquiry") }
    }, bottom = bottom) { padding ->
        PageColumn(padding) {
            if (q == null) return@PageColumn Empty(R.drawable.ic_storefront, "Not available", "This inquiry was not found.")
            Panel {
                Item(q.name, q.phone, leading = { Avatar(q.name, 52.dp) }, chips = { InquiryChips(s, q) })
                ContactRow(q.phone, listOf(q.address, q.place).filter(String::isNotBlank).joinToString(", "))
            }
            Panel("Details") {
                Fact("Place", q.place)
                Fact("Address", q.address)
                Fact("Interested in", q.interest)
                Fact("Notes", q.notes)
                Fact("Call again", q.followUpDate?.let(::day) ?: "")
                Fact("Entered by", s.db.personName(q.createdBy, s.user))
                Fact("Closed", q.closedAt?.let(::time) ?: "")
                Fact("Reason", q.lostReason ?: "")
            }
            if (q.status == InquiryStatus.OPEN) TextButton(
                { losing = true }, Modifier.align(Alignment.CenterHorizontally), enabled = !s.busy, colors = ButtonDefaults.textButtonColors(contentColor = Tone.BAD.strong()),
            ) { Text("Close as not sold") }
            else TextButton({ close(InquiryStatus.OPEN) }, Modifier.align(Alignment.CenterHorizontally), enabled = !s.busy) { Text("Open again") }
        }
    }
    if (losing) ReasonDialog("Close this inquiry?", "Write why it did not sell, for example the price or another brand.", "Close inquiry", { losing = false }) {
        losing = false
        close(InquiryStatus.LOST, it)
    }
}

/** Adds an inquiry, or edits one when [id] is given. */
@Composable
fun InquiryFormScreen(s: Session, id: String?, back: () -> Unit) {
    if (!s.can(Action.MANAGE_INQUIRIES)) return NotAllowed(back)
    val opId = remember { newId() }
    val before = remember { s.db.inquiries[id] }
    var name by remember { mutableStateOf(before?.name ?: "") }
    var phone by remember { mutableStateOf(before?.phone ?: "") }
    var place by remember { mutableStateOf(before?.place ?: "") }
    var address by remember { mutableStateOf(before?.address ?: "") }
    var interest by remember { mutableStateOf(before?.interest ?: "") }
    var notes by remember { mutableStateOf(before?.notes ?: "") }
    var followUp by remember { mutableStateOf(before?.followUpDate?.let(LocalDate::parse)) }
    val key = phoneKey(phone)
    val customer = s.db.customerByPhone(phone)
    val other = s.db.inquiries.values.firstOrNull { it.id != id && it.status == InquiryStatus.OPEN && key.length >= 6 && phoneKey(it.phone) == key }
    val missing = if (name.isBlank()) "Enter the customer's name" else if (key.length < 6) "Enter the phone number" else null
    Page(if (id == null) "New sale inquiry" else "Edit inquiry", back, bottom = {
        SaveButton("Save inquiry", s, missing) {
            val q = Inquiry(id ?: opId, name, phone, place, address, interest, notes, followUp?.toString(), createdBy = s.user.username, createdAt = nowIso())
            s.save(SaveInquiry(opId, s.user.username, nowIso(), q, id == null), back)
        }
    }) { padding ->
        PageColumn(padding, wide = true) {
            Sides({ Panel("Customer") {
                Field("Customer name", name, { name = it })
                Field("Phone number", phone, { phone = it }, KeyboardType.Phone)
                if (other != null) Chip("Already has an open inquiry: ${other.name}", Tone.WARN, R.drawable.ic_warning)
                else if (customer != null) Chip("Existing customer: ${customer.name}", Tone.GOOD, R.drawable.ic_check_circle)
                Field("Place", place, { place = it })
                Field("Address", address, { address = it }, lines = 2)
            } }, { Panel("Inquiry") {
                Field("Interested in (optional)", interest, { interest = it })
                Field("Notes (optional)", notes, { notes = it }, lines = 2)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("Plan a call back"); Hint("It shows on the home page that day.") }
                    Switch(followUp != null, { followUp = if (it) LocalDate.now().plusDays(2) else null })
                }
                followUp?.let { DateField("Call again on", it, Modifier.fillMaxWidth()) { d -> followUp = d } }
            } })
        }
    }
}
