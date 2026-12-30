package com.pureflow.app.ui

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pureflow.app.R
import com.pureflow.app.ReportPdf
import com.pureflow.core.*
import java.io.IOException
import java.time.LocalDate
import java.util.Locale

fun Cell.show(): String = when (this) {
    is Words -> text
    is Money -> rupees(paise)
    is Figure -> String.format(Locale.ENGLISH, "%.${decimals}f", value)
}

private enum class ReportSpan(val label: String) { TODAY("Today"), YESTERDAY("Yesterday"), WEEK("7 days"), MONTH("This month"), LAST_MONTH("Last month"), YEAR("12 months"), DATES("Choose dates") }

/** More rows than this are only in the PDF and Excel file, to keep the page quick. */
private const val SHOWN = 50

@Composable
fun ReportScreen(s: Session, kind: ReportKind, back: () -> Unit) {
    if (!s.can(Action.SEE_REPORTS)) return Page("Reports", back) { padding -> PageColumn(padding) { Hint("Only owners can see reports.") } }
    val context = LocalContext.current
    val today = LocalDate.now()
    var span by rememberSaveable { mutableStateOf(when (kind) { ReportKind.DAILY -> ReportSpan.TODAY; ReportKind.CUSTOMERS, ReportKind.PROBLEMS, ReportKind.GST -> ReportSpan.YEAR; else -> ReportSpan.MONTH }) }
    var a by rememberSaveable { mutableStateOf(today.withDayOfMonth(1)) }
    var b by rememberSaveable { mutableStateOf(today) }
    val month = today.withDayOfMonth(1)
    val (from, to) = when (span) {
        ReportSpan.TODAY -> today to today
        ReportSpan.YESTERDAY -> today.minusDays(1) to today.minusDays(1)
        ReportSpan.WEEK -> today.minusDays(6) to today
        ReportSpan.MONTH -> month to today
        ReportSpan.LAST_MONTH -> month.minusMonths(1) to month.minusDays(1)
        ReportSpan.YEAR -> today.minusYears(1).plusDays(1) to today
        ReportSpan.DATES -> a to b
    }
    val report = remember(s.db, kind, from, to) { s.db.report(kind, from, to, today) }
    var aiming by remember { mutableStateOf(false) }
    fun share(excel: Boolean) = try {
        context.startActivity(ReportPdf.share(context, report, s.db.shop.name.ifBlank { "PureFlow" }, excel))
    } catch (e: IOException) {
        Toast.makeText(context, "Could not make the file. Check the free space on the phone", Toast.LENGTH_SHORT).show()
    }
    Page(kind.title, back, report.period, bottom = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ share(false) }, Modifier.weight(1f).heightIn(min = 52.dp)) { Ic(R.drawable.ic_share, 18.dp); Spacer(Modifier.width(8.dp)); Text("Share PDF") }
            FilledTonalButton({ share(true) }, Modifier.weight(1f).heightIn(min = 52.dp)) { Ic(R.drawable.ic_share, 18.dp); Spacer(Modifier.width(8.dp)); Text("Share Excel") }
        }
    }) { padding ->
        PageColumn(padding) {
            if (!kind.today) {
                Choices(ReportSpan.entries, span, { it.label }) { span = it }
                if (span == ReportSpan.DATES) Panel { DateRange(a, b) { x, y -> a = x; b = y } }
            }
            if (kind == ReportKind.TARGET) {
                val goal = s.db.target.monthlyPaise
                if (goal > 0) Panel { Meter(s.db.invoicesBetween(month, today).salesPaise() / goal.toFloat(), Tone.GOOD) }
                FilledTonalButton({ aiming = true }, Modifier.fillMaxWidth()) { Text(if (goal == 0L) "Set a monthly target" else "Change the target") }
            }
            for (section in report.sections) SectionPanel(section)
        }
    }
    if (aiming) {
        var text by remember { mutableStateOf(s.db.target.monthlyPaise.let { if (it == 0L) "" else typed(it) }) }
        val money = if (text.isBlank()) 0 else paise(text)
        FormDialog("Monthly sales target", "Save", money != null && !s.busy, { aiming = false }, { s.save(SaveTarget(newId(), s.user.username, nowIso(), Target(money!!))) { aiming = false } }) {
            Field("Target for a month (₹)", text, { text = it }, KeyboardType.Decimal, error = "Enter an amount like 450".takeIf { money == null })
        }
    }
}

@Composable
private fun SectionPanel(section: Section) = Panel(section.title) {
    if (section.rows.isEmpty()) Hint("Nothing in this period.")
    // Two columns read as a list. With more, the figures go under the name, each with its heading.
    val simple = section.columns.size == 2
    for (row in section.rows.take(SHOWN)) {
        val total = row.first() == Words("Total")
        if (simple) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PlainText(row[0].show(), Modifier.weight(1f))
            PlainText(row[1].show(), fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
        } else Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            PlainText(row[0].show(), style = MaterialTheme.typography.titleSmall, fontWeight = if (total) FontWeight.Bold else FontWeight.SemiBold)
            for (few in section.columns.zip(row).drop(1).chunked(3)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.Top) {
                for ((label, cell) in few) Column(Modifier.weight(1f)) {
                    PlainText(cell.show().ifEmpty { "-" }, style = MaterialTheme.typography.bodyMedium)
                    PlainText(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                repeat(if (section.columns.size > 4) 3 - few.size else 0) { Spacer(Modifier.weight(1f)) }
            }
            HorizontalDivider()
        }
    }
    if (section.rows.size > SHOWN) Hint("${section.rows.size - SHOWN} more are in the PDF and Excel file.")
    if (section.note.isNotBlank()) Hint(section.note)
}
