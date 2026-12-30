package com.pureflow.core

import java.time.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Corrects a customer's details. Their requests and invoices follow, because they point at the customer. */
@Serializable @SerialName("save-customer")
data class SaveCustomer(override val id: String, override val by: String, override val at: String, val customer: Customer) : Op() {
    override val summary get() = "Change customer ${customer.name}"
    override fun run(db: Db, user: User): Map<String, String> {
        user.need(Action.SEE_CUSTOMERS)
        rule(customer.id in db.customers) { "Customer not found" }
        rule(phoneKey(customer.phone).length >= 6) { "Enter the customer's mobile number" }
        val other = db.customers.values.firstOrNull { it.id != customer.id && phoneKey(it.phone) == phoneKey(customer.phone) }
        rule(other == null) { "${other?.name} already has this number" }
        return mapOf(Folders.customers.write(customer.copy(
            name = name(customer.name, "customer name"), phone = customer.phone.trim(), address = customer.address.trim(), email = customer.email.trim(),
        )))
    }
}

@Serializable @SerialName("save-purifier")
data class SavePurifier(override val id: String, override val by: String, override val at: String, val purifier: Purifier) : Op() {
    override val summary get() = "Save purifier"
    override fun run(db: Db, user: User): Map<String, String> {
        val before = db.purifiers[purifier.id]
        rule(purifier.customerId in db.customers) { "Customer not found" }
        rule(before == null || before.customerId == purifier.customerId) { "That purifier belongs to another customer" }
        rule(user.canSee(before ?: purifier, db)) { "Your role does not allow this" }
        rule(purifier.brandId in db.brands) { "Choose a brand" }
        rule(db.models[purifier.modelId]?.brandId == purifier.brandId) { "Choose a model" }
        val serial = purifier.serial.trim()
        val same = db.purifiers.values.firstOrNull { serial.isNotEmpty() && it.id != purifier.id && it.brandId == purifier.brandId && it.serial.equals(serial, ignoreCase = true) }
        rule(same == null) { "${db.customers[same?.customerId]?.name ?: "Another customer"} already has a purifier with this serial number" }
        return mapOf(Folders.purifiers.write(purifier.copy(
            serial = serial, place = purifier.place.trim(), notes = purifier.notes.trim(),
            createdBy = before?.createdBy ?: by, createdAt = before?.createdAt ?: at,
        )))
    }
}

/** Sells a maintenance contract: the contract and its invoice are one save. */
@Serializable @SerialName("create-amc")
data class CreateAmc(
    override val id: String, override val by: String, override val at: String,
    val purifierId: String, val technicianId: String, val date: String,
    val from: String, val to: String, val visits: Int, val partsIncluded: Boolean, val firstVisit: String,
    val pricePaise: Long, val paidPaise: Long = 0, val payMethod: PayMethod = PayMethod.CASH,
) : Op() {
    override val summary get() = "New AMC"
    override fun run(db: Db, user: User): Map<String, String> {
        if (id in db.amcs) return emptyMap()
        user.need(Action.INVOICE_ANYONE)
        val purifier = db.purifiers[purifierId] ?: throw RuleException("Purifier not found")
        rule(technicianId in db.technicians) { "Choose a technician" }
        rule(LocalDate.parse(to) > LocalDate.parse(from)) { "The AMC ends before it starts" }
        rule(visits in 1..52) { "Enter how many visits are included" }
        rule(firstVisit in from..to) { "The first visit must be within the AMC" }
        rule(pricePaise >= 0) { "Amounts cannot be below zero" }
        rule(paidPaise in 0..pricePaise) { "The payment is more than the invoice" }
        val clash = db.amcs.values.firstOrNull { it.purifierId == purifierId && db.isValid(it) && it.from <= to && it.to >= from }
        rule(clash == null) { "This purifier already has an AMC in these dates" }
        val work = db.workTypes.values.firstOrNull { it.name.trim().equals("AMC", ignoreCase = true) } ?: WorkType("amc", "AMC")
        val invoice = Invoice(id, db.nextInvoiceNumber, date, purifier.customerId, null, technicianId, firstVisit, listOf(InvoiceLine(work.id, amountPaise = pricePaise)),
            "AMC from $from to $to, $visits visits" + if (partsIncluded) ", parts included" else "", by, at, purifierId = purifierId, amcId = id, gstRate = db.shop.chargedRate)
        return buildMap {
            if (work.id !in db.workTypes) this += Folders.workTypes.write(work)
            this += Folders.amcs.write(Amc(id, purifier.customerId, purifierId, from, to, visits, partsIncluded, id, by, at))
            this += Folders.invoices.write(invoice)
            this += Folders.COUNTERS to PrettyJson.encodeToString(Counters.serializer(), Counters(invoice.number)) + "\n"
            if (paidPaise > 0) this += Folders.payments.write(newPayment(user, "$id-paid", invoice, paidPaise, payMethod, date, "", null, at))
        }
    }
}

