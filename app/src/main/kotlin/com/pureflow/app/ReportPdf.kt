package com.pureflow.app

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.text.Layout
import android.text.TextPaint
import com.pureflow.app.ui.show
import com.pureflow.core.*
import java.io.File
import java.time.LocalDate

class ReportPdf(private val report: Report, private val shop: String) : PdfPaper() {
    override fun draw() {
        y += text(shop, paint(11f, true, BRAND), M, W - 2 * M) + 2
        y += text(report.kind.title, paint(20f, true), M, W - 2 * M) + 2
        y += text(report.period, paint(11f, color = SOFT), M, W - 2 * M) + 12
        for (s in report.sections) section(s)
    }

    private fun section(s: Section) {
        room(70f)
        y += 8; y += text(s.title, paint(13f, true), M, W - 2 * M) + 6
        val size = if (s.columns.size > 5) 8.5f else 10f
        // The first column gets what the others leave.
        val rest = minOf(if (s.columns.size > 5) 74f else 92f, (W - 2 * M) * 0.7f / (s.columns.size - 1))
        val first = W - 2 * M - rest * (s.columns.size - 1)
        fun heads() { c.drawRect(M, y, W - M, y + 14 + size, Paint().apply { color = BAND }); row(s.columns, s, first, rest, paint(size, true)) }
        heads()
        if (s.rows.isEmpty()) y += 6 + text("Nothing in this period.", paint(size, color = SOFT), M + 4, first)
        for (r in s.rows) {
            val cells = r.map { it.show() }
            if (y + height(cells, first, rest, paint(size)) > H - M) { room(H.toFloat()); heads() }
            row(cells, s, first, rest, paint(size))
        }
        if (s.note.isNotBlank()) { room(30f); y += 4; y += text(s.note, paint(9f, color = SOFT), M, W - 2 * M) }
        y += 8
    }

    private fun height(cells: List<String>, first: Float, rest: Float, p: TextPaint) =
        cells.withIndex().maxOf { (n, t) -> if (t.isEmpty()) 0 else layout(t, p, (if (n == 0) first else rest) - 8).height } + 10f

    private fun row(cells: List<String>, s: Section, first: Float, rest: Float, p: TextPaint) {
        val height = height(cells, first, rest, p)
        cells.forEachIndexed { n, t ->
            // Figures stand under each other at the right; words start at the left.
            val figures = n > 0 && s.rows.none { it.getOrNull(n).let { cell -> cell is Words && cell.text.isNotEmpty() && cell.text.none(Char::isDigit) } }
            text(t, p, if (n == 0) M + 4 else M + first + rest * (n - 1) + 4, (if (n == 0) first else rest) - 8, y + 5, if (figures) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL)
        }
        y += height; line()
    }

    companion object {
        /** Throws [java.io.IOException] if the phone is full. */
        fun share(context: Context, report: Report, shop: String, excel: Boolean): Intent {
            val folder = File(context.cacheDir, "share").apply { mkdirs() }
            // Only the newest report is kept, because it holds business figures.
            folder.listFiles()?.filter { it.name.startsWith("PureFlow report") }?.forEach { it.delete() }
            val file = File(folder, "PureFlow report ${report.kind.title} ${LocalDate.now()}.${if (excel) "xlsx" else "pdf"}")
            if (excel) Xlsx.write(report, shop, file.outputStream()) else ReportPdf(report, shop).write(file)
            return shareFile(context, file, if (excel) "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" else "application/pdf", "Share ${report.kind.title}")
        }
    }
}
