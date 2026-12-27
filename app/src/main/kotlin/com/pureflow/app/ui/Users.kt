package com.pureflow.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pureflow.app.R
import com.pureflow.core.*

private val Role.icon get() = when (this) {
    Role.OWNER -> R.drawable.ic_admin_panel_settings; Role.ACCOUNTANT -> R.drawable.ic_currency_rupee; Role.TECHNICIAN -> R.drawable.ic_engineering
}
private val Role.tone get() = when (this) { Role.OWNER -> Tone.VIOLET; Role.ACCOUNTANT -> Tone.WATER; Role.TECHNICIAN -> Tone.GOOD }
private val Role.about get() = when (this) {
    Role.OWNER -> "Everything, including cancelling invoices and managing users. A shop can have several owners."
    Role.ACCOUNTANT -> "All requests, invoices, customers, stock, sales and reports. Cannot cancel invoices or manage users."
    Role.TECHNICIAN -> "Their own jobs and invoices, new requests, and the stock levels."
}

@Composable
fun RoleChip(role: Role) = Chip(role.label, role.tone, role.icon)

@Composable
private fun StateChip(u: User) = when {
    !u.active -> Chip("Deactivated", Tone.BAD, R.drawable.ic_block)
    u.password == null -> Chip("No password yet", Tone.WARN, R.drawable.ic_schedule)
    else -> Chip("Active", Tone.GOOD, R.drawable.ic_check_circle)
}

@Composable
private fun OwnersOnly(back: () -> Unit) = Page("Users", back) { padding -> PageColumn(padding) { Hint("Only owners can manage users.") } }

@Composable
fun UsersScreen(s: Session, go: (String) -> Unit, back: () -> Unit) {
    if (!s.can(Action.MANAGE_USERS)) return OwnersOnly(back)
    val people = remember(s.db) { s.db.users.values.sortedBy { it.name.lowercase() } }
    val groups = Role.entries.map { r -> r.label to people.filter { it.active && it.role == r } } + ("Deactivated" to people.filter { !it.active })
    val active = people.count { it.active }
    Page("Users", back, if (active == 1) "1 active login" else "$active active logins", fab = { AddButton("New user") { go("user/new") } }) { padding ->
        PageList(padding) {
            for ((title, list) in groups) if (list.isNotEmpty()) {
                item(title) { Heading("$title (${list.size})") }
                items(list, key = { it.username }) { u ->
                    ItemCard(u.name + if (u.username == s.user.username) " (you)" else "", "Username ${u.username}", { Avatar(u.name, 48.dp, s.db.profile(u.username).photo) }, { Chevron() }, {
                        RoleChip(u.role); StateChip(u); ProfileChip(s.db.profile(u.username))
                    }) {
                        go("user/${u.username}")
                    }
                }
            }
        }
    }
}

private enum class Ask { RESET, DEACTIVATE }

@Composable
fun UserScreen(s: Session, username: String, go: (String) -> Unit, back: () -> Unit) {
    if (!s.can(Action.MANAGE_USERS)) return OwnersOnly(back)
    val u = s.db.users[username]
    val self = username == s.user.username
    var ask by remember { mutableStateOf<Ask?>(null) }
    fun save(change: User) = s.save(SaveUser(newId(), s.user.username, nowIso(), change, false)) {}
    Page("User", back, actions = { if (u != null) IconButton({ go("user/$username/edit") }) { Ic(R.drawable.ic_edit, label = "Edit user") } }) { padding ->
        PageColumn(padding) {
            if (u == null) return@PageColumn Hint("User not found.")
            Panel {
                Item(u.name, "Username ${u.username}", leading = { Avatar(u.name, 64.dp, s.db.profile(u.username).photo) }, chips = { RoleChip(u.role); StateChip(u) })
                Hint(u.role.about)
            }
            Panel {
                val p = s.db.profile(username)
                Item("Profile and ID card", p.phone.ifBlank { "No phone number yet" }, leading = { IconTile(R.drawable.ic_badge, Tone.VIOLET) }, end = { Chevron() }, chips = { ProfileChip(p) }) { go("profile/$username") }
            }
            s.db.technicians[u.technicianId]?.let { t ->
                Panel("Technician") { Item(t.name, t.phone, leading = { IconTile(R.drawable.ic_engineering, Tone.GOOD) }, end = { Chevron() }) { go("technician/${t.id}") } }
            }
            if (u.active) Panel("Access") {
                Item("Set up their phone", if (u.password == null) "Show the code they scan to get started" else "For a new or changed phone", leading = { IconTile(R.drawable.ic_qr_code_2) }, end = { Chevron() }) {
                    go("setup-code/$username")
                }
                if (self) Item("Change your password", "", leading = { IconTile(R.drawable.ic_lock_reset) }, end = { Chevron() }) { go("password") }
                else if (u.password != null) Item("Reset password", "They choose a new one when they next open the app", leading = { IconTile(R.drawable.ic_lock_reset) }, end = { Chevron() }) { ask = Ask.RESET }
            }
            if (self) return@PageColumn Hint("This is your own login. Only another owner can change your role or deactivate you.")
            if (u.active) OutlinedButton({ ask = Ask.DEACTIVATE }, Modifier.fillMaxWidth(), enabled = !s.busy, colors = ButtonDefaults.outlinedButtonColors(contentColor = Tone.BAD.strong())) {
                Text("Deactivate user")
            } else {
                Panel { Hint("This login is switched off. Old requests and invoices keep the name. If their phone had its own GitHub key, delete that key on GitHub too.") }
                Button({ save(u.copy(active = true)) }, Modifier.fillMaxWidth(), enabled = !s.busy) { Text("Activate again") }
            }
        }
    }
    when (ask) {
        null -> {}
        Ask.RESET -> ConfirmDialog("Reset ${u?.name}'s password?", "The old password stops working. PureFlow asks them to choose a new one on their phone.", "Reset", { ask = null }) {
            ask = null
            u?.password?.let { s.save(ResetPassword(newId(), s.user.username, nowIso(), username, it)) {} }
        }
        Ask.DEACTIVATE -> ConfirmDialog(
            "Deactivate ${u?.name}?", "PureFlow locks on their phone the next time it syncs. You can activate them again at any time.", "Deactivate", { ask = null },
        ) { ask = null; u?.let { save(it.copy(active = false)) } }
    }
}

