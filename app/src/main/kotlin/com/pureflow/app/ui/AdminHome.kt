package com.pureflow.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pureflow.app.Health
import com.pureflow.app.R
import com.pureflow.core.*
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val shortDay = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private const val DAYS = 14L

private fun Save.day(): LocalDate = at.atZone(ZoneId.systemDefault()).toLocalDate()
private fun localDay(isoInstant: String): LocalDate = java.time.Instant.parse(isoInstant).atZone(ZoneId.systemDefault()).toLocalDate()

/** Saves people made, without phone reports and messages. */
private fun Health.work(): List<Save> = saves.filter { it.isWork }
private fun seconds(ms: Long) = String.format(Locale.ENGLISH, "%.1f seconds", ms / 1000.0)
private fun Db.recentCrashes(): List<Pair<Device, Crash>> {
    val since = LocalDate.now().minusDays(6)
    return devices.values.flatMap { d -> d.crashes.map { d to it } }.filter { localDay(it.second.at) >= since }.sortedByDescending { it.second.at }
}

@Composable
private fun NotAdmin(back: () -> Unit) = Page("Not available", back) { padding -> PageColumn(padding) { Hint("This page is only for the engineering admin.") } }

/** Loads the history from GitHub when the page opens, and again after every new save. */
@Composable
private fun health(s: Session): Health? {
    LaunchedEffect(s.db) { s.loadHealth() }
    return s.health
}

@Composable
private fun Loading(s: Session) {
    if (s.sync.offline) Hint("Connect to the internet to see this.") else LinearProgressIndicator(Modifier.fillMaxWidth())
}

@Composable
private fun CheckRow(icon: Int, title: String, detail: String, good: Boolean, state: String, onClick: (() -> Unit)? = null) = Item(
    title, detail, leading = { IconTile(icon, if (good) Tone.GOOD else Tone.BAD, 40.dp) },
    end = { if (good) Chip(state, Tone.GOOD, R.drawable.ic_check_circle) else Chip(state, Tone.BAD, R.drawable.ic_warning) }, onClick = onClick,
)

