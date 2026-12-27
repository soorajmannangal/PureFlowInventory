package com.pureflow.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pureflow.core.*
import java.time.LocalDate

fun Db.product(r: ServiceRequest) = "${brands[r.brandId]?.name ?: "?"} ${models[r.modelId]?.name ?: "?"}"
fun Db.activeTechnicians() = technicians.values.filter { it.active }.sortedBy { it.name }

@Composable
fun RequestsScreen(s: Session, go: (String) -> Unit) {
    var status by rememberSaveable { mutableStateOf(RequestStatus.PLACED) }
    val list = remember(s.db, s.user, status) {
        s.db.requests.values.filter { it.status == status && s.user.canSee(it) }.sortedByDescending { it.requestDate + it.id }
    }
    Page("Service requests", fab = { AddButton("New request") { go("request/new") } }) { padding ->
        Column(Modifier.padding(padding)) {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (x in RequestStatus.entries) FilterChip(status == x, { status = x }, { Text(x.label) })
            }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 88.dp)) {
                if (list.isEmpty()) item { Hint("No ${status.label.lowercase()} requests.", Modifier.padding(16.dp)) }
                items(list, key = { it.id }) { r ->
                    val c = s.db.customers[r.customerId]
                    val who = s.db.technicians[r.technicianId]?.name
                    RecordRow(
                        c?.name ?: "Unknown customer", "${s.db.product(r)}\n${r.details}".trim(),
                        note = when {
                            s.sync.isPending(r.id) -> "Waiting to sync"
                            who != null -> "$who, ${day(r.requestDate)}"
                            else -> "Not assigned, ${day(r.requestDate)}"
                        },
                        phone = c?.phone,
                    ) { go("request/${r.id}") }
                }
            }
        }
    }
}

@Composable
fun RequestScreen(s: Session, id: String, go: (String) -> Unit, back: () -> Unit) {
    val r = s.db.requests[id]?.takeIf { s.user.canSee(it) }
    var rejecting by remember { mutableStateOf(false) }
    Page("Service request", back) { padding ->
        PageColumn(padding) {
            if (r == null) return@PageColumn Hint("This request is not available.")
            val c = s.db.customers[r.customerId]
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(c?.name ?: "Unknown customer", style = MaterialTheme.typography.titleLarge)
                    Hint(listOfNotNull(c?.phone, c?.address?.ifBlank { null }).joinToString("\n"))
                }
                if (c != null) CallButton(c.phone)
            }
            HorizontalDivider()
            Fact("Status", r.status.label + if (s.sync.isPending(r.id)) " (waiting to sync)" else "")
            Fact("Product", s.db.product(r))
            Fact("Warranty", if (r.underWarranty) "Under warranty" else "Not under warranty")
            Fact("Problem", r.details)
            Fact("Requested", day(r.requestDate))
            Fact("Entered by", s.db.users[r.createdBy]?.name ?: r.createdBy)
            Fact("Technician", s.db.technicians[r.technicianId]?.name ?: "Not assigned")
            Fact("Closed", r.resolvedAt?.let(::time) ?: "")
            Fact("Reason", r.rejectReason ?: "")
            r.invoiceId?.let { OutlinedButton({ go("invoice/$it") }) { Text("Open invoice") } }
            if (r.status != RequestStatus.PLACED) return@PageColumn
            if (s.can(Action.ASSIGN_REQUEST)) {
                Picker("Assign to", s.db.activeTechnicians(), s.db.technicians[r.technicianId], { it.name }, enabled = !s.busy) {
                    if (it.id != r.technicianId) s.save(AssignRequest(newId(), s.user.username, nowIso(), r.id, it.id)) {}
                }
            }
            if (s.user.canInvoice(r)) SaveButton("Create invoice", s) { go("invoice/new?request=${r.id}") }
            if (s.can(Action.REJECT_REQUEST)) {
                OutlinedButton({ rejecting = true }, Modifier.fillMaxWidth(), enabled = !s.busy) { Text("Reject request") }
            }
        }
    }
    if (rejecting) ReasonDialog("Reject this request?", "It will be closed without an invoice.", "Reject", { rejecting = false }) {
        rejecting = false
        s.save(RejectRequest(newId(), s.user.username, nowIso(), id, it)) {}
    }
}

@Composable
fun NewRequestScreen(s: Session, back: () -> Unit) {
    val opId = remember { newId() }
    val customer = remember { CustomerForm() }
    var brand by remember { mutableStateOf<Brand?>(null) }
    var model by remember { mutableStateOf<Model?>(null) }
    var details by remember { mutableStateOf("") }
    var warranty by remember { mutableStateOf(false) }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var technician by remember { mutableStateOf<Technician?>(null) }
    Page("New request", back) { padding ->
        PageColumn(padding) {
            CustomerFields(customer, s.db)
            Heading("Product and problem")
            Picker("Brand", s.db.brands.values.sortedBy { it.name }, brand, { it.name }) { brand = it; model = null }
            Picker("Model", s.db.models.values.filter { it.brandId == brand?.id }.sortedBy { it.name }, model, { it.name }, brand != null) { model = it }
            Field("Problem", details, { details = it }, lines = 3)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Under warranty", Modifier.weight(1f))
                Switch(warranty, { warranty = it })
            }
            DateField("Requested", date) { date = it }
            if (s.can(Action.ASSIGN_REQUEST)) Picker("Technician (optional)", s.db.activeTechnicians(), technician, { it.name }) { technician = it }
            SaveButton("Save request", s, customer.complete(s.db) && brand != null && model != null) {
                val known = customer.found(s.db)
                s.save(
                    CreateRequest(opId, s.user.username, nowIso(), known?.id, if (known == null) customer.new() else null,
                        brand!!.id, model!!.id, details, warranty, date.toString(), technician?.id),
                    back,
                )
            }
        }
    }
}
