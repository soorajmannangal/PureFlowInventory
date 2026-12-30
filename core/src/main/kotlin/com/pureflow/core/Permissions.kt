package com.pureflow.core

enum class Action { REJECT_REQUEST, ASSIGN_REQUEST, SEE_ALL_REQUESTS, INVOICE_ANYONE, CANCEL_INVOICE, CHANGE_STOCK, EDIT_LISTS, SEE_SALES, SEE_CUSTOMERS, MANAGE_INQUIRIES, MANAGE_USERS, MANAGE_SHOP, SEE_REPORTS, TAKE_CASH, CANCEL_PAYMENT, RUN_APP }

private val OWNER_ONLY = setOf(Action.CANCEL_INVOICE, Action.CANCEL_PAYMENT, Action.MANAGE_USERS, Action.MANAGE_SHOP, Action.SEE_REPORTS, Action.RUN_APP)

/**
 * Roles are enforced here, inside the app. Someone who extracted a phone's GitHub key could
 * bypass them; that trade-off was chosen so the backend stays GitHub only.
 */
fun User.can(action: Action): Boolean = active && when (role) {
    Role.OWNER -> admin || action != Action.RUN_APP
    Role.ACCOUNTANT -> action !in OWNER_ONLY
    Role.TECHNICIAN -> false
}

/** A real owner of the shop, not the engineering admin. */
val User.isShopOwner: Boolean get() = active && role == Role.OWNER && !admin

/**
 * Only the engineering admin and the one owner they chose may delete or deactivate users. Other owners must
 * not learn that such an owner exists, so nothing they see may tell the two kinds of owner apart.
 */
fun User.canRemoveUsers(db: Db): Boolean = can(Action.MANAGE_USERS) && (admin || db.adminOwner == username)

/** Other owners cannot change any owner's login, or they could take over the right to remove users. */
fun User.canChangeLogin(of: User, db: Db): Boolean = can(Action.MANAGE_USERS) && canSee(of) && (canRemoveUsers(db) || username == of.username || of.role != Role.OWNER)

/** People look after their own profile; an owner can help anyone. */
fun User.canSeeProfile(of: User): Boolean = active && (username == of.username || (can(Action.MANAGE_USERS) && canSee(of)))

/** The engineering admin is not shown to the shop's owners and staff. */
fun User.canSee(other: User): Boolean = !other.admin || admin || username == other.username

fun User.canSee(request: ServiceRequest): Boolean =
    can(Action.SEE_ALL_REQUESTS) || request.createdBy == username || isAssigned(request)

fun User.isAssigned(request: ServiceRequest): Boolean =
    technicianId != null && request.technicianId == technicianId

fun User.canSee(invoice: Invoice): Boolean =
    can(Action.INVOICE_ANYONE) || invoice.createdBy == username || (technicianId != null && invoice.technicianId == technicianId)

fun User.canInvoice(request: ServiceRequest): Boolean =
    active && request.status == RequestStatus.PLACED && (can(Action.INVOICE_ANYONE) || isAssigned(request))

/** Technicians see the purifiers of customers they have a job with. */
fun User.canSee(purifier: Purifier, db: Db): Boolean =
    can(Action.SEE_CUSTOMERS) || (active && db.requests.values.any { it.customerId == purifier.customerId && canSee(it) })

fun User.canSee(payment: Payment, db: Db): Boolean =
    can(Action.INVOICE_ANYONE) || (active && db.invoices[payment.invoiceId]?.let(::canSee) == true)

/** Whoever does a job may note how it is going. */
fun User.canUpdateJob(request: ServiceRequest): Boolean = canInvoice(request)
