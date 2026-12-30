package com.pureflow.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
fun RoleChip(u: User) = if (u.admin) Chip(u.title, Tone.BAD, R.drawable.ic_shield) else Chip(u.role.label, u.role.tone, u.role.icon)

@Composable
private fun AdminOwnerChip(s: Session, u: User) { if (s.user.admin && s.db.adminOwner == u.username) Chip("Admin owner", Tone.WARN, R.drawable.ic_verified_user) }

@Composable
private fun StateChip(u: User) = when {
    !u.active -> Chip("Deactivated", Tone.BAD, R.drawable.ic_block)
    u.password == null -> Chip("No password yet", Tone.WARN, R.drawable.ic_schedule)
    else -> Chip("Active", Tone.GOOD, R.drawable.ic_check_circle)
}

@Composable
private fun OwnersOnly(back: () -> Unit) = Page("Users", back) { padding -> PageColumn(padding) { Hint("Only owners can manage users.") } }

@Composable
fun UsersScreen(s: Session, go: (String) -> Unit, back: (() -> Unit)?) {
    if (!s.can(Action.MANAGE_USERS)) return OwnersOnly(back ?: {})
    val people = remember(s.db, s.user) { s.db.users.values.filter { s.user.canSee(it) }.sortedBy { it.name.lowercase() } }
    val active = people.filter { it.active }
    val waiting = active.filter { it.password == null }
    val ready = active - waiting.toSet()
    Page(if (s.user.admin) "Users" else "Your staff", back, "${ready.size} using PureFlow, ${waiting.size} waiting to start") { padding ->
        PageList(padding) {
            item {
                Panel("Add someone") {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (r in listOf(Role.ACCOUNTANT, Role.TECHNICIAN, Role.OWNER)) Surface(
                            { go("user/new?role=$r") }, Modifier.weight(1f).semantics { contentDescription = "Add ${r.label.lowercase()}" }, shape = RoundedCornerShape(16.dp), color = r.tone.soft(), contentColor = r.tone.strong(),
                        ) {
                            Column(Modifier.padding(6.dp, 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                                Ic(r.icon, 28.dp)
                                Text(r.label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                            }
                        }
                    }
                }
            }
            if (waiting.isNotEmpty()) item("waiting") { Heading("Waiting to start") }
            items(waiting, key = { it.username }) { u ->
                Panel {
                    PersonItem(s, u) { go("user/${u.username}") }
                    Button({ go("setup-code/${u.username}") }, Modifier.fillMaxWidth()) {
                        Ic(R.drawable.ic_send, 18.dp); Spacer(Modifier.width(8.dp)); Text("Send setup code")
                    }
                }
            }
            val groups = listOf("Engineering admin" to ready.filter { it.admin }) +
                listOf(Role.OWNER to "Owners", Role.ACCOUNTANT to "Accountants", Role.TECHNICIAN to "Technicians").map { (r, title) -> title to ready.filter { it.role == r && !it.admin } } +
                ("Deactivated" to people.filter { !it.active })
            for ((title, list) in groups) if (list.isNotEmpty()) {
                item(title) { Heading("$title (${list.size})") }
                items(list, key = { it.username }) { u -> Panel(onClick = { go("user/${u.username}") }) { PersonItem(s, u, null) } }
            }
        }
    }
}

@Composable
private fun PersonItem(s: Session, u: User, onClick: (() -> Unit)?) {
    val p = s.db.profile(u.username)
    Item(
        u.name + if (u.username == s.user.username) " (you)" else "", p.phone.ifBlank { "Username ${u.username}" }, leading = { Avatar(u.name, 56.dp, p.photo) },
        end = { if (p.phone.isNotBlank() && u.username != s.user.username) CallButton(p.phone) else Chevron() },
        chips = {
            RoleChip(u); AdminOwnerChip(s, u)
            if (!u.active || u.password == null) StateChip(u)
            else {
                ProfileChip(p)
                lastSeen(s.db, u.username)?.let { Chip("Used ${ago(it.toString()).lowercase()}", Tone.QUIET, R.drawable.ic_phone_android) }
            }
        },
        onClick = onClick,
    )
}

private enum class Ask { RESET, DEACTIVATE, DELETE, ADMIN_OWNER }

@Composable
fun UserScreen(s: Session, username: String, go: (String) -> Unit, back: () -> Unit) {
    if (!s.can(Action.MANAGE_USERS)) return OwnersOnly(back)
    val u = s.db.users[username]?.takeIf { s.user.canSee(it) }
    val self = username == s.user.username
    val removes = s.user.canRemoveUsers(s.db)
    val changes = u != null && s.user.canChangeLogin(u, s.db)
    val adminOwner = s.db.users[s.db.adminOwner]
    val isAdminOwner = adminOwner?.username == username
    var ask by remember { mutableStateOf<Ask?>(null) }
    fun save(change: User) = s.save(SaveUser(newId(), s.user.username, nowIso(), change, false)) {}
    Page("User", back, actions = { if (changes) IconButton({ go("user/$username/edit") }) { Ic(R.drawable.ic_edit, label = "Edit user") } }) { padding ->
        PageColumn(padding) {
            if (u == null) return@PageColumn Hint("User not found.")
            Panel {
                Item(u.name, "Username ${u.username}", leading = { Avatar(u.name, 64.dp, s.db.profile(u.username).photo) }, chips = { RoleChip(u); AdminOwnerChip(s, u); StateChip(u) })
                Hint(if (u.admin) "Runs the app itself. Full access, and not shown to the shop's owners and staff." else u.role.about)
            }
            Panel {
                val p = s.db.profile(username)
                Item("Profile and ID card", p.phone.ifBlank { "No phone number yet" }, leading = { IconTile(R.drawable.ic_badge, Tone.VIOLET) }, end = { Chevron() }, chips = { ProfileChip(p) }) { go("profile/$username") }
            }
            s.db.technicians[u.technicianId]?.let { t ->
                Panel("Technician") { Item(t.name, t.phone, leading = { IconTile(R.drawable.ic_engineering, Tone.GOOD) }, end = { Chevron() }) { go("technician/${t.id}") } }
            }
            if (s.helper == null && s.db.canMessage(s.user, u)) Panel {
                Item("Send a message", "", leading = { IconTile(R.drawable.ic_chat, Tone.GOOD) }, end = { Chevron() }) { go("chat/$username") }
            }
            if (u.active && !self) Panel("Their work") {
                if (u.role != Role.OWNER) Item("Performance", "Results, open jobs and latest work", leading = { IconTile(R.drawable.ic_insights, Tone.GOOD) }, end = { Chevron() }) { go("team/$username") }
                if (!u.admin) Item(if (s.user.admin) "Work as ${u.name}" else "See their home page", if (s.user.admin) "Open their PureFlow and do everything they can" else "What ${u.name} sees when opening PureFlow", leading = { IconTile(R.drawable.ic_visibility) }, end = { Chevron() }) { go("view-home/$username") }
            }
            if (s.user.admin && u.isShopOwner) Panel("Admin owner") {
                Hint(when {
                    isAdminOwner -> "${u.name} is the only owner who can delete or deactivate users. The other owners are not told."
                    adminOwner != null -> "${adminOwner.name} is the admin owner now. There can be only one."
                    else -> "The admin owner is the only owner who can delete or deactivate users. Nobody is chosen yet, so only you can."
                })
                if (isAdminOwner) OutlinedButton({ ask = Ask.ADMIN_OWNER }, Modifier.fillMaxWidth(), enabled = !s.busy) { Text("Remove as admin owner") }
                else Button({ ask = Ask.ADMIN_OWNER }, Modifier.fillMaxWidth(), enabled = !s.busy) { Text("Make admin owner") }
            }
            if (u.active) Panel("Access") {
                Item("Set up their phone", if (u.password == null) "Send or show their setup code" else "For a new or changed phone", leading = { IconTile(R.drawable.ic_qr_code_2) }, end = { Chevron() }) {
                    go("setup-code/$username")
                }
                if (self && s.helper != null) Unit
                else if (self) Item("Change your password", "", leading = { IconTile(R.drawable.ic_lock_reset) }, end = { Chevron() }) { go("password") }
                else if (u.password != null && changes) Item("Reset password", "They choose a new one when they next open the app", leading = { IconTile(R.drawable.ic_lock_reset) }, end = { Chevron() }) { ask = Ask.RESET }
            }
            if (self) return@PageColumn Hint("This is your own login. You cannot change your own role.")
            if (u.active) { if (removes) OutlinedButton({ ask = Ask.DEACTIVATE }, Modifier.fillMaxWidth(), enabled = !s.busy, colors = ButtonDefaults.outlinedButtonColors(contentColor = Tone.BAD.strong())) {
                Text("Deactivate user")
            } } else {
                Panel { Hint("This login is switched off. Old requests and invoices keep the name. If you do not trust them with the shop's data, ask PureFlow support to replace the access key.") }
                if (removes) Button({ save(u.copy(active = true)) }, Modifier.fillMaxWidth(), enabled = !s.busy) { Text("Activate again") }
            }
            if (removes) TextButton({ ask = Ask.DELETE }, Modifier.fillMaxWidth(), enabled = !s.busy, colors = ButtonDefaults.textButtonColors(contentColor = Tone.BAD.strong())) {
                Ic(R.drawable.ic_delete, 18.dp); Spacer(Modifier.width(8.dp)); Text("Delete user")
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
        Ask.ADMIN_OWNER -> if (u != null) ConfirmDialog(
            if (isAdminOwner) "Remove ${u.name} as admin owner?" else "Make ${u.name} the admin owner?",
            if (isAdminOwner) "${u.name} stays an owner. Until you choose someone else, only you can delete or deactivate users."
            else "${u.name} can delete and deactivate staff and other owners." + (adminOwner?.let { " ${it.name} can no longer do that." } ?: " Other owners cannot."),
            if (isAdminOwner) "Remove" else "Make admin owner", { ask = null },
        ) { ask = null; s.save(SetAdminOwner(newId(), s.user.username, nowIso(), if (isAdminOwner) null else username)) {} }
        Ask.DELETE -> if (u != null) {
            val jobs = s.db.requests.values.count { u.technicianId != null && it.technicianId == u.technicianId && it.status == RequestStatus.PLACED }
            val lastOwner = u.role == Role.OWNER && !u.admin && s.db.users.values.none { it.active && it.role == Role.OWNER && !it.admin && it.username != username }
            ConfirmDialog("Delete ${u.name}?", listOfNotNull(
                "Their login, profile and ID card are removed, and PureFlow locks on their phone. This cannot be undone.",
                "Requests, invoices and messages keep their name.",
                if (jobs == 0) null else if (jobs == 1) "1 open job goes back to Not assigned." else "$jobs open jobs go back to Not assigned.",
                "This is the shop's last owner. Only you could add a new one.".takeIf { lastOwner },
                "They are the admin owner. Choose a new one afterwards, or only you can remove users.".takeIf { isAdminOwner },
            ).joinToString("\n\n"), "Delete", { ask = null }) {
                ask = null
                s.save(DeleteUser(newId(), s.user.username, nowIso(), username, u.name), back)
            }
        }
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
fun UserFormScreen(s: Session, username: String?, newRole: String?, technicianId: String?, back: () -> Unit, onSaved: (username: String) -> Unit) {
    if (!s.can(Action.MANAGE_USERS)) return OwnersOnly(back)
    val opId = remember { newId() }
    val before = s.db.users[username]
    if (before != null && !s.user.canChangeLogin(before, s.db)) return OwnersOnly(back)
    val isNew = username == null
    val start = remember { s.db.technicians[before?.technicianId ?: technicianId] }
    var name by remember { mutableStateOf(before?.name ?: start?.name ?: "") }
    var typed by remember { mutableStateOf<String?>(null) }
    var role by remember { mutableStateOf(before?.role ?: if (start != null) Role.TECHNICIAN else Role.entries.firstOrNull { it.name == newRole }) }
    var technician by remember { mutableStateOf(start) }
    var phone by remember { mutableStateOf("") }
    val self = username == s.user.username
    val used = s.db.users.keys + s.db.formerUsers.keys
    val login = username ?: typed ?: suggestUsername(name, used)
    val taken = isNew && login in used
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
            val user = User(login, name.trim(), role!!, before?.active ?: true, link, admin = before?.admin ?: false)
            s.save(SaveUser(opId, s.user.username, nowIso(), user, isNew, created)) { onSaved(login) }
        }
    }) { padding ->
        PageColumn(padding) {
            Panel("Who is it?") {
                Field("Full name", name, { name = it })
                if (isNew) Field(
                    "Username", login, { typed = it.lowercase().trim() }, KeyboardType.Ascii,
                    error = if (taken) "This username is already used" else if (login.isNotEmpty() && !usable) "Use at least 2 small letters or digits" else null,
                )
                else Fact("Username", login)
            }
            Panel("What can they do?") {
                if (self && !s.user.admin) Hint("You cannot change your own role.")
                if (before?.admin == true) Hint("Engineering admin, with full access.") else for (r in Role.entries) Surface(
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