/** A technician's own payment is always in their hands; the office can note that a technician took it. */
internal fun newPayment(user: User, id: String, invoice: Invoice, paise: Long, method: PayMethod, date: String, note: String, takenBy: String?, at: String) =
    Payment(id, invoice.id, invoice.customerId, paise, method, date, note.trim(), if (user.role == Role.TECHNICIAN) user.technicianId else takenBy, user.username, at)

@Serializable @SerialName("record-payment")
data class RecordPayment(
    override val id: String, override val by: String, override val at: String,
    val invoiceId: String, val amountPaise: Long, val method: PayMethod, val date: String, val note: String = "", val technicianId: String? = null,
) : Op() {
    override val summary get() = "Payment received"
    override fun run(db: Db, user: User): Map<String, String> {
        if (id in db.payments) return emptyMap()
        val invoice = db.invoices[invoiceId]?.takeIf(user::canSee) ?: throw RuleException("Invoice not found")
        rule(invoice.cancelledAt == null) { "This invoice is already cancelled" }
        rule(amountPaise > 0) { "Enter the amount received" }
        val due = db.duePaise(invoice)
        rule(amountPaise <= due) { "Only ₹${due / 100}${if (due % 100 == 0L) "" else "." + (due % 100).toString().padStart(2, '0')} is still to be paid" }
        rule(technicianId == null || technicianId in db.technicians) { "Choose a technician" }
        return mapOf(Folders.payments.write(newPayment(user, id, invoice, amountPaise, method, date, note, technicianId, at)))
    }
}

/** Keeps the payment on record, but it no longer counts. */
@Serializable @SerialName("cancel-payment")
data class CancelPayment(override val id: String, override val by: String, override val at: String, val paymentId: String, val reason: String) : Op() {
    override val summary get() = "Cancel payment"
    override fun run(db: Db, user: User): Map<String, String> {
        val p = db.payments[paymentId] ?: throw RuleException("Payment not found")
        if (p.cancelledAt == at) return emptyMap()
        user.need(Action.CANCEL_PAYMENT)
        rule(p.cancelledAt == null) { "This payment is already cancelled" }
        return mapOf(Folders.payments.write(p.copy(cancelledAt = at, cancelledBy = by, cancelReason = name(reason, "reason"))))
    }
}

@Serializable @SerialName("hand-over-cash")
data class HandOverCash(override val id: String, override val by: String, override val at: String, val technicianId: String, val amountPaise: Long) : Op() {
    override val summary get() = "Cash handed over"
    override fun run(db: Db, user: User): Map<String, String> {
        if (id in db.handovers) return emptyMap()
        user.need(Action.TAKE_CASH)
        rule(amountPaise > 0) { "Enter the amount received" }
        rule(amountPaise <= (db.cashWithTechnicians()[technicianId] ?: 0)) { "That is more than the cash they have" }
        return mapOf(Folders.handovers.write(Handover(id, technicianId, amountPaise, by, at)))
    }
}

@Serializable @SerialName("save-shop")
data class SaveShop(override val id: String, override val by: String, override val at: String, val shop: Shop) : Op() {
    override val summary get() = "Change shop details"
    override fun run(db: Db, user: User): Map<String, String> {
        user.need(Action.MANAGE_SHOP)
        val s = shop.copy(
            name = name(shop.name, "shop name"), address = shop.address.trim(), phone = shop.phone.trim(), email = shop.email.trim(), upiId = shop.upiId.trim(),
            gstin = shop.gstin.trim().uppercase(), gstCode = shop.gstCode.trim(), state = shop.state.trim(), footer = shop.footer.trim(),
        )
        rule(s.upiId.isEmpty() || UPI.matches(s.upiId)) { "A UPI ID looks like name@bank" }
        rule(s.gstin.isEmpty() || GSTIN.matches(s.gstin)) { "A GST number has 15 letters and digits" }
        rule(s.gstRate in 0..10_000) { "Check the GST rate" }
        rule((s.logo?.length ?: 0) <= 150_000) { "That photo is too large" }
        return mapOf(Folders.SHOP to PrettyJson.encodeToString(Shop.serializer(), s) + "\n")
    }

    companion object {
        val UPI = Regex("[A-Za-z0-9._-]{2,}@[A-Za-z0-9.-]{2,}")
        val GSTIN = Regex("[0-9]{2}[A-Z0-9]{13}")
    }
}

