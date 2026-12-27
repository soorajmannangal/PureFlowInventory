package com.pureflow.core

enum class Action { REJECT_REQUEST, ASSIGN_REQUEST, SEE_ALL_REQUESTS, INVOICE_ANYONE, CANCEL_INVOICE, CHANGE_STOCK, EDIT_LISTS, SEE_SALES, SEE_CUSTOMERS, MANAGE_INQUIRIES, MANAGE_USERS, RUN_APP }

private val OWNER_ONLY = setOf(Action.CANCEL_INVOICE, Action.MANAGE_USERS, Action.RUN_APP)

/**
 * Roles are enforced here, inside the app. Someone who extracted a phone's GitHub key could
 * bypass them; that trade-off was chosen so the backend stays GitHub only.
 */
fun User.can(action: Action): Boolean = active && when (role) {
    Role.OWNER -> admin || action != Action.RUN_APP
    Role.ACCOUNTANT -> action !in OWNER_ONLY
    Role.TECHNICIAN -> false
}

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
