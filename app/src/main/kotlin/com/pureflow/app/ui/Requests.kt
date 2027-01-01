package com.pureflow.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pureflow.app.R
import com.pureflow.core.*
import java.time.LocalDate

fun Db.product(r: ServiceRequest) = "${brands[r.brandId]?.name ?: "?"} ${models[r.modelId]?.name ?: "?"}"
fun Db.activeTechnicians() = technicians.values.filter { it.active }.sortedBy { it.name }

private enum class RequestFilter(val label: String, val matches: (ServiceRequest) -> Boolean) {
    OPEN("Open", { it.status == RequestStatus.PLACED }),
    UNASSIGNED("Not assigned", { it.status == RequestStatus.PLACED && it.technicianId == null }),
    RESOLVED("Resolved", { it.status == RequestStatus.RESOLVED }),
    REJECTED("Rejected", { it.status == RequestStatus.REJECTED }),
}

@Composable
fun RequestItem(s: Session, r: ServiceRequest, modifier: Modifier = Modifier, calls: Boolean = true, onClick: (() -> Unit)?) {
    val c = s.db.customers[r.customerId]
    Item(
        c?.name ?: "Unknown customer", "${s.db.product(r)}\n${r.details}".trim(), modifier, leading = { Avatar(c?.name ?: "?") },
        end = { if (c != null && calls) CallButton(c.phone) else Chevron() },
        chips = {
            if (r.status == RequestStatus.PLACED) VisitChips(s.db.job(r.id))
            StatusChip(r)
            s.db.technicians[r.technicianId]?.let { Chip(it.name, Tone.QUIET, R.drawable.ic_person) }
            Chip(ago(r.requestDate), Tone.QUIET, R.drawable.ic_calendar_month)
            if (r.underWarranty) Chip("Warranty", Tone.VIOLET, R.drawable.ic_shield)
            if (s.sync.isPending(r.id)) Chip("Waiting to sync", Tone.WARN, R.drawable.ic_sync)
        },
        onClick = onClick,
    )
}

@Composable
fun RequestsScreen(s: Session, go: (String) -> Unit, back: (() -> Unit)? = null) {
    var filter by rememberSaveable { mutableStateOf(RequestFilter.OPEN) }
    var search by rememberSaveable { mutableStateOf("") }
    val mine = remember(s.db, s.user) { s.db.requests.values.filter { s.user.canSee(it) } }
    val list = remember(mine, filter, search) {
        val q = search.trim()
        mine.filter(filter.matches).filter { r ->
            val c = s.db.customers[r.customerId]
            q.isEmpty() || listOf(c?.name, c?.phone, c?.address, s.db.product(r), r.details, s.db.technicians[r.technicianId]?.name).any { it?.contains(q, true) == true }
        }.sortedByDescending { it.requestDate + it.id }
    }
    val filters = RequestFilter.entries.filter { it != RequestFilter.UNASSIGNED || s.can(Action.SEE_ALL_REQUESTS) }
    Page("Service requests", back, fab = { AddButton("New request") { go("request/new") } }) { padding ->
        PageList(padding) {
            item { SearchField("Search customer or problem", search) { search = it } }
            item { Choices(filters, filter, { f -> "${f.label} (${mine.count(f.matches)})" }) { filter = it } }
            if (list.isEmpty()) item {
                if (search.isBlank()) Empty(R.drawable.ic_build, "No requests here", "Requests that are ${filter.label.lowercase()} show up here.")
                else Empty(R.drawable.ic_search, "Nothing found", "Try a shorter word, or another filter.")
            }
            items(list, key = { it.id }) { r -> Panel(selected = isPicked("request/${r.id}"), onClick = { go("request/${r.id}") }) { RequestItem(s, r, onClick = null) } }
        }
    }
}

/** Name and the quickest ways to reach a customer. */
@Composable
fun CustomerCard(c: Customer?, onOpen: (() -> Unit)? = null) = Panel {
    Item(
        c?.name ?: "Unknown customer", listOfNotNull(c?.phone, c?.address?.ifBlank { null }).joinToString("\n"),
        leading = { Avatar(c?.name ?: "?", 52.dp) }, end = { if (onOpen != null) Chevron() }, onClick = onOpen,
    )
    if (c != null) ContactRow(c.phone, c.address)
}

@Composable
private fun TimelineStep(icon: Int, tone: Tone, title: String, detail: String) =
    Item(title, detail, leading = { IconTile(icon, tone, 36.dp) })

