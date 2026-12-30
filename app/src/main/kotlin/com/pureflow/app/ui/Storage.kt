package com.pureflow.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pureflow.app.R
import com.pureflow.core.*

/** Whether anything still reaches the repository the data has left. */
sealed interface OldPlace {
    /** The old key was deleted, so no phone can use it any more. */
    data object Closed : OldPlace
    data class Open(val repo: String, val late: List<Save>) : OldPlace
}

/** What the data storage page can do. Only the engineering admin's phone uses it. */
class StorageDesk(
    val repo: String = "",
    /** What is happening right now, or null. */
    val working: String? = null,
    val problem: String? = null,
    val oldPlace: OldPlace? = null,
    val checkOldPlace: () -> Unit = {},
    val move: (repo: String, key: String, phones: List<Device>, onDone: () -> Unit) -> Unit = { _, _, _, _ -> },
    val backup: () -> Unit = {},
    val backups: BackupState = BackupState(),
    val loadBackups: () -> Unit = {},
    val backUpNow: () -> Unit = {},
    val setBackupPlace: (repo: String, key: String) -> Unit = { _, _ -> },
    val forgetBackupPlace: () -> Unit = {},
    val restoreKept: (String) -> Unit = {},
    val restoreNight: (Version) -> Unit = {},
    val restoreFile: () -> Unit = {},
    val volume: OnlineVolume? = null,
    val loadVolume: () -> Unit = {},
)

/** [repo] is null while backups stay on this phone only. [kept] are the names of the copies here, [nights] those in the repository. */
class BackupState(
    val repo: String? = null, val at: String? = null, val problem: String? = null, val working: String? = null,
    val kept: List<String> = emptyList(), val nights: List<Version> = emptyList(),
)

/** Phones of people who can still sign in. The key must not reach anyone else. */
private fun Db.phonesInUse() = devices.values.filter { users[it.username]?.active == true }.sortedByDescending { it.lastSeen }

@Composable
fun StorageScreen(s: Session, back: () -> Unit) {
    if (!s.can(Action.RUN_APP)) return Page("Not available", back) { padding -> PageColumn(padding) { Hint("This page is only for the engineering admin.") } }
    val desk = s.storage
    var changing by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<Change?>(null) }
    NoScreenshots()
    LaunchedEffect(desk.repo) { desk.checkOldPlace(); desk.loadBackups() }
    Page("Data storage", back, "Only you can see this page") { padding ->
        PageColumn(padding) {
            Panel {
                Item(desk.repo, "${s.db.files.size} files. All phones save here.", leading = { IconTile(R.drawable.ic_storage) })
                OutlinedButton(desk.backup, Modifier.fillMaxWidth()) { Ic(R.drawable.ic_share, 18.dp); Spacer(Modifier.width(8.dp)); Text("Export backup") }
                Hint("A zip file with everything, including customers. Keep it private.")
            }
            BackupPanel(desk)
            s.db.move?.let { MoveProgress(s, it) }
            when (val old = desk.oldPlace) {
                null -> Unit
                OldPlace.Closed -> Panel { Item("The old storage is closed", "Its key no longer works, so nothing can be saved there.", leading = { IconTile(R.drawable.ic_lock, Tone.GOOD) }) }
                is OldPlace.Open -> Panel("Old storage") {
                    Item(old.repo, "When all phones have moved, delete the old key on GitHub. Keep the repository as an archive.", leading = { IconTile(R.drawable.ic_lock_open, Tone.WARN) })
                    if (old.late.isEmpty()) Hint("Nothing has been saved there since the move.")
                    else {
                        Text("${old.late.size} saved there after the move", color = Tone.BAD.strong(), fontWeight = FontWeight.SemiBold)
                        Hint("These came from a phone with an old version. Enter them again.")
                        for (save in old.late.take(10)) Item(save.what, "${s.db.personName(save.by, s.user)}, ${time(save.at.toString())}")
                    }
                }
            }
            if (!changing) FilledTonalButton({ changing = true }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Move the data or replace the key") }
            else ChangeStorage(s, { asking = it }) { changing = false }
        }
    }
    asking?.let { c ->
        ConfirmDialog(
            if (c.keyOnly) "Replace the key?" else "Move the data to ${c.repo}?",
            if (c.keyOnly) "The phones switch to the new key by themselves. Delete the old key on GitHub after all of them have changed over."
            else "Everything is copied and compared first. Then the phones switch by themselves. The old repository stays as it is.",
            if (c.keyOnly) "Replace" else "Move", { asking = null },
        ) { asking = null; desk.move(c.repo, c.key, c.phones) { changing = false } }
    }
}

