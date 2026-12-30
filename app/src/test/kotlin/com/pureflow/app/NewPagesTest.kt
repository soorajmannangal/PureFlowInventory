package com.pureflow.app

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.*
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import com.pureflow.app.ui.*
import com.pureflow.core.*
import java.io.File
import java.time.LocalDate
import kotlin.test.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/** The pages added in 2.8, tapped through with in-memory data. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NewPagesTest {
    @get:Rule val rule = createComposeRule()
    private val at = nowIso()
    private val today = LocalDate.now()
    private var db by mutableStateOf(Db(emptyMap()))
    private var lastError: String? = null
    private var lang by mutableStateOf<Lang?>(Lang.ENGLISH)
    private var desk by mutableStateOf(StorageDesk("shop/data"))
    private val photos = mutableStateMapOf<String, String>()
    private val picture = File.createTempFile("picture", ".jpg").also { f -> f.outputStream().use { Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF3A8FB7.toInt()) }.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
    private val app = shadowOf(ApplicationProvider.getApplicationContext<Application>())
    private val pictures = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) { dispatchResult(requestCode, Uri.fromFile(picture)) }
        }
    }

    init {
        val pass = PasswordHash("", 1, "")
        db = Db(listOf(
            Folders.users.write(User("anu", "Anu", Role.OWNER, password = pass)), Folders.users.write(User("dev", "Dev Admin", Role.OWNER, password = pass, admin = true)),
            Folders.users.write(User("kiran", "Kiran", Role.TECHNICIAN, technicianId = "t1", password = pass)), Folders.users.write(User("meera", "Meera Das", Role.ACCOUNTANT, password = pass)),
            Folders.technicians.write(Technician("t1", "Kiran", "9847000001")), Folders.technicians.write(Technician("t2", "Arjun", "9847000002")),
            Folders.brands.write(Brand("b1", "Kent")), Folders.models.write(Model("m1", "b1", "UV MAX")), Folders.models.write(Model("m2", "b1", "Grand Plus")),
            Folders.workTypes.write(WorkType("w1", "Service")), Folders.workTypes.write(WorkType("w2", "Replacement")),
            Folders.parts.write(Part("p1", "Carbon Filter")), Folders.parts.write(Part("p2", "RO Membrane")),
            Folders.customers.write(Customer("c1", "Asha Nair", "9847012345", "12 Beach Road, Calicut")), Folders.customers.write(Customer("c2", "Ravi Menon", "9895011111", "Mavoor Road")),
        ).toMap())
        apply(SaveShop("shop", "anu", at, Shop("PureFlow Water Care", "Mavoor Road, Calicut 673004", "0495 270 0000", "", null, "pureflow@okaxis", "32ABCDE1234F1Z5", 1800, "998719", "Kerala, 32", "Thank you for choosing us.")))
        apply(SaveSupplier("sup", "anu", at, Supplier("s1", "Aqua Spares", "9847000100")))
        apply(SavePart("sp1", "anu", at, Part("p1", "Carbon Filter"), 0, PartPrice("", 22_000, 45_000, "s1", "84219900")))
        apply(AdjustStock("a1", "anu", at, "p1", 20, unitCostPaise = 22_000, supplierId = "s1")); apply(AdjustStock("a2", "anu", at, "p2", 4))
        apply(SavePurifier("u1", "anu", at, Purifier("u1", "c1", "b1", "m1", "KNT-4471", "Kitchen", "${today.minusYears(1)}", "${today.minusDays(2)}", createdBy = "", createdAt = "")))
        apply(CreateRequest("r1", "meera", at, "c1", null, "b1", "m1", "Water tastes bad", false, "${today.minusDays(2)}", "t1", "u1", true, "$today", "10:30"))
        apply(CreateRequest("r2", "meera", at, "c2", null, "b1", "m2", "No water flow", true, "$today", null, addPurifier = true))
        apply(MoveStock("m1", "meera", at, "p1", "t1", 5))
        apply(CreateInvoice("i1", "kiran".let { "anu" }, at, "c1", null, null, "t1", "${today.minusMonths(7)}", "${today.minusMonths(1)}", listOf(InvoiceLine("w2", "p1", 2, 118_000), InvoiceLine("w1", amountPaise = 30_050)), "Changed both filters", "u1", paidPaise = 50_000))
        apply(CreateInvoice("i2", "meera", at, "c2", null, null, "t1", "$today", "${today.plusMonths(6)}", listOf(InvoiceLine("w1", amountPaise = 60_000)), paidPaise = 0))
        apply(RecordPayment("pay", "kiran", at, "i2", 20_000, PayMethod.CASH, "$today"))
    }

    private fun apply(op: Op) { db = db.with(op.apply(db)) }
    private fun show(username: String, start: String) = rule.setContent {
        CompositionLocalProvider(LocalLang provides (lang ?: Lang.ENGLISH)) { PureFlowTheme { CompositionLocalProvider(LocalInlineDialogs provides true, LocalActivityResultRegistryOwner provides pictures) {
            MainScreen(
                Session(SyncState(db, true, emptyList(), emptyList()), db.users.getValue(username), false, { op, done -> try { apply(op); lastError = null; done() } catch (e: RuleException) { lastError = e.message } },
                    {}, {}, {}, { _, _, _ -> }, "2.8.0", null, {}, {}, {}, { _, _ -> null }, null, {}, { apply(it) }, {}, storage = desk,
                    phone = PhoneDesk(lang, { lang = it }, false, {}, { photos[it] }, { op, picture -> photos[op.id] = picture; apply(op) })),
                remember { SnackbarHostState() }, start,
            )
        } } }
    }
    private fun shot(name: String) {
        rule.waitForIdle(); val file = File("build/screens/new-$name.png").also { it.parentFile!!.mkdirs() }
        file.outputStream().use { rule.onAllNodes(isRoot()).onLast().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun tap(text: String) {
        val node = rule.onAllNodes(hasText(text) and hasClickAction()).onLast()
        try { node.performScrollTo() } catch (e: AssertionError) { }
        node.performClick(); rule.waitForIdle()
    }
    private fun replace(label: String, text: String) { rule.onNode(hasSetTextAction() and hasText(label)).performTextReplacement(text); rule.waitForIdle() }
    private fun back() { rule.onNodeWithContentDescription("Back").performClick(); rule.waitForIdle() }

    @Test fun `customer is corrected and gets a purifier with an AMC`() {
        show("meera", "customer/c1"); shot("customer")
        rule.onNodeWithContentDescription("Edit customer").performClick(); rule.waitForIdle(); replace("Name", "Asha R Nair"); tap("Save"); assertNull(lastError); assertEquals("Asha R Nair", db.customers.getValue("c1").name)
        tap("Kent UV MAX (Kitchen)"); shot("purifier"); tap("Sell an AMC"); replace("Price (₹)", "3000"); tap("Technician"); tap("Arjun"); tap("UPI"); replace("Amount received (₹)", "1000"); shot("amc-form")
        tap("Save AMC and invoice"); assertNull(lastError)
        val amc = db.amcs.values.single(); assertEquals(200_000, db.duePaise(db.invoices.getValue(amc.invoiceId))); assertEquals(3, amc.visits); assertEquals(today.plusMonths(4).toString(), db.invoices.getValue(amc.invoiceId).nextServiceDate)
        rule.onNodeWithText("Active").performScrollTo(); shot("purifier-amc")
    }

    @Test fun `payment is recorded and asked for`() {
        show("meera", "payments"); shot("payments"); tap("Ravi Menon"); rule.onNodeWithText("Record payment").performScrollTo(); shot("invoice")
        tap("Ask for payment on WhatsApp"); val link = app.nextStartedActivity.data!!; assertEquals("wa.me", link.host); assertContains(link.getQueryParameter("text")!!, "₹400 is still to be paid for INV-0002")
        tap("Record payment"); rule.onNode(hasSetTextAction() and hasText("400")).performTextReplacement("500"); rule.waitForIdle(); rule.onNodeWithText("Only ₹400 is still to be paid").assertExists()
        rule.onNode(hasSetTextAction() and hasText("500")).performTextReplacement("400"); shot("pay"); tap("Save"); assertNull(lastError); rule.onAllNodesWithText("Paid").onFirst().assertExists()
        back(); tap("Cash with technicians"); shot("cash"); tap("Cash received from them"); tap("Save"); assertNull(lastError); assertTrue(db.cashWithTechnicians().isEmpty())
    }

    @Test fun `due service is put off, then stopped`() {
        show("meera", "due"); tap("Overdue"); shot("due")
        tap("WhatsApp"); assertContains(app.nextStartedActivity.data!!.getQueryParameter("text")!!, "Kent UV MAX was due on")
        tap("Call later"); shot("call-later"); tap("Save"); assertNull(lastError); rule.onNodeWithText("Asha Nair").assertDoesNotExist(); tap("Next 7 days"); rule.onNodeWithText("Asha Nair").assertExists()
        tap("Customer is not interested"); replace("Reason", "Moved away"); tap("Stop reminding"); assertNull(lastError); rule.onNodeWithText("Asha Nair").assertDoesNotExist()
    }

    @Test fun `technician works through the day in Malayalam`() {
        lang = null; show("kiran", "home"); shot("tech-home"); rule.onNodeWithText("മലയാളം").performClick(); rule.waitForIdle(); shot("tech-home-ml"); assertEquals(Lang.MALAYALAM, lang)
        rule.onNodeWithText("Asha Nair").performScrollTo().performClick(); rule.waitForIdle(); tap("കസ്റ്റമർ വീട്ടിലില്ല"); assertEquals(JobStatus.NOT_HOME, db.job("r1").status); shot("request-ml")
        lang = Lang.ENGLISH; rule.waitForIdle(); tap("Add before"); tap("Choose from gallery"); rule.waitUntil(10_000) { db.job("r1").photos.size == 1 }; rule.waitUntil(10_000) { rule.onAllNodesWithContentDescription("Photo before").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Photos").performScrollTo(); shot("request-photo")
        tap("Create invoice"); tap("Add item"); tap("Work type"); tap("Replacement"); tap("Part"); tap("Carbon Filter (18 left)"); rule.onNode(hasSetTextAction() and hasText("450")).assertExists(); shot("item"); tap("Add")
        tap("Cash"); rule.onNodeWithText("Payment received now").performScrollTo(); shot("invoice-pay"); tap("Save invoice"); assertNull(lastError)
        val i = db.invoices.values.single { it.requestId == "r1" }; assertEquals(0, db.duePaise(i)); assertEquals(2, db.stockAt("p1", "t1")); assertEquals("u1", i.purifierId); assertEquals(65_000, db.cashWithTechnicians()["t1"])
    }

    @Test fun `new request fills in the customer's purifier and plans a visit`() {
        show("meera", "request/new"); replace("Mobile number", "9847012345"); rule.onNode(hasText("Kent UV MAX (Kitchen)")).performScrollTo().assertExists()
        replace("Problem", "Leak"); rule.onAllNodes(isToggleable()).onLast().performScrollTo().performClick(); rule.waitForIdle(); tap("Time"); tap("7:30 AM"); shot("new-request"); tap("Save request"); assertNull(lastError)
        val r = db.requests.values.single { it.details == "Leak" }; assertEquals("u1", r.purifierId); assertEquals("$today" to "07:30", db.job(r.id).run { date to time })
    }

    @Test fun `day plan`() { show("meera", "plan"); shot("plan"); rule.onNodeWithText("Kiran (1)").assertExists(); rule.onNodeWithText("Ravi Menon").assertExists() }

    @Test fun `parts are bought and given to a technician`() {
        show("meera", "part/p1"); shot("part"); tap("Add stock"); replace("Quantity", "10"); replace("Purchase price of one (₹, optional)", "230"); shot("buy"); tap("Save"); assertNull(lastError); assertEquals(23_000, db.partPrices.getValue("p1").costPaise)
        tap("Give to technician"); tap("Technician"); tap("Arjun"); replace("Quantity", "4"); tap("Save"); assertNull(lastError); assertEquals(4, db.stockAt("p1", "t2"))
    }

    @Test fun `shop details are saved`() {
        show("anu", "shop"); shot("shop"); replace("UPI ID, like name@bank", "wrong"); tap("Save"); assertContains(lastError!!, "UPI ID"); replace("UPI ID, like name@bank", "new@okicici"); tap("Save"); assertNull(lastError); assertEquals("new@okicici", db.shop.upiId); assertEquals(1800, db.shop.gstRate)
    }

    @Test fun `every report opens for the owner and the engineering admin`() {
        var kind by mutableStateOf(ReportKind.DAILY); var who by mutableStateOf("anu")
        apply(SaveTarget("t", "anu", at, Target(500_000)))
        rule.setContent { PureFlowTheme { CompositionLocalProvider(LocalInlineDialogs provides true) { key(kind, who) {
            ReportScreen(Session(SyncState(db, true, emptyList(), emptyList()), db.users.getValue(who), false, { op, done -> apply(op); done() }, {}, {}, {}, { _, _, _ -> }, "", null, {}, {}, {}, { _, _ -> null }, null, {}, {}, {}), kind) {}
        } } } }
        for (k in ReportKind.entries) { kind = k; rule.waitForIdle(); rule.onNodeWithText(k.title).assertExists(); shot("report-$k") }
        who = "dev"; rule.waitForIdle(); rule.onNodeWithText("Only owners can see reports.").assertDoesNotExist()
        tap("Share Excel"); assertContains(app.nextStartedActivity.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!.type!!, "spreadsheetml")
    }

    /** Draws the pages of a PDF as pictures and returns how many there are. */
    private fun pages(paper: PdfPaper, name: String): Int {
        var count = 0; var bitmap: Bitmap? = null
        paper.drawOn(object : PdfPaper.Sheets {
            override fun open(number: Int): android.graphics.Canvas { count = number; bitmap = Bitmap.createBitmap(PdfPaper.W * 2, PdfPaper.H * 2, Bitmap.Config.ARGB_8888).apply { eraseColor(-1) }; return android.graphics.Canvas(bitmap!!).apply { scale(2f, 2f) } }
            override fun close() { File("build/files/$name-$count.png").outputStream().use { bitmap!!.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        })
        return count
    }

    @Test fun `reports and invoices as files`() {
        val out = File("build/files").apply { mkdirs() }
        for (k in ReportKind.entries) { val r = db.report(k, today.minusYears(1), today); pages(ReportPdf(r, "PureFlow Water Care"), "$k"); Xlsx.write(r, "PureFlow & Co", File(out, "$k.xlsx").outputStream()) }
        assertEquals(1, pages(InvoicePdf(db, db.invoices.getValue("i1")), "invoice"))
        val many = db.invoices.getValue("i1").copy(lines = List(60) { InvoiceLine("w2", "p1", 1, 45_000) }, gstRate = null); assertTrue(pages(InvoicePdf(db, many), "long") > 1)
        assertTrue(out.listFiles()!!.all { it.length() > 500 })
    }

    @Test fun `admin opens the owner's home page and works from it`() {
        show("dev", "more"); tap("Owner's home page"); shot("owner-home"); rule.onNodeWithText("AMC to renew").performScrollTo(); shot("owner-home-lower"); rule.onNodeWithText("To collect").performScrollTo().performClick(); rule.waitForIdle(); rule.onNodeWithText("Still to collect").assertExists()
    }
    @Test fun `an owner does not see the admin's way to it`() { show("anu", "owner-home"); rule.onNodeWithText("This page is only for the engineering admin.").assertExists() }

    @Test fun `backup page asks before it restores`() {
        var restored: String? = null
        desk = StorageDesk("shop/data", backups = BackupState(null, at, null, null, listOf("2026-12-29", "2026-12-28")), restoreKept = { restored = it })
        show("dev", "storage"); shot("backup"); tap("Restore"); shot("restore"); tap("2026-12-28"); rule.onNodeWithText("Restore now").assertIsNotEnabled(); replace("Type RESTORE to confirm", "restore"); shot("restore-confirm"); tap("Restore now"); assertEquals("2026-12-28", restored)
    }

    @Test fun `lock page`() {
        var asked = 0; var can by mutableStateOf(true)
        rule.setContent { PureFlowTheme { LockPage("Anu", can, { asked++ }) {} } }
        rule.waitForIdle(); assertEquals(1, asked); shot("lock"); tap("Unlock with fingerprint"); assertEquals(2, asked)
        can = false; rule.waitForIdle(); rule.onNodeWithText("Unlock with fingerprint").assertDoesNotExist(); rule.onNodeWithText("Use my password instead").assertExists()
    }

    @Test fun `translations keep names and figures`() {
        assertEquals("₹400 കിട്ടാനുണ്ട്", Malayalam.of("₹400 to pay")); assertEquals("Asha Nair", Malayalam.of("Asha Nair")); assertEquals("2 / 3 സന്ദർശനങ്ങൾ കഴിഞ്ഞു", Malayalam.of("2 of 3 visits done")); assertEquals("കസ്റ്റമർ\nA\$1 \\ b", Malayalam.of("Customer\nA\$1 \\ b"))
    }
}