@Composable
fun RequestScreen(s: Session, id: String, go: (String) -> Unit, back: () -> Unit) {
    val r = s.db.requests[id]?.takeIf { s.user.canSee(it) }
    var rejecting by remember { mutableStateOf(false) }
    val invoice: (@Composable ColumnScope.() -> Unit)? =
        if (r != null && s.user.canInvoice(r)) ({ SaveButton("Create invoice", s) { go("invoice/new?request=${r.id}") } }) else null
    Page("Service request", back, r?.let { "Requested ${day(it.requestDate)}" }, bottom = invoice) { padding ->
        PageColumn(padding) {
            if (r == null) return@PageColumn Empty(R.drawable.ic_build, "Not available", "This request may belong to someone else.")
            val c = s.db.customers[r.customerId]
            CustomerCard(c, if (c != null && s.can(Action.SEE_CUSTOMERS)) ({ go("customer/${c.id}") }) else null)
            Panel("Product and problem") {
                Item(s.db.product(r), r.details.ifBlank { "No problem written down" }, leading = { IconTile(R.drawable.ic_water_drop) }, chips = {
                    if (r.underWarranty) Chip("Under warranty", Tone.VIOLET, R.drawable.ic_shield) else Chip("Not under warranty", Tone.QUIET)
                })
            }
            val technician = s.db.technicians[r.technicianId]
            VisitPanel(s, r)
            PhotosPanel(s, r)
            s.db.purifierOf(r)?.let { p -> Panel("Purifier") { PurifierItem(s, p) { go("purifier/${p.id}") } } }
            Panel("Progress") {
                TimelineStep(R.drawable.ic_notes, Tone.WATER, "Requested", "${day(r.requestDate)}, entered by ${s.db.personName(r.createdBy, s.user)}")
                if (technician != null) TimelineStep(R.drawable.ic_engineering, Tone.WATER, "Assigned to ${technician.name}", technician.phone)
                when (r.status) {
                    RequestStatus.PLACED -> TimelineStep(
                        R.drawable.ic_schedule, Tone.WARN, if (technician == null) "Waiting for a technician" else "Waiting for the visit",
                        if (s.sync.isPending(r.id)) "Not synced yet" else "",
                    )
                    RequestStatus.RESOLVED -> TimelineStep(R.drawable.ic_check_circle, Tone.GOOD, "Resolved", r.resolvedAt?.let(::time) ?: "")
                    RequestStatus.REJECTED -> TimelineStep(R.drawable.ic_cancel, Tone.QUIET, "Rejected: ${r.rejectReason}", r.resolvedAt?.let(::time) ?: "")
                }
                r.invoiceId?.let { FilledTonalButton({ go("invoice/$it") }, Modifier.fillMaxWidth()) { Text("Open invoice") } }
            }
            if (r.status != RequestStatus.PLACED) return@PageColumn
            if (s.can(Action.ASSIGN_REQUEST)) Panel(if (technician == null) "Assign a technician" else "Change technician") {
                Picker("Assign to", s.db.activeTechnicians(), technician, { it.name }, enabled = !s.busy) {
                    if (it.id != r.technicianId) s.save(AssignRequest(newId(), s.user.username, nowIso(), r.id, it.id)) {}
                }
            }
            if (s.can(Action.REJECT_REQUEST)) {
                TextButton({ rejecting = true }, Modifier.align(Alignment.CenterHorizontally), enabled = !s.busy, colors = ButtonDefaults.textButtonColors(contentColor = Tone.BAD.strong())) {
                    Text("Reject request")
                }
            }
        }
    }
    if (rejecting) ReasonDialog("Reject this request?", "It will be closed without an invoice.", "Reject", { rejecting = false }) {
        rejecting = false
        s.save(RejectRequest(newId(), s.user.username, nowIso(), id, it)) {}
    }
}

@Composable
fun NewRequestScreen(s: Session, customerId: String?, purifierId: String?, back: () -> Unit) {
    val opId = remember { newId() }
    val customer = remember { CustomerForm().apply { phone = s.db.customers[customerId]?.phone ?: "" } }
    var brand by remember { mutableStateOf<Brand?>(null) }
    var model by remember { mutableStateOf<Model?>(null) }
    var details by remember { mutableStateOf("") }
    var warranty by remember { mutableStateOf(false) }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var technician by remember { mutableStateOf<Technician?>(null) }
    var purifier by remember { mutableStateOf<Purifier?>(null) }
    var visitDate by remember { mutableStateOf<LocalDate?>(null) }
    var visitTime by remember { mutableStateOf<String?>(null) }
    val owned = customer.found(s.db)?.let { c -> s.db.purifiersOf(c.id).filter { it.active } }.orEmpty()
    fun choose(p: Purifier?) {
        purifier = p; brand = s.db.brands[p?.brandId]; model = s.db.models[p?.modelId]
        if (p?.warrantyUntil != null) warranty = daysFromToday(p.warrantyUntil!!) >= 0
    }
    // A purifier belongs to one customer, so another number starts over. A customer's only one is chosen at once.
    LaunchedEffect(owned.map { it.id }) { if (purifier !in owned) { if (purifier != null || brand == null) choose(owned.firstOrNull { it.id == purifierId } ?: owned.singleOrNull()) } }
    val missing = customer.missing(s.db) ?: if (brand == null) "Choose the brand" else if (model == null) "Choose the model" else null
    Page("New request", back, bottom = {
        SaveButton("Save request", s, missing) {
            val known = customer.found(s.db)
            s.save(
                CreateRequest(opId, s.user.username, nowIso(), known?.id, if (known == null) customer.new() else null,
                    brand!!.id, model!!.id, details, warranty, date.toString(), technician?.id,
                    purifier?.takeIf { it in owned }?.id, true, visitDate?.toString(), visitTime),
                back,
            )
        }
    }) { padding ->
        PageColumn(padding, wide = true) {
            Sides({ CustomerPanel(customer, s.db) }, {
            Panel("Product and problem") {
                if (owned.isNotEmpty()) Picker("Purifier", owned + null, purifier, { if (it == null) "Another purifier" else s.db.labelOf(it) }) { choose(it) }
                if (purifier == null) {
                    Picker("Brand", s.db.brands.values.sortedBy { it.name }, brand, { it.name }) { brand = it; model = null }
                    Picker("Model", s.db.models.values.filter { it.brandId == brand?.id }.sortedBy { it.name }, model, { it.name }, brand != null) { model = it }
                }
                Field("Problem", details, { details = it }, lines = 3)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Under warranty", Modifier.weight(1f))
                    Switch(warranty, { warranty = it })
                }
            }
            Panel("Visit") {
                DateField("Requested", date, Modifier.fillMaxWidth()) { date = it }
                if (s.can(Action.ASSIGN_REQUEST)) Picker("Technician (optional)", s.db.activeTechnicians(), technician, { it.name }) { technician = it }
                VisitFields(visitDate, visitTime) { d, t -> visitDate = d; visitTime = t }
            }
            })
        }
    }
}
