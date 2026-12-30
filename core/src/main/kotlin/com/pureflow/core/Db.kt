package com.pureflow.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

val PrettyJson = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

/** One folder of the data repository, holding one JSON file per record. */
class Folder<T>(val dir: String, val serializer: KSerializer<T>, val idOf: (T) -> String) {
    fun path(id: String) = "$dir/$id.json"
    fun write(record: T): Pair<String, String> =
        path(idOf(record)) to PrettyJson.encodeToString(serializer, record) + "\n"
}

object Folders {
    val users = Folder("users", User.serializer()) { it.username }
    val formerUsers = Folder("data/former-users", FormerUser.serializer()) { it.username }
    val profiles = Folder("data/profiles", Profile.serializer()) { it.username }
    val idCards = Folder("data/id-cards", IdCard.serializer()) { it.username }
    val devices = Folder("data/devices", Device.serializer()) { it.id }
    val brands = Folder("data/brands", Brand.serializer()) { it.id }
    val models = Folder("data/models", Model.serializer()) { it.id }
    val parts = Folder("data/parts", Part.serializer()) { it.id }
    val technicians = Folder("data/technicians", Technician.serializer()) { it.id }
    val workTypes = Folder("data/work-types", WorkType.serializer()) { it.id }
    val customers = Folder("data/customers", Customer.serializer()) { it.id }
    val requests = Folder("data/requests", ServiceRequest.serializer()) { it.id }
    val inquiries = Folder("data/inquiries", Inquiry.serializer()) { it.id }
    val invoices = Folder("data/invoices", Invoice.serializer()) { it.id }
    val movements = Folder("data/movements", Movement.serializer()) { it.id }
    val chats = Folder("data/chats", ChatDay.serializer()) { it.id }
    val purifiers = Folder("data/purifiers", Purifier.serializer()) { it.id }
    val amcs = Folder("data/amcs", Amc.serializer()) { it.id }
    val payments = Folder("data/payments", Payment.serializer()) { it.id }
    val handovers = Folder("data/handovers", Handover.serializer()) { it.id }
    val jobs = Folder("data/jobs", Job.serializer()) { it.requestId }
    val followUps = Folder("data/follow-ups", FollowUp.serializer()) { it.invoiceId }
    val partPrices = Folder("data/part-prices", PartPrice.serializer()) { it.partId }
    val suppliers = Folder("data/suppliers", Supplier.serializer()) { it.id }
    const val TARGET = "data/target.json"
    const val SHOP = "data/shop.json"
    const val SETTINGS = "data/app.json"
    const val ADMIN_OWNER = "data/admin-owner.json"
    const val MOVE = "data/move.json"
    const val COUNTERS = "data/counters.json"
}

/** An immutable view of every file in the data repository. */
class Db(val files: Map<String, String>) {
    private val byDir = files.entries.groupBy { it.key.substringBeforeLast('/', "") }

    /** Files that could not be read. Shown to the user, because skipping one could misstate stock. */
    val unreadable: List<String>

    val users: Map<String, User>
    val formerUsers: Map<String, FormerUser>
    val profiles: Map<String, Profile>
    val devices: Map<String, Device>
    val brands: Map<String, Brand>
    val models: Map<String, Model>
    val parts: Map<String, Part>
    val technicians: Map<String, Technician>
    val workTypes: Map<String, WorkType>
    val customers: Map<String, Customer>
    val requests: Map<String, ServiceRequest>
    val inquiries: Map<String, Inquiry>
    val invoices: Map<String, Invoice>
    val movements: Map<String, Movement>
    val chats: Map<String, ChatDay>
    val purifiers: Map<String, Purifier>
    val amcs: Map<String, Amc>
    val payments: Map<String, Payment>
    val handovers: Map<String, Handover>
    val jobs: Map<String, Job>
    val followUps: Map<String, FollowUp>
    val partPrices: Map<String, PartPrice>
    val suppliers: Map<String, Supplier>
    val shop: Shop
    val target: Target
    val counters: Counters
    val settings: AppSettings
    val move: Move?

    /** Username of the admin owner, or null while none is chosen or the chosen person is no longer an active owner. */
    val adminOwner: String?

