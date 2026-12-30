package com.pureflow.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.pureflow.app.Health
import com.pureflow.app.R
import com.pureflow.core.*
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

internal const val DAYS = 14L

internal fun Save.day(): LocalDate = at.atZone(ZoneId.systemDefault()).toLocalDate()
internal fun localDay(isoInstant: String): LocalDate = java.time.Instant.parse(isoInstant).atZone(ZoneId.systemDefault()).toLocalDate()

/** Saves people made, without phone reports and messages. */
internal fun Health.work(): List<Save> = saves.filter { it.isWork }
internal fun seconds(ms: Long) = String.format(Locale.ENGLISH, "%.1f seconds", ms / 1000.0)
internal fun Db.recentCrashes(): List<Pair<Device, Crash>> {
    val since = LocalDate.now().minusDays(6)
    return devices.values.flatMap { d -> d.crashes.map { d to it } }.filter { localDay(it.second.at) >= since }.sortedByDescending { it.second.at }
}

@Composable
private fun NotAdmin(back: () -> Unit) = Page("Not available", back) { padding -> PageColumn(padding) { Hint("This page is only for the engineering admin.") } }

/** Loads the history from GitHub when the page opens, and again after every new save. */
@Composable
internal fun health(s: Session): Health? {
    LaunchedEffect(s.db) { s.loadHealth() }
    return s.health
}

@Composable
internal fun Loading(s: Session) {
    if (s.sync.offline) Hint("Connect to the internet to see this.") else LinearProgressIndicator(Modifier.fillMaxWidth())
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
                Panel { Item(save.what, "${s.db.personName(save.by, s.user)}, ${time(save.at.toString())}" + save.helper?.let { ", done by ${s.db.personName(it, s.user)}" }.orEmpty(), leading = { Avatar(s.db.personName(save.by, s.user), 40.dp, s.db.profile(save.by).photo) }) }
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