private class Restore(val name: String, val start: () -> Unit)

@Composable
private fun BackupPanel(desk: StorageDesk) {
    val b = desk.backups
    val context = LocalContext.current
    var placing by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<Restore?>(null) }
    Panel("Nightly backup") {
        Item(
            b.at?.let { "Last backup ${time(it)}" } ?: "No backup yet", if (b.repo == null) "Kept on this phone only, the last 10 days" else "Kept on this phone and in ${b.repo}",
            leading = { IconTile(R.drawable.ic_history, if (b.problem != null) Tone.BAD else if (b.at == null) Tone.WARN else Tone.GOOD) },
        )
        b.problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (b.working != null) { Text(b.working); LinearProgressIndicator(Modifier.fillMaxWidth()); return@Panel }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(desk.backUpNow, Modifier.weight(1f)) { Text("Back up now") }
            OutlinedButton({ choosing = !choosing }, Modifier.weight(1f)) { Text("Restore") }
        }
        if (b.repo == null) {
            Hint("If this phone is lost, its copies are lost too. Add a second private repository, best in another GitHub account.")
            TextButton({ placing = !placing }, Modifier.fillMaxWidth()) { Text("Add a backup repository") }
        } else TextButton(desk.forgetBackupPlace, Modifier.fillMaxWidth()) { Text("Stop using ${b.repo}") }
        if (placing && b.repo == null) {
            var repo by remember { mutableStateOf("") }
            var key by remember { mutableStateOf("") }
            val name = Address.repoName(repo)
            OutlinedButton({ context.openInBrowser(NEW_KEY_PAGE) }, Modifier.fillMaxWidth()) { Text("New key on GitHub") }
            Field("Backup repository (account/name)", repo, { repo = it }, KeyboardType.Uri, error = "Enter it as account/name".takeIf { repo.isNotBlank() && name == null })
            PasswordField("Key for the backup repository", key) { key = it }
            Button({ desk.setBackupPlace(name!!, key.trim()) }, Modifier.fillMaxWidth(), enabled = name != null && key.isNotBlank()) { Text("Save and back up") }
        }
        if (choosing) {
            Hint("Choose the day to go back to. Everything saved after it is undone.")
            for (n in b.nights.take(10)) Item(time(n.at.toString()), "From ${b.repo}", leading = { IconTile(R.drawable.ic_storage, Tone.QUIET, 36.dp) }) { asking = Restore(time(n.at.toString())) { desk.restoreNight(n) } }
            for (n in b.kept) Item(n, "From this phone", leading = { IconTile(R.drawable.ic_phone_android, Tone.QUIET, 36.dp) }) { asking = Restore(n) { desk.restoreKept(n) } }
            OutlinedButton(desk.restoreFile, Modifier.fillMaxWidth()) { Text("Choose an exported file") }
        }
    }
    asking?.let { r ->
        var word by remember { mutableStateOf("") }
        FormDialog("Restore ${r.name}?", "Restore now", word.trim().equals("RESTORE", ignoreCase = true), { asking = null }, { asking = null; choosing = false; r.start() }) {
            Text("Customers, requests, invoices, payments and stock go back to that day for everyone. Users, phones and app settings stay as they are. Today's data is kept on this phone first.")
            Field("Type RESTORE to confirm", word, { word = it })
        }
    }
}

