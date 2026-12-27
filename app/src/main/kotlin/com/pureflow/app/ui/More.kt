package com.pureflow.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pureflow.core.*

enum class ListKind(val title: String, val one: String) {
    BRANDS("Brands", "brand"), MODELS("Models", "model"), TECHNICIANS("Technicians", "technician"), WORK_TYPES("Work types", "work type")
}

@Composable
fun MoreScreen(s: Session, go: (String) -> Unit) = Page("More") { padding ->
    LazyColumn(Modifier.padding(padding).fillMaxSize()) {
        if (s.can(Action.SEE_CUSTOMERS)) item { RecordRow("Customers", "Search and see their history") { go("customers") } }
        if (s.can(Action.CHANGE_STOCK)) item { RecordRow("Stock movements", "What went in and out, and who did it") { go("movements") } }
        if (s.can(Action.EDIT_LISTS)) items(ListKind.entries) { k -> RecordRow(k.title, "Add or edit") { go("lists/$k") } }
        if (s.can(Action.MAKE_SETUP_CODE)) item { RecordRow("Set up a staff phone", "Make a code for someone to scan") { go("setup-code") } }
        item { RecordRow("Change password", "") { go("password") } }
        item { RecordRow("Share the app", "Send PureFlow to another phone", onClick = s.shareApp) }
        item { RecordRow("Check for updates", "You have version ${s.version}", onClick = s.checkForUpdate) }
        if (s.update != null) item { Box(Modifier.padding(16.dp)) { UpdateCard(s) } }
        item {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Hint("Signed in as ${s.user.name}, ${s.user.role.label}")
                OutlinedButton(s.signOut) { Text("Sign out") }
            }
        }
    }
}

@Composable
fun CustomersScreen(s: Session, go: (String) -> Unit, back: () -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    val list = remember(s.db, search) {
        val q = search.trim()
        s.db.customers.values.filter { it.name.contains(q, true) || it.phone.contains(q) || it.address.contains(q, true) }.sortedBy { it.name.lowercase() }
    }
    Page("Customers", back) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            item { Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { Field("Search name, number or address", search, { search = it }) } }
            if (list.isEmpty()) item { Hint("No customers found.", Modifier.padding(16.dp)) }
            items(list, key = { it.id }) { c -> RecordRow(c.name, "${c.phone}\n${c.address}".trim(), phone = c.phone) { go("customer/${c.id}") } }
        }
    }
}

@Composable
fun CustomerScreen(s: Session, id: String, go: (String) -> Unit, back: () -> Unit) {
    val c = s.db.customers[id]
    val requests = remember(s.db, id) { s.db.requests.values.filter { it.customerId == id }.sortedByDescending { it.requestDate } }
    val invoices = remember(s.db, id) { s.db.invoices.values.filter { it.customerId == id }.sortedByDescending { it.number } }
    Page(c?.name ?: "Customer", back, actions = { if (c != null) CallButton(c.phone) }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            item {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Fact("Mobile", c?.phone ?: ""); Fact("Address", c?.address ?: ""); Fact("Email", c?.email ?: "")
                }
            }
            item { Box(Modifier.padding(16.dp)) { Heading("Requests (${requests.size})") } }
            items(requests, key = { "r" + it.id }) { r -> RecordRow(s.db.product(r), r.details, note = "${r.status.label}, ${day(r.requestDate)}") { go("request/${r.id}") } }
            item { Box(Modifier.padding(16.dp)) { Heading("Invoices (${invoices.size})") } }
            items(invoices, key = { "i" + it.id }) { i ->
                RecordRow(i.label, day(i.date), rupees(i.totalPaise), if (i.cancelledAt != null) "Cancelled" else null, true) { go("invoice/${i.id}") }
            }
        }
    }
}

private class Entry(val id: String, val title: String, val detail: String, val note: String? = null)

