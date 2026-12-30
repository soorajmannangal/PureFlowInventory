package com.pureflow.core

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Writes a [Report] as an Excel workbook, one sheet for each section, with real numbers to calculate with. */
object Xlsx {
    fun write(report: Report, shop: String, out: OutputStream) = ZipOutputStream(out).use { zip ->
        fun file(path: String, text: String) { zip.putNextEntry(ZipEntry(path)); zip.write(("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n$text").encodeToByteArray()); zip.closeEntry() }
        val names = names(report.sections)
        val sheets = names.indices
        file("[Content_Types].xml", """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""" +
            sheets.joinToString("") { """<Override PartName="/xl/worksheets/sheet${it + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""" } + "</Types>")
        file("_rels/.rels", """<Relationships xmlns="$PACKAGE"><Relationship Id="rId1" Type="$OFFICE/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
        file("xl/workbook.xml", """<workbook xmlns="$MAIN" xmlns:r="$OFFICE"><sheets>""" + sheets.joinToString("") { """<sheet name="${escape(names[it])}" sheetId="${it + 1}" r:id="rId${it + 1}"/>""" } + "</sheets></workbook>")
        file("xl/_rels/workbook.xml.rels", """<Relationships xmlns="$PACKAGE">""" + sheets.joinToString("") { """<Relationship Id="rId${it + 1}" Type="$OFFICE/worksheet" Target="worksheets/sheet${it + 1}.xml"/>""" } +
            """<Relationship Id="rId${sheets.count() + 1}" Type="$OFFICE/styles" Target="styles.xml"/></Relationships>""")
        // Styles: 0 plain, 1 bold, 2 rupees, 3 one decimal.
        file("xl/styles.xml", """<styleSheet xmlns="$MAIN"><numFmts count="2"><numFmt numFmtId="164" formatCode="&quot;₹&quot;#,##0.00"/><numFmt numFmtId="165" formatCode="0.0"/></numFmts><fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font></fonts><fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills><borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="4"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/><xf numFmtId="164" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/><xf numFmtId="165" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/></cellXfs></styleSheet>""")
        report.sections.forEachIndexed { index, s ->
            val rows = buildList {
                add(listOf(text("$shop: ${report.kind.title}, ${report.period}", 1)))
                add(listOf(text(s.title, 1)))
                add(s.columns.map { text(it, 1) })
                for (r in s.rows) add(r.map { cell ->
                    when (cell) {
                        is Words -> text(cell.text, 0)
                        is Money -> { r: String -> """<c r="$r" s="2"><v>${java.math.BigDecimal.valueOf(cell.paise, 2).toPlainString()}</v></c>""" }
                        is Figure -> { r: String -> """<c r="$r" s="${if (cell.decimals > 0) 3 else 0}"><v>${cell.value}</v></c>""" }
                    }
                })
                if (s.note.isNotEmpty()) add(listOf(text(s.note, 0)))
            }
            file("xl/worksheets/sheet${index + 1}.xml", """<worksheet xmlns="$MAIN"><cols><col min="1" max="1" width="34" customWidth="1"/><col min="2" max="${maxOf(s.columns.size, 2)}" width="18" customWidth="1"/></cols><sheetData>""" +
                rows.withIndex().joinToString("") { (y, row) -> """<row r="${y + 1}">""" + row.withIndex().joinToString("") { (x, cell) -> cell("${'A' + x}${y + 1}") } + "</row>" } + "</sheetData></worksheet>")
        }
    }

    private fun text(text: String, style: Int): (String) -> String = { r -> """<c r="$r" s="$style" t="inlineStr"><is><t xml:space="preserve">${escape(text)}</t></is></c>""" }

    /** Excel allows 31 characters, no two alike and none of these signs. */
    private fun names(sections: List<Section>): List<String> = buildList {
        for (s in sections) {
            val base = s.title.replace(Regex("[\\[\\]:*?/\\\\]"), " ").take(28).trim().ifEmpty { "Sheet" }
            var name = base; var n = 2
            while (any { it.equals(name, ignoreCase = true) }) name = "$base ${n++}"
            add(name)
        }
    }

    private fun escape(text: String) = text.filter { it >= ' ' || it == '\n' || it == '\t' }.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private const val MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private const val OFFICE = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val PACKAGE = "http://schemas.openxmlformats.org/package/2006/relationships"
}
