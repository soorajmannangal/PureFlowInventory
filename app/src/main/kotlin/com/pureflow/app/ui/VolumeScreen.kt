package com.pureflow.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pureflow.app.R
import com.pureflow.core.*
import java.util.Locale

private fun files(n: Int) = if (n == 1) "1 file" else "${"%,d".format(Locale.ENGLISH, n)} files"

@Composable
fun VolumeScreen(s: Session, back: () -> Unit) {
    if (!s.can(Action.RUN_APP)) return Page("Not available", back) { padding -> PageColumn(padding) { Hint("This page is only for the engineering admin.") } }
    val desk = s.storage
    LaunchedEffect(s.db) { desk.loadVolume() }
    val online = desk.volume
    val rows = remember(s.db, online) {
        (DataVolume.rows(s.db.files) + listOfNotNull(online?.takeIf { it.photos > 0 }?.let { VolumeRow("Job photos", it.photos, it.photoBytes) })).sortedByDescending { it.bytes }
    }
    val total = rows.sumOf { it.bytes }
    Page("Data volume", back, "How much is saved in the data repository") { padding ->
        PageColumn(padding) {
            Panel("Whole repository") {
                if (online == null) { if (s.sync.offline || s.sync.accessProblem != null) Hint("Connect to the internet to see this.") else LinearProgressIndicator(Modifier.fillMaxWidth()) }
                else {
                    val used = online.repoKb * 1024L
                    val share = used.toDouble() / DataVolume.ADVISED_BYTES
                    Text(DataVolume.size(used), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                    Meter(share.toFloat(), if (share < 0.7) Tone.GOOD else Tone.WARN)
                    Text("${if (share < 0.001) "Less than 0.1" else String.format(Locale.ENGLISH, "%.1f", share * 100)}% of the 10 GB that GitHub recommends as the most")
                    Hint("This includes every earlier version of every record. GitHub works it out itself and may update it with a delay.")
                }
            }
            Panel("Saved now") {
                Text("${DataVolume.size(total)} in ${files(rows.sumOf { it.files })}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                if (online == null) Hint("Job photos are not counted until this phone is online.")
                val most = rows.maxOfOrNull { it.bytes }?.coerceAtLeast(1) ?: 1
                for (r in rows) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(r.label); Hint(files(r.files)) }
                        Text(DataVolume.size(r.bytes), fontWeight = FontWeight.SemiBold)
                    }
                    Meter(r.bytes / most.toFloat())
                }
            }
            DataVolume.fullestFolder(s.db.files)?.let { (label, n) ->
                val fine = n < DataVolume.ADVISED_FILES * 0.8
                Panel {
                    Item("Fullest folder: $label", "${files(n)}. GitHub recommends at most 3,000 in one folder.", leading = { IconTile(R.drawable.ic_storage, if (fine) Tone.GOOD else Tone.WARN) })
                    if (!fine) Hint("Saving still works, but phones may sync more slowly. Plan to archive old records.")
                }
            }
        }
    }
}