@Composable
private fun MoveProgress(s: Session, move: Move) = Panel("Last change") {
    val phones = s.db.phonesInUse().filter { it.id in move.to }
    val there = phones.count { it.moveId == move.id }
    Item(
        if (there == phones.size) "All phones have changed over" else "$there of ${phones.size} phones have changed over", time(move.at),
        leading = { if (there == phones.size) IconTile(R.drawable.ic_check_circle, Tone.GOOD) else IconTile(R.drawable.ic_sync, Tone.WARN) },
    )
    for (d in phones.filter { it.moveId != move.id }) Item(s.db.personName(d.username, s.user), "${d.model}. Changes when PureFlow is next opened online.", leading = { IconTile(R.drawable.ic_phone_android, Tone.QUIET, 40.dp) })
}

private class Change(val repo: String, val key: String, val phones: List<Device>, val keyOnly: Boolean)

@Composable
private fun ChangeStorage(s: Session, ask: (Change) -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    val desk = s.storage
    var repo by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var left by remember { mutableStateOf(emptySet<String>()) }
    val name = Address.repoName(repo)
    val sameRepo = name.equals(desk.repo, ignoreCase = true)
    val phones = s.db.phonesInUse()
    val unready = phones.filter { it.publicKey == null && it.id !in left }

    Panel("1. Prepare on GitHub") {
        Hint("Sign in to the GitHub account that will hold the data. Create an empty private repository there, then make a key for only that repository. To replace only the key, make a new key for the current repository.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ context.openInBrowser("https://github.com/new?name=pureflow-data&visibility=private") }, Modifier.weight(1f)) { Text("New repository") }
            OutlinedButton({ context.openInBrowser(NEW_KEY_PAGE) }, Modifier.weight(1f)) { Text("New key") }
        }
        TextButton({ context.copyLink(NEW_KEY_PAGE) }, Modifier.fillMaxWidth()) { Text("Copy the key link instead") }
        Field("Repository (account/name)", repo, { repo = it }, KeyboardType.Uri, error = "Enter it as account/name".takeIf { repo.isNotBlank() && name == null })
        PasswordField("GitHub key", key) { key = it }
    }
    Panel("2. Check the phones") {
        Hint("Phones that are switched on here follow by themselves. A phone that is switched off here needs a new setup code. Switch off lost phones and old entries.")
        for (d in phones) {
            val ready = d.publicKey != null
            Row(verticalAlignment = Alignment.CenterVertically) {
                Item(s.db.personName(d.username, s.user), "${d.model}, last seen ${ago(java.time.Instant.parse(d.lastSeen).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()).lowercase()}", Modifier.weight(1f), chips = {
                    if (ready) Chip("Ready", Tone.GOOD, R.drawable.ic_check_circle) else Chip("Version ${d.version}, update first", Tone.WARN, R.drawable.ic_system_update)
                })
                Switch(d.id !in left, { left = if (it) left - d.id else left + d.id })
            }
        }
        val silent = s.db.users.values.filter { u -> u.active && phones.none { it.username == u.username } }
        if (silent.isNotEmpty()) Hint("No phone has reported for ${silent.joinToString { it.name }}. If they use PureFlow, update and open it on their phone first.")
    }
    Panel(if (sameRepo) "3. Replace the key" else "3. Move") {
        val missing = when {
            name == null -> "Enter the repository"
            key.isBlank() -> "Enter the GitHub key"
            unready.isNotEmpty() -> "Update PureFlow on ${unready.joinToString { "${s.db.personName(it.username, s.user)}'s ${it.model}" }}, open it once, or switch it off above"
            s.sync.offline || s.sync.accessProblem != null -> "Connect to the internet first"
            s.sync.pending.isNotEmpty() -> "Wait until everything on this phone has synced"
            else -> null
        }
        desk.problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (desk.working != null) {
            Text(desk.working); LinearProgressIndicator(Modifier.fillMaxWidth()); Hint("Keep PureFlow open.")
        } else {
            SaveButton(if (sameRepo) "Replace key on all phones" else "Move the data", s, missing) { ask(Change(name!!, key.trim(), phones.filter { it.id !in left && it.publicKey != null }, sameRepo)) }
            TextButton(close, Modifier.fillMaxWidth()) { Text("Cancel") }
        }
    }
}
