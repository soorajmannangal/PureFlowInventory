package com.pureflow.app

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import java.io.File

/** A4 pages filled from top to bottom. [y] is where the next thing goes. */
abstract class PdfPaper {
    /** Where the pages go: a PDF file, or pictures in the tests, which have no PDF writer. */
    interface Sheets { fun open(number: Int): Canvas; fun close() }
    private lateinit var sheets: Sheets
    protected lateinit var c: Canvas
    protected var y = 0f
    private var pages = 0

    protected abstract fun draw()

    protected fun paint(size: Float, bold: Boolean = false, color: Int = INK) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size; this.color = color; typeface = if (bold) Typeface.create(Typeface.DEFAULT, Typeface.BOLD) else Typeface.DEFAULT
    }

    protected fun startPage() {
        c = sheets.open(++pages); y = M
    }

    protected fun room(height: Float) { if (y + height > H - M) { sheets.close(); startPage() } }

    /** Draws wrapped text at [top] and returns its height. */
    protected fun text(text: String, p: TextPaint, x: Float, width: Float, top: Float = y, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL): Float {
        if (text.isBlank()) return 0f
        val box = layout(text, p, width, align)
        c.save(); c.translate(x, top); box.draw(c); c.restore()
        return box.height.toFloat()
    }

    protected fun layout(text: String, p: TextPaint, width: Float, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL) =
        StaticLayout.Builder.obtain(text, 0, text.length, p, width.toInt()).setAlignment(align).setIncludePad(false).build()

    protected fun line() { c.drawLine(M, y, W - M, y, Paint().apply { color = LINE; strokeWidth = 1f }) }

    fun drawOn(to: Sheets) { sheets = to; pages = 0; startPage(); draw(); to.close() }

    /** Throws [java.io.IOException] if the phone is full. */
    fun write(file: File) {
        val pdf = PdfDocument()
        try {
            var page: PdfDocument.Page? = null
            drawOn(object : Sheets {
                override fun open(number: Int) = pdf.startPage(PdfDocument.PageInfo.Builder(W, H, number).create()).also { page = it }.canvas
                override fun close() = pdf.finishPage(page)
            })
            file.parentFile?.mkdirs()
            file.outputStream().use(pdf::writeTo)
        } finally {
            pdf.close()
        }
    }

    companion object {
        const val W = 595
        const val H = 842
        const val M = 40f
        const val INK = 0xFF14212A.toInt()
        const val SOFT = 0xFF50616D.toInt()
        const val LINE = 0xFFD5DEE4.toInt()
        const val BAND = 0xFFE6F1F7.toInt()
        const val BRAND = 0xFF00658A.toInt()
        const val RED = 0xFFA62B22.toInt()
    }
}

/** Offers [file], which must be in the cache's share folder, to other apps. */
fun shareFile(context: Context, file: File, type: String, title: String): Intent {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(file.name, uri)
    return Intent.createChooser(send, title)
}
