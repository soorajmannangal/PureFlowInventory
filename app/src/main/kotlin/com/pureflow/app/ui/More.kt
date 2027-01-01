package com.pureflow.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pureflow.app.R
import com.pureflow.core.*

enum class ListKind(val title: String, val one: String, val about: String, @DrawableRes val icon: Int) {
    BRANDS("Brands", "brand", "Makers of the purifiers you service", R.drawable.ic_sell),
    MODELS("Models", "model", "The purifiers of each brand", R.drawable.ic_water_drop),
    TECHNICIANS("Technicians", "technician", "People who visit customers", R.drawable.ic_engineering),
    WORK_TYPES("Work types", "work type", "What an invoice item can be", R.drawable.ic_handyman),
    SUPPLIERS("Suppliers", "supplier", "Where you buy parts", R.drawable.ic_storefront),
}

private class Entry(@DrawableRes val icon: Int, val title: String, val detail: String, val instead: (@Composable () -> Unit)? = null, val onClick: () -> Unit)

@Composable
fun MoreScreen(s: Session, go: (String) -> Unit) {
    var asked by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    // On a tablet the menu at the side has these already.
    val phone = LocalDesk.current == null
    @Composable
    fun group(title: String, vararg entries: Entry?) {
        val shown = entries.filterNotNull()
        if (shown.isNotEmpty()) Panel(title) {
            for (e in shown) if (e.instead != null) e.instead() else Item(e.title, e.detail, leading = { IconTile(e.icon, size = 40.dp) }, end = { Chevron() }, onClick = e.onClick)
        }
    }
    Page("More") { padding ->
        PageColumn(padding) {
            Panel {
                val mine = s.db.profile(s.user.username)
                Item(s.user.name, "Your profile, photo and ID card", leading = { Avatar(s.user.name, 60.dp, mine.photo) }, end = { Chevron() }, chips = {
                    RoleChip(s.user); ProfileChip(mine)
                }) { go("profile/${s.user.username}") }
            }
            if (s.helper == null && phone) Panel {
                Item("Messages", "Write to the others who use PureFlow", leading = { IconTile(R.drawable.ic_chat, Tone.GOOD, 40.dp) }, end = { UnreadBadge(s.db.unreadMessages(s.user.username).size); Chevron() }) { go("messages") }
            }
            group(
                "PureFlow app",
                Entry(R.drawable.ic_phone_android, "Phones", "Versions, speed and crashes") { go("phones") }.takeIf { s.can(Action.RUN_APP) },
                Entry(R.drawable.ic_storage, "Data storage", "Where the data is kept, keys and backup") { go("storage") }.takeIf { s.can(Action.RUN_APP) },
                Entry(R.drawable.ic_bar_chart, "Data volume", "How much is saved so far") { go("volume") }.takeIf { s.can(Action.RUN_APP) },
                Entry(R.drawable.ic_home, "Owner's home page", "Try what an owner sees and does") { go("owner-home") }.takeIf { s.can(Action.RUN_APP) },
            )
            group(
                "Business",
                Entry(R.drawable.ic_build, "Service requests", "Every job") { go("requests") }.takeIf { s.user.admin },
                Entry(R.drawable.ic_receipt_long, "Invoices", "Every bill") { go("invoices") }.takeIf { s.user.admin },
                Entry(R.drawable.ic_inventory_2, "Stock", "Parts and quantities") { go("stock") }.takeIf { s.user.admin },
                Entry(R.drawable.ic_groups, "Customers", "Contacts and full history") { go("customers") }.takeIf { phone && s.can(Action.SEE_CUSTOMERS) },
                Entry(R.drawable.ic_storefront, "Sale inquiries", "People who want to buy a purifier") { go("inquiries") }.takeIf { phone && s.can(Action.MANAGE_INQUIRIES) },
                Entry(R.drawable.ic_calendar_month, "Day plan", "Visits by technician and time") { go("plan") }.takeIf { phone },
                Entry(R.drawable.ic_currency_rupee, "Payments", "What to collect, and what came in") { go("payments") }.takeIf { phone },
                Entry(R.drawable.ic_verified_user, "AMC contracts", "Visits left and renewals") { go("amcs") }.takeIf { phone && s.can(Action.SEE_CUSTOMERS) },
                Entry(R.drawable.ic_storefront, "Shop details", "Name, logo, UPI and GST on invoices") { go("shop") }.takeIf { s.can(Action.MANAGE_SHOP) },
                Entry(R.drawable.ic_event_repeat, "Services due", "Who to call next") { go("due") }.takeIf { phone },
                Entry(R.drawable.ic_bar_chart, "Reports", "11 reports to read and share") { go("reports") }.takeIf { s.can(Action.SEE_REPORTS) },
                Entry(R.drawable.ic_swap_vert, "Stock movements", "What went in and out, and who did it") { go("movements") }.takeIf { s.can(Action.CHANGE_STOCK) },
            )
            group(
                "People",
                Entry(R.drawable.ic_admin_panel_settings, "Users", "Logins, roles and phones") { go("users") }.takeIf { s.can(Action.MANAGE_USERS) },
                Entry(R.drawable.ic_insights, "Team performance", "How accountants and technicians are working") { go("team") }.takeIf { s.can(Action.MANAGE_USERS) },
                Entry(R.drawable.ic_engineering, "Technicians", "Contacts and their work") { go("technicians") }.takeIf { s.can(Action.EDIT_LISTS) },
            )
            if (s.can(Action.EDIT_LISTS)) {
                group("Lists", *(ListKind.entries - ListKind.TECHNICIANS).map { k -> Entry(k.icon, k.title, k.about) { go("lists/$k") } }.toTypedArray())
            }
            group(
                "This app",
                Entry(R.drawable.ic_notes, "Language / ഭാഷ", (s.phone.lang ?: Lang.ENGLISH).label) { s.phone.setLang(if (s.phone.lang == Lang.MALAYALAM) Lang.ENGLISH else Lang.MALAYALAM) },
                s.phone.locked?.let { on -> Entry(R.drawable.ic_lock, "Fingerprint lock", if (on) "On. Tap to turn it off" else "Off. Tap to turn it on") { s.phone.setLock(!on) } },
                Entry(R.drawable.ic_lock_reset, "Change password", "") { go("password") }.takeIf { s.helper == null },
                Entry(R.drawable.ic_share, "Share the app", "Send PureFlow to another phone", onClick = s.shareApp),
                Entry(
                    R.drawable.ic_system_update, "Check for updates", s.updateNote ?: "You have version ${s.version}",
                    // The update takes the place of the line that was tapped, so people see what is happening.
                    if (s.update == null) null else { ->
                        val view = remember { BringIntoViewRequester() }
                        LaunchedEffect(Unit) { if (asked) view.bringIntoView() }
                        Box(Modifier.bringIntoViewRequester(view)) { UpdateSteps(s) }
                    },
                ) { asked = true; s.checkForUpdate() },
                Entry(R.drawable.ic_logout, "Sign out", "") { leaving = true }.takeIf { s.helper == null },
            )
        }
    }
    if (leaving) ConfirmDialog("Sign out?", "You will need your password to open PureFlow again.", "Sign out", { leaving = false }) { leaving = false; s.signOut() }
}

