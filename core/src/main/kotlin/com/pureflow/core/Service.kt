package com.pureflow.core

import java.time.LocalDate
import kotlinx.serialization.Serializable

/** One purifier at a customer's place. Its filter history comes from the invoices of its visits. */
@Serializable
data class Purifier(
    val id: String,
    val customerId: String,
    val brandId: String,
    val modelId: String,
    val serial: String = "",
    /** Where it stands, for customers with more than one. */
    val place: String = "",
    val installedOn: String? = null,
    val warrantyUntil: String? = null,
    val notes: String = "",
    /** False once the customer no longer uses it. */
    val active: Boolean = true,
    val createdBy: String,
    val createdAt: String,
)

/** A yearly maintenance contract. It is sold with an invoice, and ends with it when that is cancelled. */
@Serializable
data class Amc(
    val id: String,
    val customerId: String,
    val purifierId: String,
    val from: String,
    val to: String,
    val visits: Int,
    val partsIncluded: Boolean = false,
    val invoiceId: String,
    val createdBy: String,
    val createdAt: String,
)

@Serializable
enum class JobStatus(val label: String) {
    WAITING("Waiting for the visit"), ON_THE_WAY("On the way"), NOT_HOME("Customer not home"), WAITING_PART("Waiting for part"),
}

/** A photo's description. The picture itself is kept on the photos branch, so it does not slow down every phone's sync. */
@Serializable data class JobPhoto(val id: String, val after: Boolean, val by: String, val at: String)

/** How the visit for a request is planned and going. Kept apart from [ServiceRequest], which versions before 2.8 rewrite. */
@Serializable
data class Job(
    val requestId: String,
    val date: String? = null,
    /** "14:30", or null for any time that day. */
    val time: String? = null,
    val status: JobStatus = JobStatus.WAITING,
    val note: String = "",
    val by: String = "",
    val at: String = "",
    val photos: List<JobPhoto> = emptyList(),
    /** Every time the customer was not home, as instants. */
    val notHomeAt: List<String> = emptyList(),
)

const val MAX_JOB_PHOTOS = 8

/** What a customer said when called about the service that [invoiceId] planned. A later visit makes it void. */
@Serializable
data class FollowUp(val invoiceId: String, val callAgainOn: String? = null, val stopped: Boolean = false, val note: String = "", val by: String, val at: String)

/** One service that is due. [date] is when to call: the planned date, or the day the customer asked to be called again. */
class Due(val invoice: Invoice, val purifier: Purifier?, val date: LocalDate, val followUp: FollowUp?, val openRequest: ServiceRequest?)

fun Db.job(requestId: String): Job = jobs[requestId] ?: Job(requestId)

fun Db.purifiersOf(customerId: String): List<Purifier> = purifiersByCustomer[customerId].orEmpty().sortedWith(compareBy({ !it.active }, { it.id }))

private fun Db.only(customerId: String, matches: (Purifier) -> Boolean = { true }) = purifiersByCustomer[customerId].orEmpty().filter { it.active && matches(it) }.singleOrNull()

/** The purifier a request is about, worked out from its model when it was not chosen. */
fun Db.purifierOf(r: ServiceRequest): Purifier? = purifiers[r.purifierId] ?: only(r.customerId) { it.brandId == r.brandId && it.modelId == r.modelId }

/** The purifier an invoice is about. Null when the customer has several and nobody said which. */
fun Db.purifierOf(i: Invoice): Purifier? = purifiers[i.purifierId] ?: requests[i.requestId]?.let(::purifierOf) ?: only(i.customerId)

/** Visits and sales for one purifier, newest first. */
fun Db.historyOf(purifier: Purifier): List<Invoice> =
    invoices.values.filter { it.customerId == purifier.customerId && it.cancelledAt == null && purifierOf(it)?.id == purifier.id }.sortedWith(NEWEST)

private val NEWEST = compareByDescending<Invoice> { it.date }.thenByDescending { it.number }

/**
 * The next service of every purifier, from its latest invoice only, soonest first. An invoice that
 * names no purifier counts until the customer's next visit of any kind.
 */
fun Db.nextServices(): List<Due> {
    val open = requests.values.filter { it.status == RequestStatus.PLACED }.groupBy { it.customerId }
    val result = mutableListOf<Due>()
    for ((customerId, all) in invoices.values.filter { it.cancelledAt == null }.groupBy { it.customerId }) {
        val sorted = all.sortedWith(NEWEST)
        for ((purifier, list) in sorted.groupBy(::purifierOf)) {
            val latest = list.first()
            if (purifier == null && latest !== sorted.first()) continue
            if (purifier?.active == false) continue
            val follow = followUps[latest.id]
            if (follow?.stopped == true) continue
            val request = open[customerId]?.firstOrNull { r -> purifier == null || purifierOf(r).let { it == null || it.id == purifier.id } }
            result += Due(latest, purifier, LocalDate.parse(follow?.callAgainOn ?: latest.nextServiceDate), follow, request)
        }
    }
    return result.sortedWith(compareBy({ it.date }, { it.invoice.id }))
}

fun Db.servicesDue(from: LocalDate, to: LocalDate): List<Due> = nextServices().filter { it.date in from..to }

/** Services whose day has passed and whose purifier has had no visit since. */
fun Db.servicesOverdue(today: LocalDate): List<Due> = nextServices().filter { it.date < today }

/** False once the invoice that sold it is cancelled. */
fun Db.isValid(amc: Amc): Boolean = invoices[amc.invoiceId]?.cancelledAt == null
fun Db.visitsDone(amc: Amc): Int = invoices.values.count { it.amcId == amc.id && it.id != amc.invoiceId && it.cancelledAt == null }
fun Amc.covers(day: LocalDate): Boolean = day in LocalDate.parse(from)..LocalDate.parse(to)

/** The contract that covers a purifier on [day], or null. */
fun Db.amcFor(purifierId: String?, day: LocalDate): Amc? =
    amcs.values.filter { it.purifierId == purifierId && it.covers(day) && isValid(it) }.maxByOrNull { it.to }

/** Contracts to renew: they end within 30 days, or ended within the last 60, and no newer one follows. */
fun Db.amcsToRenew(today: LocalDate): List<Amc> = amcs.values.filter { a ->
    isValid(a) && LocalDate.parse(a.to) in today.minusDays(60)..today.plusDays(30) && purifiers[a.purifierId]?.active == true &&
        amcs.values.none { it.purifierId == a.purifierId && it.to > a.to && isValid(it) }
}.sortedBy { it.to }

class PlannedJob(val request: ServiceRequest, val job: Job)

private fun Db.planned() = requests.values.filter { it.status == RequestStatus.PLACED }.map { PlannedJob(it, job(it.id)) }

/** Visits planned for [day], by time. Those without a time come last. */
fun Db.plan(day: LocalDate): List<PlannedJob> =
    planned().filter { it.job.date == day.toString() }.sortedWith(compareBy({ it.job.time ?: "99" }, { it.request.id }))

/** Open jobs in the order to do them: by planned day and time, then those without a day, oldest first. */
fun Db.inOrder(requests: Collection<ServiceRequest>): List<ServiceRequest> =
    requests.map { PlannedJob(it, job(it.id)) }.sortedWith(compareBy({ it.job.date ?: "9999" }, { it.job.time ?: "99" }, { it.request.requestDate }, { it.request.id })).map { it.request }