@Composable
fun AdminHome(s: Session, go: (String) -> Unit) {
    val today = LocalDate.now()
    val h = health(s)
    val work = remember(h) { h?.work() }
    val phones = s.db.devices.values
    val crashes = s.db.recentCrashes()
    val activeToday = (phones.filter { localDay(it.lastSeen) == today }.map { it.username } + work.orEmpty().filter { it.day() == today }.map { it.by }).filter { it in s.db.users }.toSet().size
    HomePage(s, go, listOf("People active today" to "$activeToday", "Saves today" to (work?.count { it.day() == today }?.toString() ?: "…"))) {
        QuickGrid(go, listOf(
            Shortcut("Users", R.drawable.ic_groups, "users"), Shortcut("Activity", R.drawable.ic_history, "activity"), Shortcut("Phones", R.drawable.ic_phone_android, "phones"),
        ))
        Panel(onClick = { go("reset") }) {
            if (s.db.settings.testMode) Item("Test mode is on", "Reset to zero before the shop goes live", leading = { IconTile(R.drawable.ic_science, Tone.WARN) }, end = { Chevron() })
            else Item("The shop is live", "Test mode and reset", leading = { IconTile(R.drawable.ic_rocket_launch, Tone.GOOD) }, end = { Chevron() })
        }
        Panel("App health") {
            CheckRow(R.drawable.ic_cloud_done, "GitHub connection", s.sync.syncMs?.let { "Last sync took ${seconds(it)}" } ?: "No sync yet", !s.sync.offline && s.sync.accessProblem == null, if (s.sync.offline || s.sync.accessProblem != null) "Down" else "Working")
            CheckRow(R.drawable.ic_bug_report, "Crashes", "Last 7 days, all phones", crashes.isEmpty(), if (crashes.isEmpty()) "None" else "${crashes.size}") { go("phones") }
            val newest = h?.latest?.versionCode
            val old = if (newest == null) 0 else phones.count { it.versionCode < newest }
            CheckRow(R.drawable.ic_system_update, "Phones up to date", h?.latest?.let { "Newest version is ${it.versionName}" } ?: "", old == 0, if (old == 0) "All" else "$old behind") { go("phones") }
            CheckRow(R.drawable.ic_storage, "Data files", "${s.db.files.size} files" + (h?.let { ", ${it.usage.sizeKb / 1024} MB on GitHub" } ?: ""), s.db.unreadable.isEmpty(), if (s.db.unreadable.isEmpty()) "Healthy" else "${s.db.unreadable.size} damaged")
            if (h != null) {
                val share = h.usage.left.toFloat() / h.usage.limit
                CheckRow(R.drawable.ic_speed, "GitHub requests left", "${"%,d".format(Locale.ENGLISH, h.usage.left)} of ${"%,d".format(Locale.ENGLISH, h.usage.limit)} this hour", share > 0.2f, if (share > 0.2f) "Plenty" else "Low")
            }
        }
        Panel("Saves per day", action = "Activity", onAction = { go("activity") }) {
            if (work == null) Loading(s) else ColumnChart(remember(work, today) {
                val perDay = work.groupingBy { it.day() }.eachCount()
                (DAYS - 1 downTo 0).map { today.minusDays(it) }.map { d ->
                    val n = perDay[d] ?: 0
                    ChartColumn(d.format(shortDay), n.toLong(), "${d.format(shortDay)}: " + if (n == 1) "1 save" else "$n saves")
                }
            }, empty = "No saves in the last $DAYS days.")
        }
        Panel("Who uses PureFlow") {
            Hint("Saves in the last $DAYS days")
            val counts = work.orEmpty().groupingBy { it.by }.eachCount()
            val people = s.db.users.values.filter { it.active }.sortedByDescending { counts[it.username] ?: 0 }
            val most = maxOf(counts.values.maxOrNull() ?: 0, 1)
            for (u in people.take(6)) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Item(u.name, u.title + lastSeen(s.db, u.username)?.let { ", last used ${ago(it.toString()).lowercase()}" }.orEmpty(), leading = { Avatar(u.name, 40.dp, s.db.profile(u.username).photo) }, end = {
                    Text("${counts[u.username] ?: 0}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }) { go("user/${u.username}") }
                Meter((counts[u.username] ?: 0) / most.toFloat())
            }
        }
    }
}

/** The last day one of this person's phones reported, or null if none has. */
fun lastSeen(db: Db, username: String): LocalDate? = db.devices.values.filter { it.username == username }.maxOfOrNull { localDay(it.lastSeen) }

@Composable
fun ActivityScreen(s: Session, back: (() -> Unit)?) {
    if (!s.can(Action.RUN_APP)) return NotAdmin(back ?: {})
    val h = health(s)
    var who by remember { mutableStateOf<String?>(null) }
    val work = remember(h) { h?.work().orEmpty() }
    val people = remember(work) { work.map { it.by }.distinct() }
    Page("Activity", back, "Every save in the last $DAYS days") { padding ->
        PageList(padding) {
            if (h == null) item { Loading(s) }
            else item { Choices(listOf<String?>(null) + people, who, { p -> if (p == null) "Everyone (${work.size})" else "${s.db.personName(p, s.user)} (${work.count { it.by == p }})" }) { who = it } }
            val shown = work.filter { who == null || it.by == who }
            if (h != null && shown.isEmpty()) item { Empty(R.drawable.ic_history, "Nothing yet", "Saves show up here as people work.") }
            items(shown) { save ->
                Panel { Item(save.what, "${s.db.personName(save.by, s.user)}, ${time(save.at.toString())}", leading = { Avatar(s.db.personName(save.by, s.user), 40.dp, s.db.profile(save.by).photo) }) }
            }
        }
    }
}

@Composable
fun PhonesScreen(s: Session, back: () -> Unit) {
    if (!s.can(Action.RUN_APP)) return NotAdmin(back)
    val newest = health(s)?.latest
    val phones = s.db.devices.values.sortedByDescending { it.lastSeen }
    Page("Phones", back, "Each phone reports once a day") { padding ->
        PageList(padding) {
            if (phones.isEmpty()) item { Empty(R.drawable.ic_phone_android, "No reports yet", "A phone shows up here after it is updated to version 2.4 and opened while online.") }
            items(phones, key = { it.id }) { d ->
                val name = s.db.personName(d.username, s.user)
                Panel {
                    Item(name, "${d.model}, Android ${d.android}", leading = { Avatar(name, 48.dp, s.db.profile(d.username).photo) }, chips = {
                        if (newest != null && d.versionCode < newest.versionCode) Chip("Version ${d.version}, old", Tone.WARN, R.drawable.ic_system_update) else Chip("Version ${d.version}", Tone.GOOD, R.drawable.ic_check_circle)
                        d.syncMs?.let { Chip("Sync ${seconds(it)}", Tone.QUIET, R.drawable.ic_speed) }
                        if (d.crashes.isNotEmpty()) Chip(if (d.crashes.size == 1) "1 crash" else "${d.crashes.size} crashes", Tone.BAD, R.drawable.ic_bug_report)
                    })
                    Hint("Last report ${time(d.lastSeen)}")
                    d.crashes.firstOrNull()?.let {
                        Surface(shape = FieldShape, color = MaterialTheme.colorScheme.surfaceContainer) {
                            Text("${time(it.at)}, version ${it.version}\n${it.where}", Modifier.fillMaxWidth().padding(12.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ResetScreen(s: Session, back: () -> Unit) {
    if (!s.can(Action.RUN_APP)) return NotAdmin(back)
    var lists by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    val db = s.db
    val test = db.settings.testMode
    Page("Test mode and reset", back) { padding ->
        PageColumn(padding) {
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Item(
                        if (test) "Test mode is on" else "The shop is live", if (test) "Only you can see this. The others notice no difference." else "Reset is switched off to protect the real data.",
                        Modifier.weight(1f), leading = { if (test) IconTile(R.drawable.ic_science, Tone.WARN) else IconTile(R.drawable.ic_rocket_launch, Tone.GOOD) },
                    )
                    Switch(test, { s.save(SetTestMode(newId(), s.user.username, nowIso(), it)) {} }, enabled = !s.busy)
                }
            }
            if (!test) return@PageColumn Hint("Turn test mode on only while you are trying things out.")
            Panel("Reset to zero") {
                Hint("This clears everything entered during the test:")
                for ((label, n) in listOf(
                    "Customers" to db.customers.size, "Service requests" to db.requests.size, "Invoices" to db.invoices.size,
                    "Sale inquiries" to db.inquiries.size, "Stock movements" to db.movements.size, "Messages" to db.chats.values.sumOf { it.messages.size },
                )) Row { Text(label, Modifier.weight(1f)); Text("$n", fontWeight = FontWeight.SemiBold) }
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("Also clear the lists"); Hint("Parts, brands, models, and technicians without a login") }
                    Switch(lists, { lists = it })
                }
                Item("Stays", "Users, passwords, profiles and work types." + if (lists) "" else " Parts stay too, with 0 in stock, ready for the real quantities.", leading = { IconTile(R.drawable.ic_verified_user, Tone.GOOD, 40.dp) })
                val blocked = when {
                    s.sync.offline || s.sync.accessProblem != null -> "Connect to the internet first"
                    s.sync.pending.isNotEmpty() -> "Wait until everything has synced"
                    else -> null
                }
                if (blocked != null) Hint(blocked)
                Button({ asking = true }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = blocked == null && !s.busy, colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError)) { Text("Reset to zero") }
            }
            Hint("After the reset, enter the real stock, then switch test mode off to go live.")
        }
    }
    if (asking) {
        val opId = remember { newId() }
        var word by remember { mutableStateOf("") }
        FormDialog("Reset everything to zero?", "Reset now", word.trim().equals("RESET", true) && !s.busy, { asking = false }, {
            asking = false
            s.save(ResetData(opId, s.user.username, nowIso(), lists)) {}
        }, dismiss = "Go back") {
            Text("All phones lose the test data the next time they sync. It cannot be undone in the app.")
            Field("Type RESET to confirm", word, { word = it })
        }
    }
}