    init {
        val bad = mutableListOf<String>()
        fun <T> load(folder: Folder<T>): Map<String, T> = buildMap {
            for ((path, text) in byDir[folder.dir].orEmpty()) {
                if (!path.endsWith(".json")) continue
                try {
                    val record = PrettyJson.decodeFromString(folder.serializer, text)
                    put(folder.idOf(record), record)
                } catch (e: IllegalArgumentException) {
                    bad += path
                }
            }
        }
        users = load(Folders.users)
        formerUsers = load(Folders.formerUsers)
        profiles = load(Folders.profiles)
        devices = load(Folders.devices)
        brands = load(Folders.brands)
        models = load(Folders.models)
        parts = load(Folders.parts)
        technicians = load(Folders.technicians)
        workTypes = load(Folders.workTypes)
        customers = load(Folders.customers)
        requests = load(Folders.requests)
        inquiries = load(Folders.inquiries)
        invoices = load(Folders.invoices)
        movements = load(Folders.movements)
        chats = load(Folders.chats)
        purifiers = load(Folders.purifiers)
        amcs = load(Folders.amcs)
        payments = load(Folders.payments)
        handovers = load(Folders.handovers)
        jobs = load(Folders.jobs)
        followUps = load(Folders.followUps)
        partPrices = load(Folders.partPrices)
        suppliers = load(Folders.suppliers)
        fun <T> single(path: String, serializer: KSerializer<T>): T? = files[path]?.let {
            try {
                PrettyJson.decodeFromString(serializer, it)
            } catch (e: IllegalArgumentException) {
                bad += path
                null
            }
        }
        target = single(Folders.TARGET, Target.serializer()) ?: Target()
        shop = single(Folders.SHOP, Shop.serializer()) ?: Shop()
        counters = single(Folders.COUNTERS, Counters.serializer()) ?: Counters()
        settings = single(Folders.SETTINGS, AppSettings.serializer()) ?: AppSettings()
        move = single(Folders.MOVE, Move.serializer())
        adminOwner = single(Folders.ADMIN_OWNER, AdminOwner.serializer())?.username?.takeIf { users[it]?.isShopOwner == true }
        unreadable = bad
    }

    internal val purifiersByCustomer: Map<String, List<Purifier>> = purifiers.values.groupBy { it.customerId }

    internal val paymentsByInvoice: Map<String, List<Payment>> = payments.values.groupBy { it.invoiceId }.mapValues { (_, l) -> l.sortedBy { it.createdAt } }

    private val stockByPart: Map<String, Int> =
        movements.values.groupingBy { it.partId }.fold(0) { sum, m -> sum + m.qty }

    private val stockByPlace: Map<Pair<String, String?>, Int> =
        movements.values.groupingBy { it.partId to it.technicianId }.fold(0) { sum, m -> sum + m.qty }

    /** Everything the shop owns of a part, on the shelf and with technicians. */
    fun stock(partId: String): Int = stockByPart[partId] ?: 0

    /** What lies on the shelf when [technicianId] is null, else what that technician carries. */
    fun stockAt(partId: String, technicianId: String?): Int = stockByPlace[partId to technicianId] ?: 0

    /** What [technicianId] can use on a job: their own bag first, then the shelf. */
    fun stockFor(partId: String, technicianId: String?): Int =
        stockAt(partId, null) + if (technicianId == null) 0 else stockAt(partId, technicianId).coerceAtLeast(0)

    /** Who carries a part, and how many. */
    fun carriers(partId: String): Map<String, Int> = stockByPlace.filter { (key, n) -> key.first == partId && key.second != null && n != 0 }.mapKeys { it.key.second!! }

    /** Usernames whose card was encrypted by an older version. */
    val lockedCards: List<String> by lazy {
        byDir[Folders.idCards.dir].orEmpty().filter { (_, text) -> LOCKED.containsMatchIn(text) }.map { it.key.substringAfterLast('/').removeSuffix(".json") }
    }

    /** Read only when asked for, because these files are large. Null when there is no card. */
    fun idCard(username: String): IdCardContent? = files[Folders.idCards.path(username)]?.let {
        try {
            PrettyJson.decodeFromString(IdCard.serializer(), it)
        } catch (e: IllegalArgumentException) {
            null
        }
    }?.content

    fun profile(username: String): Profile = profiles[username] ?: Profile(username)

    /** A technician's picture comes from the login linked to them. */
    fun technicianPhoto(id: String): String? =
        users.values.firstOrNull { it.active && it.technicianId == id }?.let { profiles[it.username]?.photo }

    fun customerByPhone(phone: String): Customer? {
        val key = phoneKey(phone)
        return if (key.isEmpty()) null else customers.values.firstOrNull { phoneKey(it.phone) == key }
    }

    /** Never reuses a number, even if the counter file was damaged or restored from an old copy. */
    val nextInvoiceNumber: Int
        get() = maxOf(counters.lastInvoice, invoices.values.maxOfOrNull { it.number } ?: 0) + 1

    /** A user, or a deleted one as an inactive user, for showing what they left behind. */
    fun person(username: String): User? = users[username] ?: formerUsers[username]?.let { User(it.username, it.name, it.role, active = false, admin = it.admin) }

    /** A person's name as [viewer] may see it; the engineering admin stays anonymous to the shop. */
    fun personName(username: String, viewer: User): String {
        val u = person(username) ?: return username
        return if (viewer.canSee(u)) u.name else "PureFlow support"
    }

    fun with(changes: Map<String, String?>): Db = if (changes.isEmpty()) this else Db(files.changedBy(changes))
}

private val LOCKED = Regex("\"sealed\"\\s*:\\s*\"[^\"]")

/** A null text removes the file. */
fun Map<String, String>.changedBy(changes: Map<String, String?>): Map<String, String> {
    val result = LinkedHashMap(this)
    for ((path, text) in changes) if (text == null) result.remove(path) else result[path] = text
    return result
}

/** The last ten digits, so +91 98470 12345 and 9847012345 are the same customer. */
fun phoneKey(phone: String): String = phone.filter { it.isDigit() }.takeLast(10)