@Composable
fun ListScreen(s: Session, kind: ListKind, back: () -> Unit) {
    class Row(val id: String, val title: String, val detail: String)
    var editing by remember { mutableStateOf<String?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    val list = remember(s.db, kind, search) {
        when (kind) {
            ListKind.BRANDS -> s.db.brands.values.map { b ->
                val models = s.db.models.values.count { it.brandId == b.id }
                Row(b.id, b.name, listOf(if (models == 1) "1 model" else "$models models", b.details).filter(String::isNotBlank).joinToString("\n"))
            }
            ListKind.MODELS -> s.db.models.values.map { Row(it.id, it.name, listOf(s.db.brands[it.brandId]?.name ?: "?", it.details).filter(String::isNotBlank).joinToString("\n")) }
            ListKind.TECHNICIANS -> s.db.technicians.values.map { Row(it.id, it.name, it.phone) }
            ListKind.WORK_TYPES -> s.db.workTypes.values.map { Row(it.id, it.name, "") }
            ListKind.SUPPLIERS -> s.db.suppliers.values.map { Row(it.id, it.name, listOf(it.phone, it.details).filter(String::isNotBlank).joinToString("\n")) }
        }.filter { (it.title + " " + it.detail).contains(search.trim(), true) }.sortedBy { it.title.lowercase() }
    }
    Page(kind.title, back, kind.about, fab = { AddButton("New ${kind.one}") { editing = "" } }) { padding ->
        PageList(padding) {
            if (list.size > 8 || search.isNotEmpty()) item { SearchField("Search ${kind.title.lowercase()}", search) { search = it } }
            if (list.isEmpty()) item {
                if (search.isNotEmpty()) Empty(R.drawable.ic_search, "Nothing found", "Try a shorter word.")
                else Empty(kind.icon, "No ${kind.title.lowercase()} yet", "Add the first one with the button below.")
            }
            items(list, key = { it.id }) { e ->
                ItemCard(e.title, e.detail, { IconTile(kind.icon) }, { Ic(R.drawable.ic_edit, 20.dp, MaterialTheme.colorScheme.outline) }) { editing = e.id }
            }
        }
    }
    editing?.let { EntryDialog(s, kind, it.ifEmpty { null }) { editing = null } }
}

@Composable
fun EntryDialog(s: Session, kind: ListKind, id: String?, onClose: () -> Unit) {
    val opId = remember { newId() }
    val db = s.db
    val technicianBefore = db.technicians[id]
    val modelBefore = db.models[id]
    var name by remember { mutableStateOf(db.brands[id]?.name ?: modelBefore?.name ?: technicianBefore?.name ?: db.workTypes[id]?.name ?: db.suppliers[id]?.name ?: "") }
    var details by remember { mutableStateOf(db.brands[id]?.details ?: modelBefore?.details ?: technicianBefore?.details ?: db.suppliers[id]?.details ?: "") }
    var phone by remember { mutableStateOf(technicianBefore?.phone ?: db.suppliers[id]?.phone ?: "") }
    var active by remember { mutableStateOf(technicianBefore?.active ?: true) }
    var brand by remember { mutableStateOf(db.brands[modelBefore?.brandId]) }
    FormDialog("${if (id == null) "New" else "Edit"} ${kind.one}", "Save", name.isNotBlank() && (kind != ListKind.MODELS || brand != null) && !s.busy, onClose, {
        val key = id ?: opId; val by = s.user.username; val at = nowIso()
        s.save(when (kind) {
            ListKind.BRANDS -> SaveBrand(opId, by, at, Brand(key, name, details.trim()))
            ListKind.MODELS -> SaveModel(opId, by, at, Model(key, brand!!.id, name, details.trim()))
            ListKind.TECHNICIANS -> SaveTechnician(opId, by, at, Technician(key, name, phone.trim(), details.trim(), active))
            ListKind.WORK_TYPES -> SaveWorkType(opId, by, at, WorkType(key, name))
            ListKind.SUPPLIERS -> SaveSupplier(opId, by, at, Supplier(key, name, phone.trim(), details.trim()))
        }, onClose)
    }) {
        // Requests keep their brand and model together, so a model stays with its brand.
        if (kind == ListKind.MODELS) Picker("Brand", db.brands.values.sortedBy { it.name }, brand, { it.name }, enabled = id == null) { brand = it }
        Field("Name", name, { name = it })
        if (kind == ListKind.TECHNICIANS || kind == ListKind.SUPPLIERS) Field("Phone", phone, { phone = it }, KeyboardType.Phone)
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
    val problem = if (next.isEmpty()) null else Passwords.problem(next) ?: "The passwords do not match".takeIf { repeat.isNotEmpty() && repeat != next }
    val missing = problem ?: if (current.isEmpty()) "Enter your current password" else if (next.isEmpty()) "Choose a new password" else if (repeat.isEmpty()) "Repeat the new password" else null
    Page("Change password", back, bottom = { SaveButton("Change password", s, missing) { s.changePassword(current, next, back) } }) { padding ->
        PageColumn(padding) {
            Panel {
                PasswordField("Current password", current) { current = it }
                PasswordField("New password", next) { next = it }
                PasswordField("Repeat new password", repeat) { repeat = it }
            }
        }
    }
}
