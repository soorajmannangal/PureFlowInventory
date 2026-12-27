package com.pureflow.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

fun Db.servicesDue(from: LocalDate, to: LocalDate): List<Invoice> =
    invoices.values.filter { it.cancelledAt == null && LocalDate.parse(it.nextServiceDate) in from..to }
        .sortedBy { it.nextServiceDate }

fun Db.invoicesBetween(from: LocalDate, to: LocalDate): List<Invoice> =
    invoices.values.filter { LocalDate.parse(it.date) in from..to }.sortedByDescending { it.number }

/** Cancelled invoices stay listed but never count towards sales. */
fun List<Invoice>.salesPaise(): Long = filter { it.cancelledAt == null }.sumOf { it.totalPaise }

fun Db.movementsBetween(from: LocalDate, to: LocalDate, zone: ZoneId = ZoneId.systemDefault()): List<Movement> =
    movements.values.filter { Instant.parse(it.at).atZone(zone).toLocalDate() in from..to }.sortedByDescending { it.at }

fun Db.lowStock(): List<Part> = parts.values.filter { stock(it.id) <= it.lowStockAt }.sortedBy { stock(it.id) }