/** Letters and digits of the first name, with a number added when somebody already has it. */
private fun suggestUsername(name: String, taken: Set<String>): String {
    val base = name.trim().substringBefore(' ').lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.take(20)
    if (base.length < 2) return ""
    return generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base$it" }.first { it !in taken }
}

/** Adds a user, or edits one when [username] is given. */
@Composable
fun UserFormScreen(s: Session, username: String?, technicianId: String?, back: () -> Unit, onSaved: (username: String) -> Unit) {
    if (!s.can(Action.MANAGE_USERS)) return OwnersOnly(back)
    val opId = remember { newId() }
    val before = s.db.users[username]
    val isNew = username == null
    val start = remember { s.db.technicians[before?.technicianId ?: technicianId] }
    var name by remember { mutableStateOf(before?.name ?: start?.name ?: "") }
    var typed by remember { mutableStateOf<String?>(null) }
    var role by remember { mutableStateOf(before?.role ?: if (start != null) Role.TECHNICIAN else null) }
    var technician by remember { mutableStateOf(start) }
    var phone by remember { mutableStateOf("") }
    val self = username == s.user.username
    val login = username ?: typed ?: suggestUsername(name, s.db.users.keys)
    val taken = isNew && login in s.db.users
    val usable = SaveUser.USERNAME.matches(login)
    val linked = s.db.users.values.filter { it.active && it.username != username }.mapNotNull { it.technicianId }
    val free = s.db.activeTechnicians().filter { it.id !in linked }
    val missing = when {
        name.isBlank() -> "Enter their name"
        !usable -> "Enter a username"
        taken -> "Choose another username"
        role == null -> "Choose what they can do"
        else -> null
    }
    Page(if (isNew) "New user" else "Edit user", back, bottom = {
        SaveButton(if (isNew) "Save and set up phone" else "Save changes", s, missing) {
            val created = if (role == Role.TECHNICIAN && technician == null) Technician(opId, name.trim(), phone.trim()) else null
            val link = if (role == Role.TECHNICIAN) technician?.id ?: opId else null
            val user = User(login, name.trim(), role!!, before?.active ?: true, link)
            s.save(SaveUser(opId, s.user.username, nowIso(), user, isNew, created)) { onSaved(login) }
        }
    }) { padding ->
        PageColumn(padding) {
            Panel("Who is it?") {
                Field("Full name", name, { name = it })
                if (isNew) Field(
                    "Username", login, { typed = it.lowercase().trim() }, KeyboardType.Ascii,
                    error = if (taken) "Already used by ${s.db.users[login]?.name}" else if (login.isNotEmpty() && !usable) "Use at least 2 small letters or digits" else null,
                )
                else Fact("Username", login)
            }
            Panel("What can they do?") {
                if (self) Hint("You cannot change your own role. Ask another owner.")
                for (r in Role.entries) Surface(
                    selected = role == r, onClick = { role = r }, enabled = !self, shape = RoundedCornerShape(16.dp),
                    color = if (role == r) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Item(r.label, r.about, Modifier.weight(1f), leading = { IconTile(r.icon, r.tone, 40.dp) }, end = { RadioButton(role == r, null) })
                    }
                }
            }
            if (role == Role.TECHNICIAN) Panel("Technician") {
                Hint("Jobs given to this technician show up on their phone.")
                Picker("Technician list entry", listOf<Technician?>(null) + free, technician, { it?.name ?: "Add as a new technician" }) { technician = it }
                if (technician == null) Field("Phone (optional)", phone, { phone = it }, KeyboardType.Phone)
            }
        }
    }
}
