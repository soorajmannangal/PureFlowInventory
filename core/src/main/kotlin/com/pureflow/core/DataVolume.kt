package com.pureflow.core

import java.util.Locale

/** One kind of record and the space its current versions take. */
data class VolumeRow(val label: String, val files: Int, val bytes: Long)

/** What only GitHub knows: job photos, and the size of the whole repository with every earlier version of every file. */
data class OnlineVolume(val photos: Int, val photoBytes: Long, val repoKb: Int)

object DataVolume {
    /** GitHub's recommended limits for one repository and for one folder. They are advice, not a point where saving stops. */
    const val ADVISED_BYTES = 10L * 1024 * 1024 * 1024
    const val ADVISED_FILES = 3_000

    private val labels = listOf(
        "Profile photos and details" to listOf(Folders.profiles), "ID cards" to listOf(Folders.idCards),
        "Customers and purifiers" to listOf(Folders.customers, Folders.purifiers), "Service requests and visits" to listOf(Folders.requests, Folders.jobs, Folders.followUps),
        "Invoices, payments and AMC" to listOf(Folders.invoices, Folders.payments, Folders.handovers, Folders.amcs), "Sale inquiries" to listOf(Folders.inquiries),
        "Stock" to listOf(Folders.parts, Folders.movements, Folders.partPrices, Folders.suppliers), "Messages" to listOf(Folders.chats),
        "Phones and logins" to listOf(Folders.devices, Folders.users, Folders.formerUsers),
        "Brands, models and other lists" to listOf(Folders.brands, Folders.models, Folders.technicians, Folders.workTypes),
    ).flatMap { (label, folders) -> folders.map { it.dir to label } }.toMap()

    private fun folder(path: String) = path.substringBeforeLast('/')

    /** Every file is counted once, largest kind first. Files of a kind added later appear under "Settings and other". */
    fun rows(files: Map<String, String>): List<VolumeRow> = files.entries.groupBy { labels[folder(it.key)] ?: "Settings and other" }
        .map { (label, group) -> VolumeRow(label, group.size, group.sumOf { it.value.encodeToByteArray().size.toLong() }) }
        .sortedByDescending { it.bytes }

    fun fullestFolder(files: Map<String, String>): Pair<String, Int>? =
        files.keys.groupingBy(::folder).eachCount().maxByOrNull { it.value }?.let { (labels[it.key] ?: it.key) to it.value }

    fun size(bytes: Long): String = when {
        bytes < 1024 -> "$bytes bytes"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        bytes < 1024L * 1024 * 1024 -> String.format(Locale.ENGLISH, "%.1f MB", bytes / 1048576.0)
        else -> String.format(Locale.ENGLISH, "%.2f GB", bytes / 1073741824.0)
    }
}
