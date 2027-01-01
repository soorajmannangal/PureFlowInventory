package com.pureflow.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pureflow.app.R
import com.pureflow.core.*
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val clockFormat = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
fun clock(time: String): String = LocalTime.parse(time).format(clockFormat)
/** Every half hour of the working day. */
private val SLOTS: List<String?> = listOf<String?>(null) + (0..26).map { LocalTime.of(7, 0).plusMinutes(30L * it).toString() }

fun visitWhen(j: Job): String? = j.date?.let { d ->
    val name = when (daysFromToday(d)) { 0L -> "Today"; 1L -> "Tomorrow"; else -> day(d) }
    if (j.time == null) name else "$name, ${clock(j.time!!)}"
}

@Composable
fun VisitChips(j: Job) {
    visitWhen(j)?.let { Chip(it, if (daysFromToday(j.date!!) < 0) Tone.BAD else Tone.WATER, R.drawable.ic_schedule) }
    when (j.status) {
        JobStatus.WAITING -> Unit
        JobStatus.ON_THE_WAY -> Chip(j.status.label, Tone.GOOD, R.drawable.ic_engineering)
        JobStatus.NOT_HOME, JobStatus.WAITING_PART -> Chip(j.status.label, Tone.WARN, R.drawable.ic_warning)
    }
}

@Composable
fun VisitFields(date: LocalDate?, time: String?, onChange: (LocalDate?, String?) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Plan the visit", Modifier.weight(1f)); Switch(date != null, { onChange(if (it) LocalDate.now() else null, null) })
    }
    if (date != null) {
        DateField("Visit on", date, Modifier.fillMaxWidth()) { onChange(it, time) }
        Picker("Time", SLOTS, time, { it?.let(::clock) ?: "Any time" }) { onChange(date, it) }
    }
}

@Composable
fun VisitPanel(s: Session, r: ServiceRequest) {
    val context = LocalContext.current
    val job = s.db.job(r.id)
    val open = r.status == RequestStatus.PLACED
    if (!open && job.at.isEmpty()) return
    var editing by remember { mutableStateOf(false) }
    val may = s.user.canUpdateJob(r)
    fun set(status: JobStatus) = s.save(UpdateJob(newId(), s.user.username, nowIso(), r.id, job.date, job.time, status, job.note)) {}
    Panel("Visit", action = if (open && may) "Change" else null, onAction = { editing = true }) {
        Item(visitWhen(job) ?: "No day planned yet", job.note, leading = { IconTile(R.drawable.ic_calendar_month) }, chips = if (!open || job.status == JobStatus.WAITING) null else ({ VisitChips(job.copy(date = null)) }))
        if (open && may) {
            if (job.status != JobStatus.ON_THE_WAY) FilledTonalButton({ set(JobStatus.ON_THE_WAY) }, Modifier.fillMaxWidth(), enabled = !s.busy) { Text("On the way") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ set(JobStatus.NOT_HOME) }, Modifier.weight(1f), enabled = !s.busy && job.status != JobStatus.NOT_HOME, contentPadding = PaddingValues(8.dp)) { Text("Customer not home") }
                OutlinedButton({ set(JobStatus.WAITING_PART) }, Modifier.weight(1f), enabled = !s.busy && job.status != JobStatus.WAITING_PART, contentPadding = PaddingValues(8.dp)) { Text("Waiting for part") }
            }
        }
        val c = s.db.customers[r.customerId]
        if (open && job.date != null && c != null) OutlinedButton({ context.whatsApp(c.phone, s.db.visitText(r)) }, Modifier.fillMaxWidth()) {
            Ic(R.drawable.ic_chat, 18.dp); Spacer(Modifier.width(8.dp)); Text("Tell the customer on WhatsApp")
        }
    }
    if (editing) {
        val opId = remember { newId() }
        var date by remember { mutableStateOf(job.date?.let(LocalDate::parse)) }
        var time by remember { mutableStateOf(job.time) }
        var status by remember { mutableStateOf(job.status) }
        var note by remember { mutableStateOf(job.note) }
        FormDialog("Visit", "Save", !s.busy, { editing = false }, {
            s.save(UpdateJob(opId, s.user.username, nowIso(), r.id, date?.toString(), time, status, note)) { editing = false }
        }) {
            VisitFields(date, time) { d, t -> date = d; time = t }
            Picker("Status", JobStatus.entries, status, { it.label }) { status = it }
            Field("Note (optional)", note, { note = it }, lines = 2)
        }
    }
}