@Composable
fun ListScreen(s: Session, kind: ListKind, back: () -> Unit) {
    var editing by remember { mutableStateOf<String?>(null) }
    val list = remember(s.db, kind) {
        when (kind) {
            ListKind.BRANDS -> s.db.brands.values.map { Entry(it.id, it.name, it.details) }
            ListKind.MODELS -> s.db.models.values.map { Entry(it.id, it.name, listOf(s.db.brands[it.brandId]?.name ?: "?", it.details).filter(String::isNotBlank).joinToString(", ")) }
            ListKind.TECHNICIANS -> s.db.technicians.values.map { Entry(it.id, it.name, listOf(it.phone, it.details).filter(String::isNotBlank).joinToString(", "), if (it.active) null else "Not active") }
            ListKind.WORK_TYPES -> s.db.workTypes.values.map { Entry(it.id, it.name, "") }
        }.sortedBy { it.title.lowercase() }
    }
    Page(kind.title, back, fab = { AddButton("New ${kind.one}") { editing = "" } }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(bottom = 88.dp)) {
            if (list.isEmpty()) item { Hint("Nothing here yet.", Modifier.padding(16.dp)) }
            items(list, key = { it.id }) { e -> RecordRow(e.title, e.detail, note = e.note) { editing = e.id } }
        }
    }
    editing?.let { EntryDialog(s, kind, it.ifEmpty { null }) { editing = null } }
}

@Composable
private fun EntryDialog(s: Session, kind: ListKind, id: String?, onClose: () -> Unit) {
    val opId = remember { newId() }
    val db = s.db
    val technicianBefore = db.technicians[id]
    val modelBefore = db.models[id]
    var name by remember { mutableStateOf(db.brands[id]?.name ?: modelBefore?.name ?: technicianBefore?.name ?: db.workTypes[id]?.name ?: "") }
    var details by remember { mutableStateOf(db.brands[id]?.details ?: modelBefore?.details ?: technicianBefore?.details ?: "") }
    var phone by remember { mutableStateOf(technicianBefore?.phone ?: "") }
    var active by remember { mutableStateOf(technicianBefore?.active ?: true) }
    var brand by remember { mutableStateOf(db.brands[modelBefore?.brandId]) }
    FormDialog("${if (id == null) "New" else "Edit"} ${kind.one}", "Save", name.isNotBlank() && (kind != ListKind.MODELS || brand != null) && !s.busy, onClose, {
        val key = id ?: opId; val by = s.user.username; val at = nowIso()
        s.save(when (kind) {
            ListKind.BRANDS -> SaveBrand(opId, by, at, Brand(key, name, details.trim()))
            ListKind.MODELS -> SaveModel(opId, by, at, Model(key, brand!!.id, name, details.trim()))
            ListKind.TECHNICIANS -> SaveTechnician(opId, by, at, Technician(key, name, phone.trim(), details.trim(), active))
            ListKind.WORK_TYPES -> SaveWorkType(opId, by, at, WorkType(key, name))
        }, onClose)
    }) {
        // Requests keep their brand and model together, so a model stays with its brand.
        if (kind == ListKind.MODELS) Picker("Brand", db.brands.values.sortedBy { it.name }, brand, { it.name }, enabled = id == null) { brand = it }
        Field("Name", name, { name = it })
        if (kind == ListKind.TECHNICIANS) Field("Phone", phone, { phone = it }, KeyboardType.Phone)
        if (kind != ListKind.WORK_TYPES) Field("Details (optional)", details, { details = it })
        if (kind == ListKind.TECHNICIANS) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Active", Modifier.weight(1f)); Switch(active, { active = it })
        }
    }
}

@Composable
fun ChangePasswordScreen(s: Session, back: () -> Unit) {
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    Page("Change password", back) { padding ->
        PageColumn(padding) {
            PasswordField("Current password", current) { current = it }
            PasswordField("New password", next) { next = it }
            PasswordField("Repeat new password", repeat) { repeat = it }
            val problem = if (next.isEmpty()) null else Passwords.problem(next) ?: "The passwords do not match".takeIf { repeat.isNotEmpty() && repeat != next }
            if (problem != null) Text(problem, color = MaterialTheme.colorScheme.error)
            SaveButton("Change password", s, current.isNotEmpty() && next.isNotEmpty() && next == repeat && problem == null) { s.changePassword(current, next, back) }
        }
    }
}
