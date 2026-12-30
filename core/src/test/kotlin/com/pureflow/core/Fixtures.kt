package com.pureflow.core

const val AT = "2026-12-27T10:00:00Z"
private val counter = java.util.concurrent.atomic.AtomicInteger()
fun id() = "op-${counter.incrementAndGet()}"

fun seed(filters: Int = 10): Map<String, String> = listOf(
    Folders.users.write(User("owner", "Owner", Role.OWNER)),
    Folders.users.write(User("admin", "Sooraj", Role.OWNER, admin = true)),
    Folders.users.write(User("office", "Office", Role.ACCOUNTANT)),
    Folders.users.write(User("kiran", "Kiran", Role.TECHNICIAN, technicianId = "t1")),
    Folders.users.write(User("gone", "Gone", Role.OWNER, active = false)),
    Folders.technicians.write(Technician("t1", "Kiran")),
    Folders.technicians.write(Technician("t2", "Arjun")),
    Folders.brands.write(Brand("b1", "Aqua Guard")),
    Folders.models.write(Model("m1", "b1", "Aura")),
    Folders.workTypes.write(WorkType("w1", "Replacement")),
    Folders.parts.write(Part("p1", "Carbon Filter")),
    Folders.movements.write(Movement("open", "p1", filters, "Opening stock", "owner", AT)),
    Folders.customers.write(Customer("c1", "Asha", "9847012345")),
).toMap()

fun request(by: String = "office", technician: String? = null, id: String = id()) = CreateRequest(
    id, by, AT, customerId = "c1", brandId = "b1", modelId = "m1", details = "Leak",
    underWarranty = false, requestDate = "2026-12-27", technicianId = technician,
)

fun invoice(by: String = "office", qty: Int = 1, request: String? = null, technician: String = "t1", id: String = id()) = CreateInvoice(
    id, by, AT, customerId = if (request == null) "c1" else null, requestId = request, technicianId = technician,
    date = "2026-12-27", nextServiceDate = "2027-06-27",
    lines = listOf(InvoiceLine("w1", "p1", qty, 45_000)),
)
