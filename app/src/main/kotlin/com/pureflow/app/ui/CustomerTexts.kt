package com.pureflow.app.ui

import android.content.Context
import android.net.Uri
import com.pureflow.core.*

/** Opens a chat with [text] ready to send. Ten-digit numbers are taken as Indian. */
fun Context.whatsApp(phone: String, text: String = "") {
    val digits = phone.filter { it.isDigit() }
    openLink("https://wa.me/" + (if (digits.length == 10) "91$digits" else digits) + if (text.isEmpty()) "" else "?text=" + Uri.encode(text))
}

// Messages to customers. They are always in English, whatever language the app is in.

private val Db.shopName get() = shop.name.ifBlank { "PureFlow" }
private fun Db.hello(customerId: String) = "Hello ${customers[customerId]?.name ?: ""}, this is $shopName."
private fun Db.callUs() = if (shop.phone.isBlank()) "" else " You can also call us on ${shop.phone}."

fun Db.serviceText(due: Due): String {
    val what = due.purifier?.let(::nameOf) ?: "water purifier"
    val date = day(due.invoice.nextServiceDate)
    return "${hello(due.invoice.customerId)} The service of your $what ${if (daysFromToday(due.invoice.nextServiceDate) < 0) "was due on" else "is due on"} $date. When can our technician visit you?${callUs()}"
}

fun Db.paymentText(i: Invoice): String = buildString {
    append("${hello(i.customerId)} ${rupees(duePaise(i))} is still to be paid for ${i.label} of ${day(i.date)}.")
    if (shop.upiId.isNotBlank()) append(" You can pay by UPI to ${shop.upiId}.")
    append(" Thank you.")
}

fun Db.visitText(r: ServiceRequest): String {
    val job = job(r.id)
    val time = job.time?.let { " around ${clock(it)}" } ?: ""
    val who = technicians[r.technicianId]?.let { "Our technician ${it.name}" } ?: "Our technician"
    return "${hello(r.customerId)} $who will visit you on ${job.date?.let(::day)}$time for your ${product(r)}.${callUs()}"
}

fun Db.renewalText(a: Amc): String =
    "${hello(a.customerId)} The AMC of your ${purifiers[a.purifierId]?.let(::nameOf) ?: "water purifier"} ${if (daysFromToday(a.to) < 0) "ended on" else "ends on"} ${day(a.to)}. Would you like to renew it?${callUs()}"
