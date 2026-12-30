package com.pureflow.core

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.random.Random
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A save that breaks a business rule. The message is shown to the user as it is. */
class RuleException(message: String) : Exception(message)

fun newId(): String =
    LocalDateTime.now(ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss")) +
        "-" + Random.nextInt(0x1000000).toString(16).padStart(6, '0')

@Serializable
data class NewCustomer(val name: String, val phone: String, val address: String = "", val email: String = "")

/**
 * One save. It is re-applied to the newest data whenever someone else saved first, and it may be
 * replayed after a lost connection, so applying the same op twice must change nothing.
 * New records take the op's [id], which is how a replay is recognised.
 */
@Serializable
sealed class Op {
    abstract val id: String
    abstract val by: String
    abstract val at: String
    abstract val summary: String

    /** The engineering admin who did this while working as [by], or null. Kept in the history, never in the records. */
    var helper: String? = null

    fun helpedBy(username: String): Op = apply { helper = username }

    /** Returns the files to write, or an empty map if this op is already in [db]. */
    protected abstract fun run(db: Db, user: User): Map<String, String?>

    /** The files to write; a null text removes a file. */
    fun apply(db: Db): Map<String, String?> {
        val user = db.users[by]?.takeIf { it.active } ?: throw RuleException("Your login is no longer active")
        rule(helper == null || db.users[helper]?.let { it.active && it.admin } == true) { "Only the engineering admin can work as someone else" }
        val reset = db.settings.resetAt
        rule(reset == null || Instant.parse(at) >= Instant.parse(reset)) { "The data was reset to zero after you entered this" }
        return run(db, user).filter { (path, text) -> db.files[path] != text }
    }
}

internal fun rule(ok: Boolean, message: () -> String) { if (!ok) throw RuleException(message()) }
internal fun User.need(action: Action) = rule(can(action)) { "Your role does not allow this" }
internal fun name(text: String, what: String): String =
    text.trim().also { rule(it.isNotEmpty()) { "Enter the $what" } }
internal fun <T> unique(all: Collection<T>, id: String, name: String, what: String, idOf: (T) -> String, nameOf: (T) -> String) =
    rule(all.none { idOf(it) != id && nameOf(it).trim().equals(name, ignoreCase = true) }) { "$what \"$name\" already exists" }

private fun resolveCustomer(db: Db, opId: String, customerId: String?, new: NewCustomer?): Pair<Customer, Map<String, String>> {
    if (customerId != null) {
        return (db.customers[customerId] ?: throw RuleException("Customer not found")) to emptyMap()
    }
    val n = new ?: throw RuleException("Choose a customer")
    rule(phoneKey(n.phone).length >= 6) { "Enter the customer's mobile number" }
    // Someone else may have added the same number in the meantime: use theirs.
    db.customerByPhone(n.phone)?.let { return it to emptyMap() }
    val c = Customer(opId, name(n.name, "customer name"), n.phone.trim(), n.address.trim(), n.email.trim())
    return c to mapOf(Folders.customers.write(c))
}

@Serializable @SerialName("save-brand")
data class SaveBrand(override val id: String, override val by: String, override val at: String, val brand: Brand) : Op() {
    override val summary get() = "Save brand ${brand.name}"
    override fun run(db: Db, user: User): Map<String, String> {
        user.need(Action.EDIT_LISTS)
        val b = brand.copy(name = name(brand.name, "brand name"))
        unique(db.brands.values, b.id, b.name, "Brand", Brand::id, Brand::name)
        return mapOf(Folders.brands.write(b))
    }
}

@Serializable @SerialName("save-model")
data class SaveModel(override val id: String, override val by: String, override val at: String, val model: Model) : Op() {
    override val summary get() = "Save model ${model.name}"
    override fun run(db: Db, user: User): Map<String, String> {
        user.need(Action.EDIT_LISTS)
        rule(model.brandId in db.brands) { "Choose a brand" }
        val m = model.copy(name = name(model.name, "model name"))
        unique(db.models.values.filter { it.brandId == m.brandId }, m.id, m.name, "Model", Model::id, Model::name)
        return mapOf(Folders.models.write(m))
    }
}

@Serializable @SerialName("save-technician")
data class SaveTechnician(override val id: String, override val by: String, override val at: String, val technician: Technician) : Op() {
    override val summary get() = "Save technician ${technician.name}"
    override fun run(db: Db, user: User): Map<String, String> {
        user.need(Action.EDIT_LISTS)
        val t = technician.copy(name = name(technician.name, "technician's name"))
        unique(db.technicians.values, t.id, t.name, "Technician", Technician::id, Technician::name)
        return mapOf(Folders.technicians.write(t))
    }
}

@Serializable @SerialName("save-work-type")
data class SaveWorkType(override val id: String, override val by: String, override val at: String, val workType: WorkType) : Op() {
    override val summary get() = "Save work type ${workType.name}"
    override fun run(db: Db, user: User): Map<String, String> {
        user.need(Action.EDIT_LISTS)
        val w = workType.copy(name = name(workType.name, "work type"))
        unique(db.workTypes.values, w.id, w.name, "Work type", WorkType::id, WorkType::name)
        return mapOf(Folders.workTypes.write(w))
    }
}

/** Creates or edits a part. [openingQty] is recorded as a movement, and only for a new part. */
@Serializable @SerialName("save-part")
data class SavePart(
    override val id: String, override val by: String, override val at: String, val part: Part, val openingQty: Int = 0,
    /** Null leaves the prices as they are. */
    val price: PartPrice? = null,
) : Op() {
    override val summary get() = "Save part ${part.name}"
    override fun run(db: Db, user: User): Map<String, String> {
        user.need(Action.EDIT_LISTS)
        rule(openingQty >= 0) { "Opening quantity cannot be below zero" }
        rule(part.lowStockAt >= 0) { "Low-stock level cannot be below zero" }
        val p = part.copy(name = name(part.name, "part name"))
        unique(db.parts.values, p.id, p.name, "Part", Part::id, Part::name)
        val price = price?.copy(partId = p.id, gstCode = price.gstCode.trim())
        rule((price?.costPaise ?: 0) >= 0 && (price?.salePaise ?: 0) >= 0) { "Prices cannot be below zero" }
        rule(price?.supplierId == null || price.supplierId in db.suppliers) { "Supplier not found" }
        val opening = Movement(id, p.id, openingQty, "Opening stock", by, at, unitCostPaise = price?.costPaise)
        return mapOf(Folders.parts.write(p)) + (if (price != null) mapOf(Folders.partPrices.write(price)) else emptyMap()) +
            if (p.id !in db.parts && openingQty > 0) mapOf(Folders.movements.write(opening)) else emptyMap()
    }
}

@Serializable @SerialName("adjust-stock")
data class AdjustStock(
    override val id: String, override val by: String, override val at: String,
    val partId: String, val change: Int, val reason: String = "",
    /** What one piece cost, when this was a purchase. It becomes the part's purchase price. */
    val unitCostPaise: Long? = null, val supplierId: String? = null,
) : Op() {
    override val summary get() = "Change stock by $change"
    override fun run(db: Db, user: User): Map<String, String> {
        if (id in db.movements) return emptyMap()
        user.need(Action.CHANGE_STOCK)
        val part = db.parts[partId] ?: throw RuleException("Part not found")
        rule(change != 0) { "Enter a quantity to add or remove" }
        val have = db.stockAt(partId, null)
        rule(have.toLong() + change >= 0) { "Only $have of ${part.name} in stock" }
        rule(have.toLong() + change <= 1_000_000) { "That quantity is too large" }
        rule((unitCostPaise ?: 0) >= 0) { "Prices cannot be below zero" }
        rule(supplierId == null || supplierId in db.suppliers) { "Supplier not found" }
        val bought = change > 0 && (unitCostPaise != null || supplierId != null)
        val why = reason.trim().ifEmpty { if (bought) "Purchase" else "Manual change" }
        return buildMap {
            this += Folders.movements.write(Movement(id, partId, change, why, by, at, unitCostPaise = unitCostPaise, supplierId = supplierId))
            if (bought) {
                val price = db.partPrices[partId] ?: PartPrice(partId)
                this += Folders.partPrices.write(price.copy(costPaise = unitCostPaise ?: price.costPaise, supplierId = supplierId ?: price.supplierId))
            }
        }
    }
}

@Serializable @SerialName("create-request")
data class CreateRequest(
    override val id: String, override val by: String, override val at: String,
    val customerId: String? = null, val newCustomer: NewCustomer? = null,
    val brandId: String, val modelId: String, val details: String, val underWarranty: Boolean,
    val requestDate: String, val technicianId: String? = null,
    val purifierId: String? = null,
    /** Also notes the purifier under the customer, unless one of this model is already there. */
    val addPurifier: Boolean = false,
    val visitDate: String? = null, val visitTime: String? = null,
) : Op() {
    override val summary get() = "New service request"
    override fun run(db: Db, user: User): Map<String, String> {
        if (id in db.requests) return emptyMap()
        rule(brandId in db.brands) { "Choose a brand" }
        rule(db.models[modelId]?.brandId == brandId) { "Choose a model" }
        if (technicianId != null) {
            user.need(Action.ASSIGN_REQUEST)
            rule(db.technicians[technicianId]?.active == true) { "That technician is not active" }
        }
        val (customer, files) = resolveCustomer(db, id, customerId, newCustomer)
        // A technician's own request is their job; an accountant or owner can reassign it.
        val assignee = technicianId ?: user.technicianId.takeIf { user.role == Role.TECHNICIAN }
        rule(purifierId == null || db.purifiers[purifierId]?.customerId == customer.id) { "That purifier belongs to another customer" }
        val known = purifierId ?: db.purifiersOf(customer.id).firstOrNull { it.active && it.modelId == modelId }?.id
        val added = if (known == null && addPurifier) Purifier(id, customer.id, brandId, modelId, createdBy = by, createdAt = at) else null
        val request = Folders.requests.write(
            ServiceRequest(id, customer.id, brandId, modelId, details.trim(), underWarranty, requestDate,
                technicianId = assignee, createdBy = by, createdAt = at, purifierId = purifierId ?: added?.id),
        )
        return files + request + (if (added == null) emptyMap() else mapOf(Folders.purifiers.write(added))) + if (visitDate == null) emptyMap() else mapOf(Folders.jobs.write(Job(id, visitDate, visitTime, by = by, at = at)))
    }
}

internal fun openRequest(db: Db, id: String): ServiceRequest {
    val r = db.requests[id] ?: throw RuleException("Request not found")
    rule(r.status == RequestStatus.PLACED) { "This request is already ${r.status.label.lowercase()}" }
    return r
}

@Serializable @SerialName("assign-request")
data class AssignRequest(
    override val id: String, override val by: String, override val at: String,
    val requestId: String, val technicianId: String,
) : Op() {
    override val summary get() = "Assign request"
    override fun run(db: Db, user: User): Map<String, String> {
        user.need(Action.ASSIGN_REQUEST)
        rule(db.technicians[technicianId]?.active == true) { "That technician is not active" }
        return mapOf(Folders.requests.write(openRequest(db, requestId).copy(technicianId = technicianId)))
    }
}

@Serializable @SerialName("reject-request")
data class RejectRequest(
    override val id: String, override val by: String, override val at: String,
    val requestId: String, val reason: String,
) : Op() {
    override val summary get() = "Reject request"
    override fun run(db: Db, user: User): Map<String, String> {
        db.requests[requestId]?.let { if (it.status == RequestStatus.REJECTED && it.resolvedAt == at) return emptyMap() }
        user.need(Action.REJECT_REQUEST)
        val why = name(reason, "reason")
        return mapOf(Folders.requests.write(
            openRequest(db, requestId).copy(status = RequestStatus.REJECTED, rejectReason = why, resolvedAt = at),
        ))
    }
}

/** Adds a sale inquiry, or changes the details of an open one. */
@Serializable @SerialName("save-inquiry")
data class SaveInquiry(
    override val id: String, override val by: String, override val at: String, val inquiry: Inquiry, val isNew: Boolean,
) : Op() {
    override val summary get() = "Save inquiry ${inquiry.name}"
    override fun run(db: Db, user: User): Map<String, String> {
        val before = db.inquiries[inquiry.id]
        if (isNew && before != null) return emptyMap()
        user.need(Action.MANAGE_INQUIRIES)
        rule(phoneKey(inquiry.phone).length >= 6) { "Enter the phone number" }
        val clean = inquiry.copy(
            name = name(inquiry.name, "customer's name"), phone = inquiry.phone.trim(), place = inquiry.place.trim(), address = inquiry.address.trim(),
            interest = inquiry.interest.trim(), notes = inquiry.notes.trim(), createdBy = by, createdAt = at,
            status = InquiryStatus.OPEN, closedAt = null, lostReason = null,
        )
        if (isNew) return mapOf(Folders.inquiries.write(clean))
        rule(before != null) { "Inquiry not found" }
        rule(before!!.status == InquiryStatus.OPEN) { "This inquiry is already closed" }
        return mapOf(Folders.inquiries.write(clean.copy(createdBy = before.createdBy, createdAt = before.createdAt)))
    }
}

/** Closes an inquiry as sold or not sold, or opens it again. */
@Serializable @SerialName("set-inquiry-status")
data class SetInquiryStatus(
    override val id: String, override val by: String, override val at: String,
    val inquiryId: String, val status: InquiryStatus, val reason: String = "",
) : Op() {
    override val summary get() = "Mark inquiry as ${status.label.lowercase()}"
    override fun run(db: Db, user: User): Map<String, String> {
        user.need(Action.MANAGE_INQUIRIES)
        val q = db.inquiries[inquiryId] ?: throw RuleException("Inquiry not found")
        if (q.status == status) return emptyMap()
        rule(q.status == InquiryStatus.OPEN || status == InquiryStatus.OPEN) { "This inquiry is already closed" }
        return mapOf(Folders.inquiries.write(q.copy(
            status = status, closedAt = if (status == InquiryStatus.OPEN) null else at,
            lostReason = if (status == InquiryStatus.LOST) name(reason, "reason") else null,
        )))
    }
}

@Serializable @SerialName("create-invoice")
data class CreateInvoice(
    override val id: String, override val by: String, override val at: String,
    val customerId: String? = null, val newCustomer: NewCustomer? = null,
    val requestId: String? = null, val technicianId: String,
    val date: String, val nextServiceDate: String,
    val lines: List<InvoiceLine>, val notes: String = "",
    val purifierId: String? = null, val amcId: String? = null,
    /** Money received on the spot. */
    val paidPaise: Long = 0, val payMethod: PayMethod = PayMethod.CASH,
) : Op() {
    override val summary get() = "New invoice"
    override fun run(db: Db, user: User): Map<String, String> {
        if (id in db.invoices) return emptyMap()
        val request = requestId?.let { openRequest(db, it) }
        rule(user.can(Action.INVOICE_ANYONE) || (request != null && user.canInvoice(request))) {
            "You can only invoice jobs assigned to you"
        }
        rule(user.can(Action.INVOICE_ANYONE) || technicianId == user.technicianId) { "You can only invoice your own work" }
        rule(technicianId in db.technicians) { "Choose a technician" }
        rule(nextServiceDate >= date) { "The next service date is before the invoice date" }
        rule(lines.isNotEmpty()) { "Add at least one item" }
        for (line in lines) {
            rule(line.workTypeId in db.workTypes) { "Choose a work type for every item" }
            rule(line.amountPaise >= 0) { "Amounts cannot be below zero" }
            if (line.partId != null) {
                rule(line.partId in db.parts) { "Part not found" }
                rule(line.qty > 0) { "Enter a quantity for every part" }
            }
        }
        val used = lines.filter { it.partId != null }.groupBy { it.partId!! }.mapValues { (_, l) -> l.sumOf { it.qty.toLong() } }
        for ((partId, qty) in used) {
            val have = db.stockFor(partId, technicianId)
            rule(qty <= have) { "Only $have of ${db.parts.getValue(partId).name} left in stock" }
        }
        val (customer, files) = resolveCustomer(db, id, customerId ?: request?.customerId, newCustomer)
        rule(request == null || request.customerId == customer.id) { "That request belongs to another customer" }
        val purifier = purifierId ?: request?.let(db::purifierOf)?.id
        rule(purifier == null || db.purifiers[purifier]?.customerId == customer.id) { "That purifier belongs to another customer" }
        rule(amcId == null || db.amcs[amcId]?.customerId == customer.id) { "That AMC belongs to another customer" }
        val total = lines.sumOf { it.amountPaise }
        rule(paidPaise in 0..total) { "The payment is more than the invoice" }

        val number = db.nextInvoiceNumber
        val invoice = Invoice(id, number, date, customer.id, requestId, technicianId, nextServiceDate,
            lines.map { if (it.partId == null) it.copy(qty = 0) else it }, notes.trim(), by, at,
            purifierId = purifier, amcId = amcId, gstRate = db.shop.chargedRate)
        return buildMap {
            putAll(files)
            this += Folders.invoices.write(invoice)
            put(Folders.COUNTERS, PrettyJson.encodeToString(Counters.serializer(), Counters(number)) + "\n")
            for ((partId, qty) in used) {
                val bag = minOf(qty.toInt(), db.stockAt(partId, technicianId).coerceAtLeast(0))
                val shelf = qty.toInt() - bag
                fun used(suffix: String, n: Int, from: String?) {
                    if (n > 0) this += Folders.movements.write(
                        Movement("$id-$partId$suffix", partId, -n, "Used on ${invoice.label}", by, at, id, from, db.partPrices[partId]?.costPaise),
                    )
                }
                used("", shelf, null)
                used("-bag", bag, technicianId)
            }
            if (paidPaise > 0) this += Folders.payments.write(newPayment(user, "$id-paid", invoice, paidPaise, payMethod, date, "", null, at))
            if (request != null) {
                this += Folders.requests.write(
                    request.copy(status = RequestStatus.RESOLVED, resolvedAt = at, invoiceId = id, technicianId = technicianId),
                )
            }
        }
    }
}

/** Keeps the invoice on record, returns its parts to stock and reopens its request. */
@Serializable @SerialName("cancel-invoice")
data class CancelInvoice(
    override val id: String, override val by: String, override val at: String,
    val invoiceId: String, val reason: String,
) : Op() {
    override val summary get() = "Cancel invoice"
    override fun run(db: Db, user: User): Map<String, String> {
        val invoice = db.invoices[invoiceId] ?: throw RuleException("Invoice not found")
        if (invoice.cancelledAt == at) return emptyMap()
        user.need(Action.CANCEL_INVOICE)
        rule(invoice.cancelledAt == null) { "This invoice is already cancelled" }
        rule(db.paidPaise(invoice) == 0L) { "Cancel its payments first" }
        val contract = db.amcs.values.firstOrNull { it.invoiceId == invoiceId }
        rule(contract == null || db.visitsDone(contract) == 0) { "Visits were already made under this AMC" }
        val why = name(reason, "reason")
        return buildMap {
            this += Folders.invoices.write(invoice.copy(cancelledAt = at, cancelReason = why))
            for (m in db.movements.values.filter { it.invoiceId == invoiceId }) {
                val suffix = if (m.technicianId == null) "" else "-bag"
                this += Folders.movements.write(
                    Movement("$id-${m.partId}$suffix", m.partId, -m.qty, "Returned from ${invoice.label}", by, at, invoiceId, m.technicianId, m.unitCostPaise),
                )
            }
            invoice.requestId?.let { db.requests[it] }?.let {
                this += Folders.requests.write(it.copy(status = RequestStatus.PLACED, resolvedAt = null, invoiceId = null))
            }
        }
    }
}

/** Adds a user, or changes their name, role or access. It never touches their password. */
@Serializable @SerialName("save-user")
data class SaveUser(
    override val id: String, override val by: String, override val at: String,
    val target: User, val isNew: Boolean,
    /** A technician entry to create together with the login; [target] then points at it. */
    val newTechnician: Technician? = null,
) : Op() {
    override val summary get() = (if (isNew) "Add user " else "Change user ") + target.name
    override fun run(db: Db, user: User): Map<String, String> {
        val before = db.users[target.username]
        val u = target.copy(name = name(target.name, "person's name"), password = before?.password)
        if (isNew && before == u) return emptyMap()
        user.need(Action.MANAGE_USERS)
        rule(isNew || before == null || user.canSee(before)) { "User not found" }
        rule(before == null || user.canChangeLogin(before, db)) { "Your role does not allow this" }
        rule(user.admin || !u.admin) { "Your role does not allow this" }
        rule(!u.admin || u.role == Role.OWNER) { "An engineering admin has full access" }
        if (isNew) {
            rule(USERNAME.matches(u.username)) { "Use 2 to 31 small letters, digits, dots or dashes for the username" }
            rule(before == null && u.username !in db.formerUsers) { "The username \"${u.username}\" is already taken" }
        } else {
            rule(before != null) { "User not found" }
        }
        rule(isNew || before == null || u.active == before.active || user.canRemoveUsers(db)) { "Your role does not allow this" }
        if (u.username == by) {
            rule(u.active && u.role == Role.OWNER && u.admin == user.admin) { "You cannot remove your own owner access" }
        }
        val files = mutableMapOf<String, String>()
        if (newTechnician != null && newTechnician.id !in db.technicians) {
            val t = newTechnician.copy(name = name(newTechnician.name, "technician's name"))
            unique(db.technicians.values.filter { it.active }, t.id, t.name, "Technician", Technician::id, Technician::name)
            files += Folders.technicians.write(t)
        }
        if (u.role == Role.TECHNICIAN) {
            rule(u.technicianId != null && (u.technicianId in db.technicians || u.technicianId == newTechnician?.id)) {
                "Choose who this login belongs to in the technician list"
            }
        }
        val same = db.users.values.firstOrNull { it.username != u.username && it.active && u.active && u.technicianId != null && it.technicianId == u.technicianId }
        rule(same == null) { "${same?.name} already uses that technician entry" }
        files += Folders.users.write(u)
        return files
    }

    companion object {
        val USERNAME = Regex("[a-z0-9][a-z0-9._-]{1,30}")
    }
}

/** Clears a password so its owner chooses a new one. [previous] stops a replay from clearing the new one. */
@Serializable @SerialName("reset-password")
data class ResetPassword(
    override val id: String, override val by: String, override val at: String,
    val username: String, val previous: PasswordHash,
) : Op() {
    override val summary get() = "Reset password of $username"
    override fun run(db: Db, user: User): Map<String, String> {
        val target = db.users[username] ?: throw RuleException("User not found")
        if (target.password == null) return emptyMap()
        user.need(Action.MANAGE_USERS)
        rule(user.canSee(target)) { "User not found" }
        rule(user.canChangeLogin(target, db)) { "Your role does not allow this" }
        rule(target.password == previous) { "${target.name} has just chosen a new password" }
        return mapOf(Folders.users.write(target.copy(password = null)))
    }
}

private fun User.needProfile(db: Db, of: String) {
    val other = db.users[of] ?: throw RuleException("User not found")
    rule(canSeeProfile(other)) { "Your role does not allow this" }
}

/** Saves the contact details of a profile. The photo and ID card have their own saves. */
@Serializable @SerialName("save-profile")
data class SaveProfile(override val id: String, override val by: String, override val at: String, val profile: Profile) : Op() {
    override val summary get() = "Save profile of ${profile.username}"
    override fun run(db: Db, user: User): Map<String, String> {
        user.needProfile(db, profile.username)
        rule(profile.phone.isBlank() || phoneKey(profile.phone).length >= 6) { "Check the phone number" }
        return mapOf(Folders.profiles.write(db.profile(profile.username).copy(
            phone = profile.phone.trim(), address = profile.address.trim(),
            emergencyName = profile.emergencyName.trim(), emergencyPhone = profile.emergencyPhone.trim(),
        )))
    }
}

/** Sets the profile photo, or removes it when [photo] is null. */
@Serializable @SerialName("save-photo")
data class SavePhoto(override val id: String, override val by: String, override val at: String, val username: String, val photo: String?) : Op() {
    override val summary get() = "Save photo of $username"
    override fun run(db: Db, user: User): Map<String, String> {
        user.needProfile(db, username)
        rule((photo?.length ?: 0) <= 150_000) { "That photo is too large" }
        return mapOf(Folders.profiles.write(db.profile(username).copy(photo = photo)))
    }
}

/** Saves an ID card, or removes it when [type] is null. */
@Serializable @SerialName("save-id-card")
data class SaveIdCard(
    override val id: String, override val by: String, override val at: String,
    val card: IdCard, val type: IdType?, val last: String,
) : Op() {
    override val summary get() = if (type == null) "Remove ID card of ${card.username}" else "Save ID card of ${card.username}"
    override fun run(db: Db, user: User): Map<String, String> {
        user.needProfile(db, card.username)
        val profile = db.profile(card.username)
        if (type == null) {
            return mapOf(Folders.idCards.write(IdCard(card.username)), Folders.profiles.write(profile.copy(idType = null, idLast = "", idAddedAt = null)))
        }
        rule(card.content != null) { "Add the ID card again" }
        rule(last.length <= 4) { "The profile shows only the last four characters" }
        return mapOf(Folders.idCards.write(card), Folders.profiles.write(profile.copy(idType = type, idLast = last, idAddedAt = at)))
    }
}

/** Removes cards that were encrypted by versions up to 2.7.0, so that people can add them again. */
@Serializable @SerialName("remove-locked-cards")
data class RemoveLockedCards(override val id: String, override val by: String, override val at: String) : Op() {
    override val summary get() = "Remove encrypted ID cards"
    override fun run(db: Db, user: User): Map<String, String?> {
        user.need(Action.MANAGE_USERS)
        return buildMap {
            for (username in db.lockedCards) {
                put(Folders.idCards.path(username), null)
                db.profiles[username]?.let { this += Folders.profiles.write(it.copy(idType = null, idLast = "", idAddedAt = null)) }
            }
        }
    }
}

/** Set up the encryption of ID cards. Kept because a phone may still have one waiting from an older version. */
@Serializable @SerialName("set-id-key")
data class SetIdKey(override val id: String, override val by: String, override val at: String) : Op() {
    override val summary get() = "Set the lock for ID cards"
    override fun run(db: Db, user: User): Map<String, String> = emptyMap()
}

/**
 * Removes a login for good. Records they made stay, with their name. Their open jobs go back to
 * "not assigned". Only the admin owner and the engineering admin may do this, and nobody can delete themselves.
 */
@Serializable @SerialName("delete-user")
data class DeleteUser(override val id: String, override val by: String, override val at: String, val username: String, val name: String) : Op() {
    override val summary get() = "Delete user $name"
    override fun run(db: Db, user: User): Map<String, String?> {
        if (username !in db.users && username in db.formerUsers) return emptyMap()
        user.need(Action.MANAGE_USERS)
        rule(username != by) { "You cannot delete your own account" }
        rule(user.canRemoveUsers(db)) { "Your role does not allow this" }
        val target = db.users[username]?.takeIf { user.canSee(it) } ?: throw RuleException("User not found")
        val files = mutableMapOf<String, String?>(
            Folders.users.path(username) to null,
            Folders.formerUsers.write(FormerUser(username, target.name, target.role, target.admin, at, by)),
        )
        val theirs = listOf(Folders.profiles.path(username), Folders.idCards.path(username)) + db.devices.values.filter { it.username == username }.map { Folders.devices.path(it.id) }
        theirs.filter { it in db.files }.associateWithTo(files) { null }
        val technician = db.technicians[target.technicianId]
        if (technician != null && db.users.values.none { it.username != username && it.technicianId == technician.id }) {
            files += Folders.technicians.write(technician.copy(active = false))
            for (r in db.requests.values) if (r.technicianId == technician.id && r.status == RequestStatus.PLACED) files += Folders.requests.write(r.copy(technicianId = null))
        }
        return files
    }
}

/** The engineering admin chooses the one owner who may delete users. Null takes the right back. */
@Serializable @SerialName("set-admin-owner")
data class SetAdminOwner(override val id: String, override val by: String, override val at: String, val username: String?) : Op() {
    override val summary get() = "Change who can remove users"
    override fun run(db: Db, user: User): Map<String, String> {
        user.need(Action.RUN_APP)
        rule(username == null || db.users[username]?.isShopOwner == true) { "Choose an active owner" }
        return mapOf(Folders.ADMIN_OWNER to PrettyJson.encodeToString(AdminOwner.serializer(), AdminOwner(username)) + "\n")
    }
}

/** The text stays out of the summary, which ends up in the history that others can see. */
@Serializable @SerialName("send-message")
data class SendMessage(override val id: String, override val by: String, override val at: String, val to: String, val text: String) : Op() {
    override val summary get() = SUMMARY
    override fun run(db: Db, user: User): Map<String, String> {
        val day = ChatDay(chatPeople(by, to), Instant.parse(at).toString().take(10)).let { db.chats[it.id] ?: it }
        if (day.messages.any { it.id == id }) return emptyMap()
        val other = db.users[to] ?: throw RuleException("User not found")
        rule(db.canMessage(user, other)) { "You cannot write to this person" }
        val body = text.trim()
        rule(body.isNotEmpty()) { "Write a message first" }
        rule(body.length <= MAX_MESSAGE) { "This message is too long" }
        return mapOf(Folders.chats.write(day.copy(messages = day.messages + ChatMessage(id, by, body, at))))
    }

    companion object { const val SUMMARY = "Send message" }
}

@Serializable @SerialName("read-messages")
data class ReadMessages(override val id: String, override val by: String, override val at: String, val from: String, val messages: List<String>) : Op() {
    override val summary get() = SUMMARY
    override fun run(db: Db, user: User): Map<String, String> {
        val people = chatPeople(by, from)
        fun isNew(m: ChatMessage) = m.from == from && m.readAt == null && m.id in messages
        return db.chats.values.filter { it.people == people && it.messages.any(::isNew) }.associate { day ->
            Folders.chats.write(day.copy(messages = day.messages.map { if (isNew(it)) it.copy(readAt = at) else it }))
        }
    }

    companion object { const val SUMMARY = "Read messages" }
}

/** A phone reporting its version, speed and crashes, for the engineering admin's home page. */
@Serializable @SerialName("check-in")
data class CheckIn(override val id: String, override val by: String, override val at: String, val device: Device) : Op() {
    override val summary get() = SUMMARY
    override fun run(db: Db, user: User): Map<String, String> {
        rule(device.username == by) { "A phone can only report for its own user" }
        return mapOf(Folders.devices.write(device))
    }

    companion object { const val SUMMARY = "Check in" }
}

@Serializable @SerialName("set-test-mode")
data class SetTestMode(override val id: String, override val by: String, override val at: String, val on: Boolean) : Op() {
    override val summary get() = if (on) "Turn test mode on" else "Go live"
    override fun run(db: Db, user: User): Map<String, String> {
        user.need(Action.RUN_APP)
        return mapOf(db.settings.copy(testMode = on).file())
    }
}

/**
 * Clears the test data so the shop can start with its real stock. Users, profiles and work types stay.
 * Only possible in test mode, so live data cannot be cleared by a slip.
 */
@Serializable @SerialName("reset-data")
data class ResetData(
    override val id: String, override val by: String, override val at: String,
    /** Also clears parts, brands, models and technicians without a login. */
    val lists: Boolean,
) : Op() {
    override val summary get() = "Reset to zero"
    override fun run(db: Db, user: User): Map<String, String?> {
        if (db.settings.resetId == id) return emptyMap()
        user.need(Action.RUN_APP)
        rule(db.settings.testMode) { "Turn test mode on first" }
        val saved = db.requests.values.map { it.createdAt } + db.invoices.values.map { it.createdAt } + db.inquiries.values.map { it.createdAt } + db.movements.values.map { it.at } + db.payments.values.map { it.createdAt } + db.purifiers.values.map { it.createdAt }
        rule(saved.none { Instant.parse(it) > Instant.parse(at) }) { "Someone has just saved something new. Check it, then reset again" }
        val linked = db.users.values.mapNotNull { it.technicianId }.toSet()
        val folders = buildList<Folder<*>> {
            addAll(listOf(Folders.customers, Folders.requests, Folders.inquiries, Folders.invoices, Folders.movements, Folders.chats,
                Folders.purifiers, Folders.amcs, Folders.payments, Folders.handovers, Folders.jobs, Folders.followUps))
            if (lists) addAll(listOf(Folders.parts, Folders.partPrices, Folders.suppliers, Folders.brands, Folders.models, Folders.technicians))
        }.map { it.dir + "/" }
        val kept = linked.map(Folders.technicians::path).toSet()
        val gone = db.files.keys.filter { path -> path !in kept && folders.any(path::startsWith) }
        return gone.associateWith { null } +
            (Folders.COUNTERS to PrettyJson.encodeToString(Counters.serializer(), Counters()) + "\n") +
            db.settings.copy(resetId = id, resetAt = at).file()
    }
}

private fun AppSettings.file() = Folders.SETTINGS to PrettyJson.encodeToString(AppSettings.serializer(), this) + "\n"

/** The app checks the current password first; [previous] guards against a reset that happened meanwhile. */
@Serializable @SerialName("change-password")
data class ChangePassword(
    override val id: String, override val by: String, override val at: String,
    val previous: PasswordHash?, val next: PasswordHash,
) : Op() {
    override val summary get() = "Change password"
    override fun run(db: Db, user: User): Map<String, String> {
        if (user.password == next) return emptyMap()
        rule(user.password == previous) { "Your password was changed somewhere else. Sign in again" }
        return mapOf(Folders.users.write(user.copy(password = next)))
    }
}

fun nowIso(): String = Instant.now().toString()

internal operator fun MutableMap<String, String>.plusAssign(file: Pair<String, String>) { put(file.first, file.second) }
