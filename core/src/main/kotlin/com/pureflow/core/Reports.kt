package com.pureflow.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

fun Db.servicesDue(from: LocalDate, to: LocalDate): List<Invoice> =
    invoices.values.filter { it.cancelledAt == null && LocalDate.parse(it.nextServiceDate) in from..to }
        .sortedBy { it.nextServiceDate }

/** Services whose date has passed and whose customer has had no visit since. */
fun Db.servicesOverdue(today: LocalDate): List<Invoice> {
    val current = invoices.values.filter { it.cancelledAt == null }
    val lastVisit = current.groupBy { it.customerId }.mapValues { (_, list) -> list.maxOf { it.date } }
    return current.filter { LocalDate.parse(it.nextServiceDate) < today && it.date == lastVisit[it.customerId] }.sortedBy { it.nextServiceDate }
}

fun Db.invoicesBetween(from: LocalDate, to: LocalDate): List<Invoice> =
    invoices.values.filter { LocalDate.parse(it.date) in from..to }.sortedByDescending { it.number }

/** Cancelled invoices stay listed but never count towards sales. */
fun List<Invoice>.salesPaise(): Long = filter { it.cancelledAt == null }.sumOf { it.totalPaise }

fun Db.movementsBetween(from: LocalDate, to: LocalDate, zone: ZoneId = ZoneId.systemDefault()): List<Movement> =
    movements.values.filter { Instant.parse(it.at).atZone(zone).toLocalDate() in from..to }.sortedByDescending { it.at }

class Bar(val from: LocalDate, val to: LocalDate, val paise: Long)

/** Sales in equal steps: one bar a day for up to two weeks, one a week for up to a quarter, else one a month. */
fun Db.salesBars(from: LocalDate, to: LocalDate): List<Bar> {
    val days = ChronoUnit.DAYS.between(from, to) + 1
    val sales = invoicesBetween(from, to).filter { it.cancelledAt == null }.groupBy { LocalDate.parse(it.date) }
        .mapValues { (_, list) -> list.sumOf { it.totalPaise } }
    return buildList {
        var start = from
        while (start <= to) {
            val next = when {
                days <= 14 -> start.plusDays(1)
                days <= 92 -> start.plusWeeks(1)
                else -> start.withDayOfMonth(1).plusMonths(1)
            }
            val end = minOf(next.minusDays(1), to)
            add(Bar(start, end, sales.filterKeys { it in start..end }.values.sum()))
            start = next
        }
    }
}

fun Db.partsUsed(invoices: List<Invoice>): List<Pair<Part, Int>> =
    invoices.filter { it.cancelledAt == null }.flatMap { it.lines }.filter { it.partId != null }
        .groupBy { it.partId!! }.mapNotNull { (id, lines) -> parts[id]?.let { it to lines.sumOf(InvoiceLine::qty) } }
        .sortedByDescending { it.second }

class TechnicianWork(val technician: Technician, val jobs: Int, val paise: Long)

fun Db.workByTechnician(invoices: List<Invoice>): List<TechnicianWork> =
    invoices.filter { it.cancelledAt == null }.groupBy { it.technicianId }
        .mapNotNull { (id, list) -> technicians[id]?.let { TechnicianWork(it, list.size, list.salesPaise()) } }
        .sortedByDescending { it.paise }

/** Open inquiries whose reminder is today or earlier, longest waiting first. */
fun Db.inquiriesToCall(today: LocalDate): List<Inquiry> = inquiries.values
    .filter { it.status == InquiryStatus.OPEN && it.followUpDate != null && LocalDate.parse(it.followUpDate) <= today }
    .sortedBy { it.followUpDate }

fun Db.lowStock(): List<Part> = parts.values.filter { stock(it.id) <= it.lowStockAt }.sortedBy { stock(it.id) }

/**
 * The accountants and technicians [viewer] can follow. A technician without a login is included too,
 * as a user whose username starts with "@", which no real username can.
 */
fun Db.team(viewer: User): List<User> {
    val staff = users.values.filter { it.active && it.role != Role.OWNER && viewer.canSee(it) }
    val linked = users.values.mapNotNull { it.technicianId }.toSet()
    val others = technicians.values.filter { it.active && it.id !in linked }.map { User("@${it.id}", it.name, Role.TECHNICIAN, technicianId = it.id) }
    return (staff + others).sortedBy { it.name.lowercase() }
}

/** What one person did between two days, from the records that carry their name. */
class Performance(
    /** For technicians. [jobs] are the invoices of their work, cancelled ones left out. */
    val jobs: List<Invoice>, val open: List<ServiceRequest>, val averageDays: Double?,
    /** Records this person entered. */
    val requests: Int, val invoices: Int, val inquiries: Int, val sold: Int,
    /** Jobs done for a technician, records entered for anyone else, by day. */
    val perDay: Map<LocalDate, Int>,
) {
    val entered: Int get() = requests + invoices + inquiries
}

fun Db.performance(u: User, from: LocalDate, to: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Performance {
    fun enteredOn(at: String) = Instant.parse(at).atZone(zone).toLocalDate()
    val jobs = if (u.technicianId == null) emptyList() else invoicesBetween(from, to).filter { it.technicianId == u.technicianId && it.cancelledAt == null }
    val open = requests.values.filter { u.technicianId != null && it.status == RequestStatus.PLACED && it.technicianId == u.technicianId }.sortedBy { it.requestDate }
    val waits = jobs.mapNotNull { i -> requests[i.requestId]?.let { ChronoUnit.DAYS.between(LocalDate.parse(it.requestDate), LocalDate.parse(i.date)).coerceAtLeast(0) } }
    val newRequests = requests.values.filter { it.createdBy == u.username && enteredOn(it.createdAt) in from..to }
    val newInvoices = invoices.values.filter { it.createdBy == u.username && it.cancelledAt == null && enteredOn(it.createdAt) in from..to }
    val newInquiries = inquiries.values.filter { it.createdBy == u.username && enteredOn(it.createdAt) in from..to }
    val days = if (u.role == Role.TECHNICIAN) jobs.map { LocalDate.parse(it.date) }
    else (newRequests.map { it.createdAt } + newInvoices.map { it.createdAt } + newInquiries.map { it.createdAt }).map(::enteredOn)
    return Performance(
        jobs, open, if (waits.isEmpty()) null else waits.average(), newRequests.size, newInvoices.size, newInquiries.size,
        newInquiries.count { it.status == InquiryStatus.SOLD }, days.groupingBy { it }.eachCount(),
    )
}