/** Plans the visit, or notes how it is going. */
@Serializable @SerialName("update-job")
data class UpdateJob(
    override val id: String, override val by: String, override val at: String,
    val requestId: String, val date: String?, val time: String?, val status: JobStatus, val note: String = "",
) : Op() {
    override val summary get() = "Update visit"
    override fun run(db: Db, user: User): Map<String, String> {
        val before = db.job(requestId)
        if (before.at == at && before.by == by) return emptyMap()
        rule(user.canUpdateJob(openRequest(db, requestId))) { "Your role does not allow this" }
        return mapOf(Folders.jobs.write(before.copy(date = date, time = time.takeIf { date != null }, status = status, note = note.trim(), by = by, at = at,
            notHomeAt = before.notHomeAt + listOfNotNull(at.takeIf { status == JobStatus.NOT_HOME && before.status != JobStatus.NOT_HOME }))))
    }
}

@Serializable @SerialName("add-job-photo")
data class AddJobPhoto(override val id: String, override val by: String, override val at: String, val requestId: String, val after: Boolean) : Op() {
    override val summary get() = "Add job photo"
    override fun run(db: Db, user: User): Map<String, String> {
        val request = db.requests[requestId]?.takeIf(user::canSee) ?: throw RuleException("Request not found")
        val job = db.job(request.id)
        if (job.photos.any { it.id == id }) return emptyMap()
        rule(job.photos.size < MAX_JOB_PHOTOS) { "A job can have $MAX_JOB_PHOTOS photos" }
        return mapOf(Folders.jobs.write(job.copy(photos = job.photos + JobPhoto(id, after, by, at))))
    }
}

@Serializable @SerialName("save-follow-up")
data class SaveFollowUp(override val id: String, override val by: String, override val at: String, val followUp: FollowUp) : Op() {
    override val summary get() = if (followUp.stopped) "Stop service reminder" else "Plan service call"
    override fun run(db: Db, user: User): Map<String, String> {
        val invoice = db.invoices[followUp.invoiceId]?.takeIf(user::canSee) ?: throw RuleException("Invoice not found")
        rule(followUp.stopped || followUp.callAgainOn != null) { "Choose when to call again" }
        return mapOf(Folders.followUps.write(followUp.copy(invoiceId = invoice.id, note = followUp.note.trim(), by = by, at = at)))
    }
}

@Serializable @SerialName("save-supplier")
data class SaveSupplier(override val id: String, override val by: String, override val at: String, val supplier: Supplier) : Op() {
    override val summary get() = "Save supplier ${supplier.name}"
    override fun run(db: Db, user: User): Map<String, String> {
        user.need(Action.EDIT_LISTS)
        val s = supplier.copy(name = name(supplier.name, "supplier's name"))
        unique(db.suppliers.values, s.id, s.name, "Supplier", Supplier::id, Supplier::name)
        return mapOf(Folders.suppliers.write(s))
    }
}

/** Moves parts from the shelf into a technician's bag, or back when [qty] is negative. The shop's total stays the same. */
@Serializable @SerialName("move-stock")
data class MoveStock(override val id: String, override val by: String, override val at: String, val partId: String, val technicianId: String, val qty: Int) : Op() {
    override val summary get() = if (qty > 0) "Give parts to a technician" else "Take parts back"
    override fun run(db: Db, user: User): Map<String, String> {
        if ("$id-in" in db.movements) return emptyMap()
        user.need(Action.CHANGE_STOCK)
        val part = db.parts[partId] ?: throw RuleException("Part not found")
        val technician = db.technicians[technicianId] ?: throw RuleException("Choose a technician")
        rule(qty != 0 && qty in -1_000_000..1_000_000) { "Enter a quantity" }
        rule(qty < 0 || technician.active) { "That technician is not active" }
        val (from, to) = if (qty > 0) null to technicianId else technicianId to null
        val n = kotlin.math.abs(qty)
        val have = db.stockAt(partId, from)
        rule(n <= have) { if (from == null) "Only $have of ${part.name} in stock" else "${technician.name} has only $have" }
        val why = if (qty > 0) "Given to ${technician.name}" else "Taken back from ${technician.name}"
        return mapOf(
            Folders.movements.write(Movement("$id-out", partId, -n, why, by, at, technicianId = from)),
            Folders.movements.write(Movement("$id-in", partId, n, why, by, at, technicianId = to)),
        )
    }
}

/** What the shop wants to sell in a month. Zero means no target. */
@Serializable data class Target(val monthlyPaise: Long = 0)

@Serializable @SerialName("save-target")
data class SaveTarget(override val id: String, override val by: String, override val at: String, val target: Target) : Op() {
    override val summary get() = "Change sales target"
    override fun run(db: Db, user: User): Map<String, String> {
        user.need(Action.SEE_REPORTS)
        rule(target.monthlyPaise >= 0) { "Amounts cannot be below zero" }
        return mapOf(Folders.TARGET to PrettyJson.encodeToString(Target.serializer(), target) + "\n")
    }
}
