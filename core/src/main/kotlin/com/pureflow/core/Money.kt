package com.pureflow.core

import java.time.LocalDate
import kotlinx.serialization.Serializable

@Serializable
enum class PayMethod(val label: String) { CASH("Cash"), UPI("UPI"), CARD("Card"), BANK("Bank transfer"), CHEQUE("Cheque") }

/** Money received for an invoice. [technicianId] is set while it was a technician who took it. */
@Serializable
data class Payment(
    val id: String,
    val invoiceId: String,
    val customerId: String,
    val amountPaise: Long,
    val method: PayMethod,
    val date: String,
    val note: String = "",
    val technicianId: String? = null,
    val createdBy: String,
    val createdAt: String,
    val cancelledAt: String? = null,
    val cancelledBy: String? = null,
    val cancelReason: String? = null,
)

/** Cash a technician gave to the office. */
@Serializable data class Handover(val id: String, val technicianId: String, val amountPaise: Long, val by: String, val at: String)

/** What is printed on invoices and used to be paid. */
@Serializable
data class Shop(
    val name: String = "",
    val address: String = "",
    val phone: String = "",
    val email: String = "",
    /** A small base64 JPEG. */
    val logo: String? = null,
    val upiId: String = "",
    val gstin: String = "",
    /** GST included in the amounts, in hundredths of a percent: 1800 is 18%. */
    val gstRate: Int = 0,
    /** The HSN or SAC code printed for work, and for parts that have none of their own. */
    val gstCode: String = "",
    /** Such as "Kerala, 32". */
    val state: String = "",
    val footer: String = "",
) {
    /** The rate for new invoices, or null when the shop is not registered for GST. */
    val chargedRate: Int? get() = gstRate.takeIf { gstin.isNotBlank() && it > 0 }
}

/** Kept apart from [Part], which versions before 2.8 rewrite. */
@Serializable data class PartPrice(val partId: String, val costPaise: Long? = null, val salePaise: Long? = null, val supplierId: String? = null, val gstCode: String = "")
@Serializable data class Supplier(val id: String, val name: String, val phone: String = "", val details: String = "")

/** The GST inside an amount. Central and state halves always add up to [taxPaise]. */
class Gst(val totalPaise: Long, rate: Int) {
    val taxablePaise: Long = Math.round(totalPaise * 10_000.0 / (10_000 + rate))
    val taxPaise: Long = totalPaise - taxablePaise
    val centralPaise: Long = taxPaise / 2
    val statePaise: Long = taxPaise - centralPaise
}

fun Db.paymentsOf(invoiceId: String): List<Payment> = paymentsByInvoice[invoiceId].orEmpty()
fun Db.paidPaise(i: Invoice): Long = paymentsOf(i.id).filter { it.cancelledAt == null }.sumOf { it.amountPaise }

/** What is still to be paid. Nothing is owed on a cancelled invoice. */
fun Db.duePaise(i: Invoice): Long = if (i.cancelledAt != null) 0 else (i.totalPaise - paidPaise(i)).coerceAtLeast(0)

/** Invoices with money still to come, oldest first. */
fun Db.unpaid(): List<Invoice> = invoices.values.filter { duePaise(it) > 0 }.sortedWith(compareBy({ it.date }, { it.number }))
fun Db.dueFrom(customerId: String): Long = invoices.values.filter { it.customerId == customerId }.sumOf(::duePaise)

fun Db.received(from: LocalDate, to: LocalDate): List<Payment> =
    payments.values.filter { it.cancelledAt == null && LocalDate.parse(it.date) in from..to }.sortedWith(compareByDescending<Payment> { it.date }.thenByDescending { it.createdAt })

/** Cash each technician has taken and not yet given to the office. */
fun Db.cashWithTechnicians(): Map<String, Long> {
    val taken = payments.values.filter { it.cancelledAt == null && it.method == PayMethod.CASH && it.technicianId != null }.groupBy { it.technicianId!! }.mapValues { (_, l) -> l.sumOf { it.amountPaise } }
    val given = handovers.values.groupBy { it.technicianId }.mapValues { (_, l) -> l.sumOf { it.amountPaise } }
    return (taken.keys + given.keys).associateWith { (taken[it] ?: 0) - (given[it] ?: 0) }.filterValues { it != 0L }
}

/** Sales less what the used parts cost. [unknown] parts had no purchase price, so the real profit is lower. */
class Profit(val salesPaise: Long, val costPaise: Long, val unknown: Int) { val profitPaise get() = salesPaise - costPaise }

fun Db.profit(invoices: List<Invoice>): Profit {
    val counted = invoices.filter { it.cancelledAt == null }
    val ids = counted.map { it.id }.toSet()
    val used = movements.values.filter { it.invoiceId in ids && it.qty < 0 }
    return Profit(counted.salesPaise(), used.sumOf { -it.qty * (it.unitCostPaise ?: 0) }, used.filter { it.unitCostPaise == null }.sumOf { -it.qty })
}

/** The link in a UPI payment QR code. */
fun Shop.upiLink(paise: Long, note: String): String? = if (upiId.isBlank()) null else {
    fun enc(text: String) = java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")
    val amount = "${paise / 100}.${(paise % 100).toString().padStart(2, '0')}"
    "upi://pay?pa=${enc(upiId).replace("%40", "@")}&pn=${enc(name.ifBlank { "PureFlow" })}&am=$amount&cu=INR&tn=${enc(note)}"
}
