package com.pureflow.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class Role(val label: String) {
    OWNER("Owner"),
    /** Stored under its first name, "OFFICE", so phones on version 2.0 can still read these users. */
    @SerialName("OFFICE") ACCOUNTANT("Accountant"),
    TECHNICIAN("Technician"),
}

@Serializable
data class PasswordHash(val salt: String, val iterations: Int, val hash: String)

/** Users are managed by an owner in the app, or with tools/admin.py. */
@Serializable
data class User(
    val username: String,
    val name: String,
    val role: Role,
    val active: Boolean = true,
    /** Links a technician's login to their entry in the technician list. */
    val technicianId: String? = null,
    /** Null until the person chooses a password, or after a reset. */
    val password: PasswordHash? = null,
    /**
     * The engineering admin, who runs the app itself. Stored as an owner with this mark, so that
     * phones on an older version can still read the user.
     */
    val admin: Boolean = false,
) {
    val title: String get() = if (admin) "Engineering admin" else role.label
}

/** Kept when a user is deleted, so old records still show their name and nobody else gets their username. */
@Serializable
data class FormerUser(val username: String, val name: String, val role: Role, val admin: Boolean = false, val deletedAt: String, val deletedBy: String)

/** The one owner who may delete users, chosen by the engineering admin. In its own file, because older phones drop fields they do not know. */
@Serializable
data class AdminOwner(val username: String? = null)

/** Settings of the whole shop. After a reset, saves made before [resetAt] are refused. */
@Serializable
data class AppSettings(val testMode: Boolean = false, val resetId: String? = null, val resetAt: String? = null)

/** Where the app stopped working. Holds code positions only, never business data. */
@Serializable data class Crash(val at: String, val version: String, val where: String)

/** One phone, as it last reported itself. Phones report once a day, and after a crash or an update. */
@Serializable
data class Device(
    val id: String,
    val username: String,
    val version: String,
    val versionCode: Int,
    val model: String,
    val android: String,
    val lastSeen: String,
    val syncMs: Long? = null,
    /** Newest first. */
    val crashes: List<Crash> = emptyList(),
    /** Locks a new [Address] so only this phone can open it. Null on versions before 2.7, which cannot follow a [Move]. */
    val publicKey: String? = null,
    /** The last [Move] this phone followed. */
    val moveId: String? = null,
)

@Serializable
enum class IdType(val label: String) { AADHAAR("Aadhaar card"), LICENCE("Driving licence"), VOTER("Voter ID"), PAN("PAN card") }

/** Kept apart from [User] so that a phone on an older version, which rewrites user files, cannot drop it. */
@Serializable
data class Profile(
    val username: String,
    val phone: String = "",
    val address: String = "",
    val emergencyName: String = "",
    val emergencyPhone: String = "",
    /** A small base64 JPEG. */
    val photo: String? = null,
    val idType: IdType? = null,
    /** The last four characters only. The full number is in the [IdCard]. */
    val idLast: String = "",
    val idAddedAt: String? = null,
) {
    val steps: List<Pair<String, Boolean>> get() = listOf("Photo" to (photo != null), "Phone number" to phone.isNotBlank(), "ID card" to (idType != null))
    val done: Int get() = steps.count { it.second }
    val complete: Boolean get() = done == steps.size
}

/** The pictures are base64 JPEGs. */
@Serializable data class IdCardContent(val number: String, val front: String, val back: String? = null)

/** An ID card, without [content] after it was removed. Up to 2.7.0 cards were encrypted into [sealed], which nothing opens any more. */
@Serializable data class IdCard(val username: String, val content: IdCardContent? = null, val sealed: String = "")

@Serializable data class Brand(val id: String, val name: String, val details: String = "")
@Serializable data class Model(val id: String, val brandId: String, val name: String, val details: String = "")
@Serializable data class WorkType(val id: String, val name: String)
@Serializable data class Part(val id: String, val name: String, val details: String = "", val lowStockAt: Int = 5)

@Serializable
data class Technician(
    val id: String, val name: String, val phone: String = "", val details: String = "", val active: Boolean = true,
)

@Serializable
data class Customer(val id: String, val name: String, val phone: String, val address: String = "", val email: String = "")

@Serializable
enum class RequestStatus(val label: String) { PLACED("Open"), RESOLVED("Resolved"), REJECTED("Rejected") }

/** Dates are ISO local dates (2026-12-27); timestamps are ISO instants in UTC. */
@Serializable
data class ServiceRequest(
    val id: String,
    val customerId: String,
    val brandId: String,
    val modelId: String,
    val details: String,
    val underWarranty: Boolean,
    val requestDate: String,
    val status: RequestStatus = RequestStatus.PLACED,
    val technicianId: String? = null,
    val createdBy: String,
    val createdAt: String,
    val resolvedAt: String? = null,
    val rejectReason: String? = null,
    val invoiceId: String? = null,
    /** Versions before 2.8 drop this when they save the request; [Db.purifierOf] then works it out. */
    val purifierId: String? = null,
)

@Serializable
enum class InquiryStatus(val label: String) { OPEN("Open"), SOLD("Sold"), LOST("Not sold") }

/** Someone who called about buying a purifier. They become a customer with their first invoice. */
@Serializable
data class Inquiry(
    val id: String,
    val name: String,
    val phone: String,
    val place: String = "",
    val address: String = "",
    val interest: String = "",
    val notes: String = "",
    val followUpDate: String? = null,
    val status: InquiryStatus = InquiryStatus.OPEN,
    val createdBy: String,
    val createdAt: String,
    val closedAt: String? = null,
    val lostReason: String? = null,
)

/** [amountPaise] is the total for the line; quantity does not multiply it. */
@Serializable
data class InvoiceLine(val workTypeId: String, val partId: String? = null, val qty: Int = 0, val amountPaise: Long)

@Serializable
data class Invoice(
    val id: String,
    val number: Int,
    val date: String,
    val customerId: String,
    val requestId: String? = null,
    val technicianId: String,
    val nextServiceDate: String,
    val lines: List<InvoiceLine>,
    val notes: String = "",
    val createdBy: String,
    val createdAt: String,
    val cancelledAt: String? = null,
    val cancelReason: String? = null,
    val purifierId: String? = null,
    /** The AMC contract this visit was done under, or that this invoice sold. */
    val amcId: String? = null,
    /** The GST included in the amounts, in hundredths of a percent. Null when the shop did not charge GST. */
    val gstRate: Int? = null,
) {
    val totalPaise: Long get() = lines.sumOf { it.amountPaise }
    val label: String get() = "INV-" + number.toString().padStart(4, '0')
}

/** Stock is never stored as a number: it is always the sum of a part's movements. */
@Serializable
data class Movement(
    val id: String,
    val partId: String,
    val qty: Int,
    val reason: String,
    val by: String,
    val at: String,
    val invoiceId: String? = null,
    /** Whose bag the parts went into or came out of. Null is the shop's own shelf. */
    val technicianId: String? = null,
    /** What one piece cost, on purchases and on parts used. */
    val unitCostPaise: Long? = null,
    val supplierId: String? = null,
)

@Serializable data class Counters(val lastInvoice: Int = 0)