@Composable
fun PhotosPanel(s: Session, r: ServiceRequest) {
    val photos = s.db.job(r.id).photos
    val may = s.user.canSee(r) && !s.viewing
    if (photos.isEmpty() && !may) return
    var open by remember { mutableStateOf<JobPhoto?>(null) }
    fun add(after: Boolean, picture: String) = s.phone.addPhoto(AddJobPhoto(newId(), s.user.username, nowIso(), r.id, after), picture)
    val before = rememberPicturePicker("Photo before the work", PictureSize.JOB) { add(false, it) }
    val after = rememberPicturePicker("Photo after the work", PictureSize.JOB) { add(true, it) }
    Panel("Photos") {
        for ((title, list) in listOf("Before" to photos.filter { !it.after }, "After" to photos.filter { it.after })) if (list.isNotEmpty()) {
            Hint(title)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (p in list) JobPicture(s, p, Modifier.size(96.dp).clip(RoundedCornerShape(12.dp)).clickable { open = p })
            }
        }
        if (may && photos.size < MAX_JOB_PHOTOS) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(before, Modifier.weight(1f), enabled = !s.busy) { Text("Add before") }
            FilledTonalButton(after, Modifier.weight(1f), enabled = !s.busy) { Text("Add after") }
        }
    }
    open?.let { p ->
        FormDialog(if (p.after) "After" else "Before", "Close", true, { open = null }, { open = null }, dismiss = null) {
            JobPicture(s, p, Modifier.fillMaxWidth().heightIn(min = 200.dp), whole = true)
            Hint("${s.db.personName(p.by, s.user)}, ${time(p.at)}")
        }
    }
}

@Composable
private fun JobPicture(s: Session, p: JobPhoto, modifier: Modifier, whole: Boolean = false) {
    var problem by remember(p.id) { mutableStateOf<String?>(null) }
    // Looks again after a sync, when a photo may have arrived.
    val picture by produceState<String?>(null, p.id, s.db) {
        if (value == null) try {
            value = s.phone.photo(p.id)
            problem = if (value == null) "Not sent yet" else null
        } catch (e: IOException) { problem = "Offline" } catch (e: AccessException) { problem = "Not available" }
    }
    val image = rememberPicture(picture)
    if (image != null) Image(image, if (p.after) "Photo after" else "Photo before", modifier, contentScale = if (whole) ContentScale.Fit else ContentScale.Crop)
    else Surface(modifier, color = MaterialTheme.colorScheme.surfaceContainer) { Box(contentAlignment = Alignment.Center) { Text(problem ?: "Loading", style = MaterialTheme.typography.labelSmall) } }
}

/** One day's visits, a list for each technician. */
@Composable
fun PlanScreen(s: Session, go: (String) -> Unit, back: (() -> Unit)?) {
    var day by remember { mutableStateOf(LocalDate.now()) }
    val plan = remember(s.db, s.user, day) { s.db.plan(day).filter { s.user.canSee(it.request) } }
    val waiting = remember(s.db, s.user) { s.db.requests.values.filter { it.status == RequestStatus.PLACED && s.user.canSee(it) && s.db.job(it.id).let { j -> j.date == null || daysFromToday(j.date!!) < 0 } }.sortedBy { it.requestDate } }
    Page("Day plan", back, "Visits by technician and time") { padding ->
        PageList(padding) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ day = day.minusDays(1) }) { Ic(R.drawable.ic_arrow_back, label = "Day before") }
                    DateField("Day", day, Modifier.weight(1f)) { day = it }
                    IconButton({ day = day.plusDays(1) }) { Ic(R.drawable.ic_chevron_right, label = "Next day") }
                }
            }
            if (plan.isEmpty()) item { Empty(R.drawable.ic_calendar_month, "No visits planned", "Open a request and plan its visit for this day.") }
            for ((technicianId, jobs) in plan.groupBy { it.request.technicianId }.toList().sortedBy { (id, _) -> s.db.technicians[id]?.name ?: "" }) {
                item("t$technicianId") { Heading("${s.db.technicians[technicianId]?.name ?: "Not assigned"} (${jobs.size})") }
                items(jobs, key = { it.request.id }) { j -> Panel(selected = isPicked("request/${j.request.id}"), onClick = { go("request/${j.request.id}") }) { RequestItem(s, j.request, onClick = null) } }
            }
            if (waiting.isNotEmpty()) item { Heading("Without a day, or missed (${waiting.size})") }
            items(waiting, key = { "w" + it.id }) { r -> Panel(selected = isPicked("request/${r.id}"), onClick = { go("request/${r.id}") }) { RequestItem(s, r, onClick = null) } }
        }
    }
}
