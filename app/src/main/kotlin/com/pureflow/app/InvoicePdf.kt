package com.pureflow.app

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface

import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Base64
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.pureflow.app.ui.day
import com.pureflow.app.ui.rupees
import com.pureflow.core.*
import java.io.File

/** Draws an invoice as an A4 page. Long ones run over several pages. */
class InvoicePdf(private val db: Db, private val i: Invoice) : PdfPaper() {
    private val shop = db.shop
    private val shopName = shop.name.ifBlank { "PureFlow" }
    private val gst = i.gstRate?.let { Gst(i.totalPaise, it) }

    override fun draw() { header(); items(); totals(); payment(); footer() }

    private fun header() {
        var x = M
        val logo = shop.logo?.let { try { Base64.decode(it, Base64.DEFAULT).let { b -> BitmapFactory.decodeByteArray(b, 0, b.size) } } catch (e: IllegalArgumentException) { null } }
        if (logo != null) {
            val scale = minOf(64f / logo.width, 64f / logo.height)
            c.drawBitmap(logo, null, RectF(M, y, M + logo.width * scale, y + logo.height * scale), Paint(Paint.FILTER_BITMAP_FLAG))
            x += 76f
        }
        val left = W / 2f + 40 - x
        var h = text(shopName, paint(18f, true, BRAND), x, left)
        val contact = listOf(shop.address, listOf(shop.phone, shop.email).filter(String::isNotBlank).joinToString(", "), if (gst != null) "GSTIN ${shop.gstin}" else "").filter(String::isNotBlank).joinToString("\n")
        h += 4 + text(contact, paint(9.5f, color = SOFT), x, left, y + h + 4)
        val rx = W / 2f + 60; val rw = W - M - rx; val right = Layout.Alignment.ALIGN_OPPOSITE
        var r = text(if (i.cancelledAt != null) "CANCELLED" else if (gst != null) "Tax invoice" else "Invoice", paint(16f, true, if (i.cancelledAt != null) RED else INK), rx, rw, align = right)
        r += 4 + text("${i.label}\n${day(i.date)}", paint(10.5f), rx, rw, y + r + 4, right)
        y += maxOf(h, r, if (logo != null) 64f else 0f) + 16
        line(); y += 12
        val customer = db.customers[i.customerId]
        y += text("Bill to", paint(9f, color = SOFT), M, 200f) + 2
        y += text(customer?.name ?: "", paint(12f, true), M, 300f)
        y += text(listOf(customer?.address, customer?.phone).filterNot { it.isNullOrBlank() }.joinToString("\n"), paint(10f), M, 300f) + 6
        db.purifierOf(i)?.let { p ->
            y += text("Purifier: ${db.brands[p.brandId]?.name ?: ""} ${db.models[p.modelId]?.name ?: ""}" + if (p.serial.isBlank()) "" else ", serial ${p.serial}", paint(10f), M, W - 2 * M)
        }
        if (gst != null && shop.state.isNotBlank()) y += text("Place of supply: ${shop.state}", paint(10f), M, W - 2 * M)
        y += 12
    }

    private fun row(description: String, code: String, qty: String, amount: String, p: TextPaint) {
        val height = layout(description, p, 270f).height + 12f
        room(height)
        val top = y + 6; val right = Layout.Alignment.ALIGN_OPPOSITE
        text(description, p, M + 6, 270f, top)
        if (gst != null) text(code, p, M + 285, 70f, top)
        text(qty, p, M + 355, 50f, top, right)
        text(amount, p, W - M - 106, 100f, top, right)
        y += height; line()
    }

    private fun items() {
        c.drawRect(M, y, W - M, y + 24, Paint().apply { color = BAND })
        row("Description", "HSN/SAC", "Qty", "Amount", paint(10f, true))
        for (l in i.lines) {
            val work = db.workTypes[l.workTypeId]?.name ?: ""
            val part = l.partId?.let { db.parts[it]?.name ?: "" }
            row(if (part == null) work else "$part\n$work", l.partId?.let { db.partPrices[it]?.gstCode }.orEmpty().ifBlank { shop.gstCode }, if (part == null) "" else "${l.qty} pcs", rupees(l.amountPaise), paint(10.5f))
        }
        y += 8
    }

    private fun sum(label: String, paise: Long, p: TextPaint = paint(10.5f)) {
        room(20f)
        text(label, p, W / 2f, 140f); y += text(rupees(paise), p, W - M - 126, 120f, align = Layout.Alignment.ALIGN_OPPOSITE) + 5
    }

    private fun totals() {
        if (gst != null) {
            fun percent(hundredths: Int) = java.math.BigDecimal.valueOf(hundredths.toLong(), 2).stripTrailingZeros().toPlainString()
            val half = java.math.BigDecimal.valueOf(i.gstRate!!.toLong(), 2).divide(java.math.BigDecimal(2)).stripTrailingZeros().toPlainString()
            sum("Taxable value", gst.taxablePaise); sum("CGST $half%", gst.centralPaise); sum("SGST $half%", gst.statePaise)
            sum("Total with ${percent(i.gstRate!!)}% GST", i.totalPaise, paint(12f, true))
        } else sum("Total", i.totalPaise, paint(12f, true))
        val paid = db.paidPaise(i)
        if (paid > 0) sum("Paid", paid)
        if (i.cancelledAt == null) { if (db.duePaise(i) > 0) sum("To pay", db.duePaise(i), paint(12f, true, RED)) else y += text("Paid in full", paint(11f, true, BRAND), W / 2f, 200f) }
        y += 10
    }

    private fun payment() {
        val link = shop.upiLink(db.duePaise(i), i.label)
        if (link != null && db.duePaise(i) > 0) {
            room(130f)
            val code = QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0))
            val dot = 110f / code.width
            val black = Paint().apply { color = 0xFF000000.toInt() }
            for (a in 0 until code.width) for (b in 0 until code.height) if (code[a, b]) c.drawRect(M + a * dot, y + b * dot, M + (a + 1) * dot, y + (b + 1) * dot, black)
            text("Scan to pay ${rupees(db.duePaise(i))}", paint(12f, true), M + 124, 260f, y + 30)
            text("With any UPI app, to ${shop.upiId}", paint(10f, color = SOFT), M + 124, 260f, y + 48)
            y += 124
        }
    }

    private fun footer() {
        room(110f)
        y += text("Next service: ${day(i.nextServiceDate)}", paint(10.5f, true), M, W - 2 * M) + 4
        y += text(i.notes, paint(10f), M, W - 2 * M) + 4
        if (gst != null) y += text("Tax is not payable on reverse charge.", paint(9f, color = SOFT), M, W - 2 * M) + 4
        y += text(shop.footer, paint(10f, color = SOFT), M, W - 2 * M) + 10
        room(50f)
        text("For $shopName", paint(10f), W - M - 200, 200f, align = Layout.Alignment.ALIGN_OPPOSITE)
        text("Authorised signature", paint(9f, color = SOFT), W - M - 200, 200f, y + 36, Layout.Alignment.ALIGN_OPPOSITE)
        y += 50
    }

    companion object {
        /** Throws [java.io.IOException] if the phone is full. */
        fun share(context: Context, db: Db, i: Invoice): Intent {
            val file = File(context.cacheDir, "share/${i.label}.pdf")
            InvoicePdf(db, i).write(file)
            return shareFile(context, file, "application/pdf", "Share ${i.label}")
        }
    }
}
