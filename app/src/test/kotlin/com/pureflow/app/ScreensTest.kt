package com.pureflow.app

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.core.app.ActivityOptionsCompat
import com.pureflow.app.ui.*
import com.pureflow.core.*
import java.io.File
import java.time.Instant
import java.time.LocalDate
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import kotlin.test.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** Drives the real screens against in-memory data. Pictures go to app/build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreensTest {
    @get:Rule val rule = createComposeRule()
    private val at = nowIso()
    private val today = LocalDate.now()
    private var db by mutableStateOf(Db(emptyMap()))
    private var updateTaps = 0
    private var shareTaps = 0
    private var lastError: String? = null
    private var health by mutableStateOf<Health?>(Health(
        listOf(Save(Instant.now(), "kiran", "Create invoice"), Save(Instant.now().minusSeconds(90_000), "sooraj", "Adjust stock"), Save(Instant.now(), "dev", "Reset password")),
        Usage(4_800, 5_000, 2_048), Release(6, "2.4.0", "x.apk", ""),
    ))
    private var desk by mutableStateOf(StorageDesk())

    /** Stands in for the camera and gallery: every request is answered with [picture] at once. */
    private val picture = File.createTempFile("picture", ".jpg")
    private val pictures = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                dispatchResult(requestCode, Uri.fromFile(picture))
            }
        }
    }

    private fun drawPicture(width: Int, height: Int, color: Int) {
        val b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(b).run {
            drawColor(color)
            drawCircle(width / 2f, height * 0.4f, height * 0.2f, android.graphics.Paint().apply { this.color = 0xFFF2C9A0.toInt() })
            drawCircle(width / 2f, height * 1f, height * 0.36f, android.graphics.Paint().apply { this.color = 0xFF00658A.toInt() })
        }
        picture.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
    }

    private fun choosePicture(slot: String) {
        rule.onNodeWithText(slot).performScrollTo().performClick(); rule.waitForIdle(); tap("Choose from gallery")
    }

    init {
        db = Db(listOf(
            Folders.users.write(User("sooraj", "Sooraj", Role.OWNER, password = PasswordHash("", 1, ""))),
            Folders.users.write(User("dev", "Dev Admin", Role.OWNER, password = PasswordHash("", 1, ""), admin = true)),
            Folders.users.write(User("kiran", "Kiran", Role.TECHNICIAN, technicianId = "t1", password = PasswordHash("", 1, ""))),
            Folders.users.write(User("meera", "Meera Das", Role.ACCOUNTANT)),
            Folders.technicians.write(Technician("t1", "Kiran", "9847000001")),
            Folders.technicians.write(Technician("t2", "Arjun", "9847000002")),
            Folders.brands.write(Brand("b1", "Aqua Guard")), Folders.brands.write(Brand("b2", "Kelvinator")),
            Folders.models.write(Model("m1", "b1", "Purit")), Folders.models.write(Model("m2", "b2", "Aura")),
            Folders.workTypes.write(WorkType("w1", "Service")), Folders.workTypes.write(WorkType("w2", "Replacement")),
            Folders.parts.write(Part("p1", "Carbon Filter")), Folders.parts.write(Part("p2", "Sediment Filter")),
            Folders.customers.write(Customer("c1", "Asha Nair", "9847012345", "12 Beach Road, Calicut")),
        ).toMap())
        apply(AdjustStock("s1", "sooraj", at, "p1", 10, "Opening stock"))
        apply(AdjustStock("s2", "sooraj", at, "p2", 3, "Opening stock"))
        apply(CreateRequest("r1", "sooraj", at, "c1", null, "b1", "m1", "Water leaking from the tap", true, "$today", "t1"))
        apply(CreateRequest("r2", "sooraj", at, null, NewCustomer("Ravi Menon", "9895011111", "Mavoor Road"), "b2", "m2", "Yearly service", false, "$today", "t2"))
        apply(CreateInvoice("i1", "sooraj", at, "c1", null, null, "t2", "${today.minusMonths(6)}", "${today.plusDays(5)}",
            listOf(InvoiceLine("w2", "p1", 1, 125_000), InvoiceLine("w1", amountPaise = 30_050)), "Paid in cash"))
    }

    private var lastOp: Op? = null
    private fun apply(op: Op) { lastOp = op; db = db.with(op.apply(db)) }

    private fun session(username: String, pending: List<Op> = emptyList(), offline: Boolean = false, update: UpdateState? = null, note: String? = null, check: () -> Unit = {}) =
        Session(SyncState(db, true, pending, emptyList(), offline = offline), db.users.getValue(username), false,
                    { op, done -> try { apply(op); lastError = null; done() } catch (e: RuleException) { lastError = e.message } },
                    {}, {}, {}, { _, _, _ -> }, "2.0.0", update, { updateTaps++ }, check, { shareTaps++ }, { u, key -> "PF1.${u.username}.$key" }, health, {}, { op -> apply(op) }, {}, storage = desk, updateNote = note)

    private fun show(username: String, start: String = "home", pending: List<Op> = emptyList(), offline: Boolean = false, update: UpdateState? = null) =
        show({ username }, start, pending, offline, update)

    private fun show(username: () -> String, start: String = "home", pending: List<Op> = emptyList(), offline: Boolean = false, update: UpdateState? = null) = rule.setContent {
        PureFlowTheme { CompositionLocalProvider(LocalInlineDialogs provides true, LocalActivityResultRegistryOwner provides pictures) {
            MainScreen(
                session(username(), pending, offline, update),
                remember { SnackbarHostState() }, start,
            )
        } }
    }

    private fun shot(name: String) {
        rule.waitForIdle()
        val file = File("build/screens/$name.png").also { it.parentFile!!.mkdirs() }
        file.outputStream().use { rule.onAllNodes(isRoot()).onLast().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tap(text: String) {
        val node = rule.onAllNodes(hasText(text) and hasClickAction()).onLast()
        try { node.performScrollTo() } catch (e: AssertionError) { /* already on a screen that does not scroll */ }
        node.performClick()
        rule.waitForIdle()
    }

    private fun type(label: String, text: String) { rule.onNode(hasSetTextAction() and hasText(label)).performTextInput(text); rule.waitForIdle() }

    @Test fun `request to invoice, tapped through`() {
        show("sooraj")
        shot("home")
        rule.onNodeWithText("Running low").performScrollTo(); shot("home-lower")
        rule.onNodeWithText("Good", substring = true).performScrollTo()
        tap("New request")
        type("Mobile number", "9000012345"); type("Name", "Latha")
        tap("Brand"); tap("Aqua Guard"); tap("Model"); tap("Purit")
        type("Problem", "No water flow")
        shot("new-request")
        tap("Save request")
        assertNull(lastError)
        val r = db.requests.values.single { it.details == "No water flow" }
        assertEquals("Latha", db.customers.getValue(r.customerId).name)

        tap("Requests"); shot("requests")
        rule.onNodeWithText("Latha").performClick(); rule.waitForIdle()
        shot("request")
        tap("Create invoice")
        tap("Technician"); tap("Arjun")
        tap("Add item")
        tap("Work type"); tap("Replacement"); tap("Part"); tap("Carbon Filter (9 left)")
        rule.onNode(hasSetTextAction() and hasText("Quantity")).performTextReplacement("20"); rule.waitForIdle()
        rule.onNodeWithText("Only 9 left").assertExists()
        rule.onNode(hasSetTextAction() and hasText("Quantity")).performTextReplacement("2")
        type("Amount for this item (₹)", "450.50")
        shot("add-item")
        tap("Add"); shot("new-invoice")
        tap("Save invoice")
        assertNull(lastError)
        val i = db.invoices.values.single { it.requestId == r.id }
        assertEquals(45_050, i.totalPaise); assertEquals(2, i.number); assertEquals(7, db.stock("p1"))
        assertEquals(RequestStatus.RESOLVED, db.requests.getValue(r.id).status)
        tap("Open invoice"); shot("invoice")
    }

    @Test fun `removing an item frees its stock`() {
        show("sooraj", "requests"); rule.onNodeWithText("Asha Nair").performClick(); rule.waitForIdle(); tap("Create invoice")
        fun add() {
            tap("Add item"); tap("Work type"); tap("Replacement"); tap("Part"); tap("Sediment Filter (3 left)")
            rule.onNode(hasSetTextAction() and hasText("Quantity")).performTextReplacement("3"); type("Amount for this item (₹)", "10"); tap("Add")
        }
        add()
        rule.onNodeWithContentDescription("Remove Sediment Filter × 3").performClick()
        add()
        rule.onNodeWithContentDescription("Remove Sediment Filter × 3").assertExists()
    }

    @Test fun `technician sees only their own work`() {
        show("kiran")
        shot("technician-home")
        rule.onNodeWithText("Users").assertDoesNotExist(); rule.onNodeWithText("Sales today").assertDoesNotExist()
        rule.onNodeWithText("New invoice").assertDoesNotExist()
        tap("Requests")
        rule.onNodeWithText("Asha Nair").assertExists(); rule.onNodeWithText("Ravi Menon").assertDoesNotExist()
        tap("Invoices"); rule.onNodeWithText("Total sales").assertDoesNotExist()
        tap("Stock"); rule.onNodeWithText("New part").assertDoesNotExist()
        tap("More")
        tap("Share the app"); assertEquals(1, shareTaps)
        for (hidden in listOf("Customers", "Sale inquiries", "Brands", "Stock movements", "Reports", "Users", "Technicians")) rule.onNodeWithText(hidden).assertDoesNotExist()
    }

    @Test fun `stock add, remove and refuse`() {
        show("sooraj", "stock"); shot("stock")
        rule.onNodeWithText("Sediment Filter").performClick(); rule.waitForIdle()
        tap("Remove stock"); type("Quantity", "4"); tap("Save")
        assertContains(lastError!!, "Only 3"); assertEquals(3, db.stock("p2"))
        tap("Cancel"); tap("Add stock"); type("Quantity", "7"); tap("Save")
        assertEquals(10, db.stock("p2")); shot("part")
    }

    @Test fun `lists, sales and customer pages open`() {
        show("sooraj", "more"); shot("more")
        tap("Models"); tap("New model"); tap("Brand"); tap("Kelvinator"); type("Name", "Aqua"); tap("Save")
        assertEquals("b2", db.models.values.single { it.name == "Aqua" }.brandId)
        rule.onNodeWithContentDescription("Back").performClick(); rule.waitForIdle()
        tap("Customers"); rule.onNodeWithText("Asha Nair").performClick(); rule.waitForIdle(); shot("customer")
    }

    @Test fun `update is offered on the home screen`() {
        show("kiran", update = UpdateState(Release(2, "2.0.1", "x.apk", "", "Faster invoices")))
        shot("update"); tap("Update"); assertEquals(1, updateTaps)
    }

    @Test fun `on the More page the update shows where it was asked for`() {
        var update by mutableStateOf<UpdateState?>(null); var note by mutableStateOf<String?>(null); val new = Release(2, "2.0.1", "x.apk", "", "Faster invoices")
        rule.setContent { PureFlowTheme { CompositionLocalProvider(LocalInlineDialogs provides true) {
            MoreScreen(session("dev", update = update, note = note, check = { update = UpdateState(new) })) {}
        } } }
        fun below(top: String, bottom: String) = assertTrue(rule.onNodeWithText(top).fetchSemanticsNode().positionInRoot.y < rule.onNodeWithText(bottom).fetchSemanticsNode().positionInRoot.y, "$top above $bottom")
        note = "You have the latest version"; rule.waitForIdle(); rule.onNodeWithText("You have the latest version").performScrollTo(); shot("more-latest")
        note = null; tap("Check for updates"); rule.onNodeWithText("Check for updates").assertDoesNotExist()
        rule.onNodeWithText("Update").assertIsDisplayed(); below("Share the app", "PureFlow 2.0.1 is ready"); below("Update", "Sign out"); shot("more-update")
        tap("Update"); assertEquals(1, updateTaps)
        update = UpdateState(new, 40); rule.waitForIdle(); rule.onNodeWithText("Downloading, 40%").assertIsDisplayed(); below("Share the app", "Downloading, 40%"); shot("more-download")
        update = UpdateState(new); note = "The update stopped"; rule.waitForIdle(); rule.onNodeWithText("The update stopped").assertExists()
    }

    @Test fun `offline notice`() {
        show("sooraj", pending = listOf(AdjustStock("x", "sooraj", at, "p1", 1)), offline = true)
        rule.onNodeWithText("Offline. You are seeing the last synced data. 1 save is waiting to sync.").assertExists()
        shot("offline")
    }

    @Test fun `owner adds a technician and gets the setup code`() {
        show("sooraj", "users"); shot("users")
        rule.onNodeWithContentDescription("Add technician").performClick(); rule.waitForIdle(); type("Full name", "Ravi Kumar"); type("Phone (optional)", "9847000009")
        shot("new-user"); tap("Save and set up phone")
        assertNull(lastError)
        val ravi = db.users.getValue("ravi")
        assertEquals(Role.TECHNICIAN, ravi.role); assertEquals("9847000009", db.technicians.getValue(ravi.technicianId!!).phone)
        rule.onNodeWithText("Send to Ravi Kumar").assertIsEnabled(); shot("setup-send")
        tap("They are here"); rule.onNodeWithContentDescription("Setup code for Ravi Kumar").assertExists()
        rule.onNodeWithContentDescription("Back").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Ravi Kumar").assertExists()
    }

    @Test fun `owner edits, resets and deactivates a user`() {
        apply(SetAdminOwner("a", "dev", at, "sooraj"))
        show("sooraj", "users"); tap("Kiran"); shot("user")
        tap("Reset password"); tap("Reset"); assertNull(db.users.getValue("kiran").password)
        rule.onNodeWithContentDescription("Edit user").performClick(); rule.waitForIdle()
        tap("Accountant"); tap("Save changes"); assertEquals(Role.ACCOUNTANT, db.users.getValue("kiran").role)
        tap("Deactivate user"); tap("Deactivate"); assertFalse(db.users.getValue("kiran").active); shot("user-off")
        tap("Activate again"); assertTrue(db.users.getValue("kiran").active)
    }

    @Test fun `the engineering admin chooses the admin owner`() {
        apply(SaveUser("u2", "dev", at, User("latha", "Latha", Role.OWNER), true))
        show("dev", "user/latha"); tap("Make admin owner"); rule.onNodeWithText("Latha can delete and deactivate staff and other owners. Other owners cannot.").assertExists(); shot("admin-owner-confirm")
        rule.onAllNodesWithText("Make admin owner").onLast().performClick(); rule.waitForIdle(); assertNull(lastError); assertEquals("latha", db.adminOwner)
        rule.onNodeWithText("Remove as admin owner").performScrollTo(); shot("admin-owner")
    }

    @Test fun `other owners see no delete or deactivate and cannot tell who the admin owner is`() {
        val ready = PasswordHash("", 1, "")
        for ((login, name) in listOf("latha" to "Latha", "biju" to "Biju")) { apply(SaveUser(login, "dev", at, User(login, name, Role.OWNER), true)); apply(ChangePassword("p$login", login, at, null, ready)) }
        apply(SetAdminOwner("a", "dev", at, "latha"))
        var viewer by mutableStateOf("sooraj"); var page by mutableStateOf("user/latha")
        rule.setContent { PureFlowTheme { CompositionLocalProvider(LocalInlineDialogs provides true) { key(viewer, page) { UserScreen(session(viewer), page.substringAfter('/'), {}, {}) } } } }
        fun words(): List<String> { rule.waitForIdle(); return rule.onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true).fetchSemanticsNodes().flatMap { n ->
            n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() } }
        val admin = words(); shot("owner-sees-owner"); page = "user/biju"; val other = words()
        assertEquals(admin.map { it.replace("Latha", "X").replace("latha", "x").replace("LA", "X") }, other.map { it.replace("Biju", "X").replace("biju", "x").replace("BI", "X") }, "both owners must look the same")
        page = "user/kiran"; val staff = words(); shot("owner-sees-staff"); assertTrue("Reset password" in staff && "Edit user" in staff)
        for (seen in listOf(admin, other, staff)) assertTrue(seen.none { t -> listOf("delete", "deactivate", "admin").any { it in t.lowercase() } }, "$seen")
        viewer = "latha"; val theirs = words(); assertTrue("Delete user" in theirs && "Deactivate user" in theirs); assertTrue(theirs.none { "admin" in it.lowercase() })
    }

    @Test fun `owner deletes a technician`() {
        apply(SetAdminOwner("a", "dev", at, "sooraj"))
        show("sooraj", "users"); tap("Kiran"); rule.onNodeWithText("Delete user").performScrollTo(); shot("user-delete"); tap("Delete user")
        rule.onNodeWithText("1 open job goes back to Not assigned.", substring = true).assertExists(); shot("user-delete-confirm"); tap("Delete"); assertNull(lastError)
        assertFalse("kiran" in db.users); rule.onNodeWithText("Your staff").assertExists(); rule.onNodeWithText("Kiran").assertDoesNotExist()
    }

    @Test fun `an owner cannot lock themselves out`() {
        show("sooraj", "users"); tap("Sooraj (you)")
        rule.onNodeWithText("Delete user").assertDoesNotExist()
        rule.onNodeWithText("Deactivate user").assertDoesNotExist()
    }

    @Test fun `only owners see reports`() {
        show("meera", "more"); for (hidden in listOf("Users", "Reports", "Shop details")) rule.onNodeWithText(hidden).assertDoesNotExist()
    }

    @Test fun `the accountant cannot open a report by address`() { show("meera", "report/DAILY"); rule.onNodeWithText("Only owners can see reports.").assertExists() }

    @Test fun `owner reads the overview`() {
        show("sooraj", "more"); tap("Reports"); shot("reports"); tap("12 months"); rule.onNodeWithText("Sales by technician").performScrollTo(); shot("reports-lower")
    }

    @Test fun `accountant takes a sale inquiry through to an invoice`() {
        show("meera"); tap("New inquiry")
        rule.onNodeWithText("Enter the customer's name").assertExists()
        type("Customer name", "Beena"); type("Phone number", "9847055555"); type("Place", "Feroke"); type("Address", "Near the bridge")
        shot("new-inquiry"); type("Interested in (optional)", "RO purifier"); tap("Save inquiry"); assertNull(lastError)
        val q = db.inquiries.values.single()
        assertEquals(listOf("Beena", "9847055555", "Feroke", "Near the bridge", "meera"), listOf(q.name, q.phone, q.place, q.address, q.createdBy))
        shot("home-accountant"); tap("Inquiries"); shot("inquiries"); tap("Beena"); shot("inquiry")
        rule.onNodeWithContentDescription("Edit inquiry").performClick(); rule.waitForIdle()
        rule.onNode(isToggleable()).performScrollTo().performClick(); tap("Save inquiry")
        assertEquals("${today.plusDays(2)}", db.inquiries.getValue(q.id).followUpDate)
        tap("Close as not sold"); type("Reason", "Price"); tap("Close inquiry"); assertEquals(InquiryStatus.LOST, db.inquiries.getValue(q.id).status)
        tap("Open again"); tap("Mark as sold"); tap("Create invoice")
        rule.onNode(hasSetTextAction() and hasText("Beena")).assertExists()
        rule.onNode(hasSetTextAction() and hasText("Near the bridge, Feroke")).assertExists()
    }

    @Test fun `staff fill in their profile and only an owner opens the ID card`() {
        var viewer by mutableStateOf("kiran")
        show({ viewer })
        rule.onNodeWithText("Still needed: photo, phone number, ID card").assertExists(); shot("home-profile-prompt")
        tap("Complete your profile"); shot("profile-empty")
        drawPicture(900, 1200, 0xFFB9D8E8.toInt())
        rule.onNodeWithContentDescription("Add photo", useUnmergedTree = true).performClick(); rule.waitForIdle(); shot("choose-photo"); tap("Choose from gallery")
        rule.waitUntil(10_000) { db.profile("kiran").photo != null }
        val small = android.util.Base64.decode(db.profile("kiran").photo, 0).let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }
        assertEquals(360 to 360, small.width to small.height)
        tap("Add contact details"); rule.onNode(hasSetTextAction() and hasText("9847000001")).assertExists()
        type("Home address (optional)", "Rose Villa, Feroke"); type("Contact name", "Latha"); type("Contact phone", "9847000099"); tap("Save details"); assertNull(lastError)

        tap("Add an Aadhaar card"); drawPicture(1600, 1000, 0xFFF4E3C8.toInt())
        type("Aadhaar number", "2345"); type("Aadhaar number", "6789"); assertTrue(rule.onAllNodesWithText("Enter all 12 digits, or only the last 4").fetchSemanticsNodes().isNotEmpty())
        type("Aadhaar number", "0124"); choosePicture("Front")
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Change front photo").fetchSemanticsNodes().isNotEmpty() }
        shot("id-form"); tap("Save ID card"); assertNull(lastError)
        assertTrue(db.profile("kiran").complete); shot("profile")
        rule.onNodeWithText("Remove").performScrollTo(); shot("profile-lower")
        rule.onNodeWithText("Open ID card").assertDoesNotExist()
        assertEquals("234567890124", db.idCard("kiran")!!.number)

        viewer = "sooraj"; rule.waitForIdle()
        tap("Open ID card"); rule.waitUntil(10_000) { rule.onAllNodesWithText("2345 6789 0124").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("Front of the card").assertExists(); shot("id-open")
    }

    @Test fun `technicians and services due`() {
        show("sooraj", "technicians"); shot("technicians"); tap("Arjun"); shot("technician")
        rule.onNodeWithText("Create login").assertExists()
    }

    @Test fun `services due leads to a request for that customer`() {
        show("sooraj", "due"); shot("due"); rule.onNodeWithText("Open service request").assertExists()
        for (r in db.requests.values.filter { it.customerId == "c1" && it.status == RequestStatus.PLACED }) apply(RejectRequest("x-${r.id}", "sooraj", at, r.id, "Asked twice"))
        rule.waitForIdle(); tap("Create service request")
        rule.onNodeWithText("Existing customer").assertExists()
    }

    @Test @org.robolectric.annotation.Config(qualifiers = "+night") fun `dark mode`() { show("sooraj"); shot("home-dark"); tap("Requests"); shot("requests-dark") }

    @Test fun `the setup message fits new and existing users`() {
        val code = SetupCode("a/b", username = "kiran", token = "t")
        val existing = setupMessage(db.users.getValue("kiran"), code.encode()); val new = setupMessage(db.users.getValue("meera"), code.encode())
        assertTrue("usual password" in existing && "Install" !in existing && "Choose" !in existing); assertTrue("Install the app" in new && "Choose your own password" in new)
        assertEquals(listOf(code, code), listOf(existing, new).map { SetupCode.parse(it) })
        show("sooraj", "setup-code/kiran"); rule.onNodeWithText("They sign in with their usual password").assertExists(); shot("setup-send-existing")
    }

    @Test fun `pasting a setup code always gives an answer`() {
        val clipboard = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>().getSystemService(android.content.ClipboardManager::class.java)
        fun copy(text: String) = clipboard.setPrimaryClip(android.content.ClipData.newPlainText("", text))
        val kiran = db.users.getValue("kiran"); val message = setupMessage(kiran, SetupCode("a/b", username = "kiran", token = "t").encode())
        var taken by mutableStateOf<String?>(null); var problem by mutableStateOf<String?>(null)
        rule.setContent { PureFlowTheme { SignInScreen(remember { SnackbarHostState() }, kiran, false, {}, { taken = it }, taken != null, problem) {} } }
        tap("Forgot password or new setup code")
        copy("Hello"); tap("Paste setup code"); rule.onNodeWithText("no setup code in it", substring = true).assertExists(); shot("paste-problem"); assertNull(taken)
        copy(message); tap("Paste setup code"); assertEquals(message, taken)
        rule.onNodeWithText("Your new setup code is in place", substring = true).assertExists(); rule.onNodeWithText("Paste setup code").assertDoesNotExist(); shot("paste-done")
        problem = "The shop's data has moved"; rule.waitForIdle(); rule.onNodeWithText("The shop's data has moved.").assertExists(); rule.onNodeWithText("in place", substring = true).assertDoesNotExist()
    }

    @Test fun `setup code with a separate key`() {
        show("dev", "users"); tap("Kiran"); tap("Set up their phone"); tap("They are here"); rule.onNode(isToggleable()).performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithContentDescription("Setup code for Kiran").assertDoesNotExist()
        type("GitHub key", "github_pat_example")
        rule.onNodeWithContentDescription("Setup code for Kiran").assertExists(); shot("setup-code")
    }

    @Test fun `owners and staff never see where the data is`() {
        show("sooraj", "users"); tap("Kiran"); tap("Set up their phone"); rule.onNode(isToggleable()).assertDoesNotExist()
        rule.onNodeWithText("GitHub", substring = true).assertDoesNotExist()
    }

    @Test fun `an owner cannot open data volume by address`() { show("sooraj", "volume"); rule.onNodeWithText("This page is only for the engineering admin.").assertExists() }

    @Test fun `admin sees how much data is saved`() {
        desk = StorageDesk("shop/data", volume = OnlineVolume(12, 1_900_000, 5_300))
        show("dev", "more"); tap("Data volume"); rule.onNodeWithText("5.2 MB").assertExists(); rule.onNodeWithText("Job photos").assertExists(); shot("volume")
        rule.onNodeWithText("Fullest folder", substring = true).performScrollTo(); shot("volume-lower")
    }

    @Test fun `an owner cannot open data storage by address`() { show("sooraj", "storage"); rule.onNodeWithText("This page is only for the engineering admin.").assertExists() }

    @Test fun `admin moves the data once every phone is ready`() {
        var moved: Triple<String, String, List<String>>? = null
        desk = StorageDesk("o/data", move = { repo, key, phones, done -> moved = Triple(repo, key, phones.map { it.id }); done() })
        apply(CheckIn("d1", "kiran", at, Device("p1", "kiran", "2.7.0", 10, "Pixel 8", "16", at, publicKey = "k")))
        apply(CheckIn("d2", "sooraj", at, Device("p2", "sooraj", "2.6.0", 9, "Vivo V2348", "16", at)))
        show("dev", "more"); tap("Data storage"); shot("storage"); tap("Move the data or replace the key")
        val app = org.robolectric.Shadows.shadowOf(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>())
        tap("New key"); assertEquals("https:", app.nextStartedActivity.run { assertTrue("personal-access-tokens" in dataString!!); selector!!.dataString })
        type("Repository (account/name)", "https://github.com/shop/data"); type("GitHub key", "github_pat_x")
        rule.onNodeWithText("Update PureFlow on Sooraj's Vivo V2348", substring = true).performScrollTo().assertExists(); shot("storage-phones")
        rule.onNodeWithText("Move the data").assertIsNotEnabled()
        rule.onAllNodes(isToggleable())[if (db.devices.values.sortedByDescending { it.lastSeen }.first().id == "p2") 0 else 1].performScrollTo().performClick(); rule.waitForIdle()
        tap("Move the data"); shot("storage-confirm"); tap("Move")
        assertEquals(Triple("shop/data", "github_pat_x", listOf("p1")), moved)
    }

    @Test fun `admin sees which phones have moved and what was saved in the old place`() {
        desk = StorageDesk("shop/data", oldPlace = OldPlace.Open("o/data", listOf(Save(Instant.now(), "kiran", "New invoice"))))
        db = db.with(mapOf(Move("m1", "dev", at, "shop/data", mapOf("p1" to "x", "p2" to "x")).file()))
        apply(CheckIn("d1", "kiran", at, Device("p1", "kiran", "2.7.0", 10, "Pixel 8", "16", at, publicKey = "k", moveId = "m1")))
        apply(CheckIn("d2", "sooraj", at, Device("p2", "sooraj", "2.7.0", 10, "Vivo V2348", "16", at, publicKey = "k")))
        show("dev", "storage"); rule.onNodeWithText("1 of 2 phones have changed over").assertExists()
        rule.onNodeWithText("1 saved there after the move").performScrollTo().assertExists(); shot("storage-moved")
    }

    @Test fun `owner never meets the engineering admin`() {
        apply(CreateRequest("r9", "dev", at, "c1", null, "b1", "m1", "By support", false, "$today", null))
        show("sooraj", "users"); rule.onNodeWithText("Dev Admin").assertDoesNotExist()
        rule.onNodeWithContentDescription("Back").performClick(); rule.waitForIdle()
    }

    @Test fun `owner cannot open the admin by address`() { show("sooraj", "user/dev"); rule.onNodeWithText("User not found.").assertExists() }

    @Test fun `admin sees app health, not sales`() {
        apply(CheckIn("d", "kiran", at, Device("d1", "kiran", "2.3.0", 5, "Pixel 8", "16", at, 1_400, listOf(Crash(at, "2.3.0", "NullPointerException\nHomeKt.Hero:12")))))
        show("dev"); shot("home-admin")
        rule.onNodeWithText("Sales today").assertDoesNotExist(); rule.onNodeWithText("₹", substring = true).assertDoesNotExist(); rule.onNodeWithText("App health").assertExists()
        rule.onNodeWithText("2 things need a look").assertExists() // the crash, and the phone on an old version
        rule.onNodeWithText("Who uses PureFlow").assertDoesNotExist(); tap("People"); rule.onNodeWithText("Who uses PureFlow").assertExists(); shot("home-admin-lower")
        tap("Users"); rule.onNodeWithText("Dev Admin (you)").performScrollTo().assertExists(); shot("users-admin")
        tap("Activity"); shot("activity"); tap("Home"); rule.onAllNodesWithText("Phones").onFirst().performClick(); rule.waitForIdle(); shot("phones"); rule.onNodeWithText("1 crash").assertExists()
    }

    /** A shop in use: five people, four phones and two weeks of saves. */
    private fun busyShop() {
        for ((login, name) in listOf("arjun" to "Arjun Das", "latha" to "Latha Menon")) apply(SaveUser(login, "dev", at, User(login, name, Role.OWNER), true))
        drawPicture(600, 600, 0xFFB9D8E8.toInt())
        apply(SavePhoto("ph", "dev", at, "dev", android.util.Base64.encodeToString(picture.readBytes(), android.util.Base64.NO_WRAP)))
        apply(SaveProfile("pr", "dev", at, Profile("dev", "9847000123", "Calicut")))
        val yesterday = "${Instant.now().minusSeconds(86_400)}"
        for ((i, d) in listOf(
            Device("d1", "kiran", "2.4.0", 6, "Pixel 8", "16", at, 1_400), Device("d2", "meera", "2.4.0", 6, "Vivo V2348", "15", at, 1_900),
            Device("d3", "sooraj", "2.3.0", 5, "Samsung S24", "16", yesterday, 1_100), Device("d4", "dev", "2.4.0", 6, "Pixel 9", "16", at, 900),
        ).withIndex()) apply(CheckIn("ci$i", d.username, at, d))
        val midnight = today.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant()
        val who = listOf("kiran", "meera", "kiran", "sooraj", "arjun"); val what = listOf("Create invoice", "New service request for Asha Nair", "Adjust stock", "New sale inquiry", "Receive payment")
        val saves = (0L..13L).flatMap { d -> (0 until ((d * 7 + 5) % 11).toInt()).map { n -> Save(minOf(midnight.minusSeconds(d * 86_400).plusSeconds(3_600L * (8 + (n * 3 + d) % 13)), Instant.now().minusSeconds(60L * (n + 1))), who[(n + d.toInt()) % 5], what[n % 5], "dev".takeIf { n == 3 }) } }
        health = Health(saves, Usage(4_800, 5_000, 2_048), Release(6, "2.4.0", "x.apk", ""))
    }

    private val scrolls get() = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).onFirst().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue()

    @Test fun `the admin's front page fits its tabs on one screen`() {
        busyShop(); show("dev")
        for ((tab, parts) in listOf(
            "Health" to listOf("App health", "3 of 4", "Healthy"), "People" to listOf("Who uses PureFlow", "3 of 4 up to date"),
            "Usage" to listOf("Saves per day", "Latest"), "Tools" to listOf("Your tools", "What PureFlow holds", "About you"),
        )) {
            tap(tab); shot("front-${tab.lowercase()}"); for (part in parts) rule.onNodeWithText(part).assertExists()
            rule.onNodeWithText("1 thing needs a look").assertExists(); rule.onNodeWithText("₹", substring = true).assertDoesNotExist()
            assertEquals(0f, scrolls, "$tab needs scrolling")
        }
        tap("Usage"); val d = today.minusDays(1); val n = health!!.saves.count { it.at.atZone(java.time.ZoneId.systemDefault()).toLocalDate() == d }
        rule.onNodeWithContentDescription("${d.format(java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH))}: ${if (n == 1) "1 save" else "$n saves"}").performClick(); rule.onNodeWithText("Yesterday, by", substring = true).assertExists()
        tap("1 thing needs a look"); rule.onNodeWithText("App health").assertExists()
        tap("Tools"); tap("Share the app"); assertEquals(1, shareTaps); tap("Data storage"); rule.onNodeWithText("Your tools").assertDoesNotExist()
    }

    @Test fun `every section of the admin's front page folds, and stays that way`() {
        busyShop(); var visit by mutableStateOf(0)
        rule.setContent { PureFlowTheme { key(visit) { MainScreen(session("dev"), remember { SnackbarHostState() }) } } }
        fun folds(title: String, inside: String, open: Boolean) {
            fun check(shown: Boolean) = rule.onAllNodesWithText(inside).assertCountEquals(if (shown) 1 else 0)
            fun fold() { rule.onAllNodes(hasText(title) and SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription)).onFirst().performScrollTo().performClick(); rule.waitForIdle() }
            check(open); fold(); check(!open); fold(); check(open)
        }
        folds("App health", "Healthy", true); tap("People"); folds("Who uses PureFlow", "Arjun", true); folds("Phones", "Vivo V2348", false)
        tap("Usage"); folds("Saves per day", "Afternoon", true); folds("Latest", "See all", false)
        tap("Tools"); folds("Your tools", "Data volume", true); folds("What PureFlow holds", "AMC contracts", false); folds("About you", "9847000123", false)
        tap("Your tools"); tap("What PureFlow holds"); shot("front-folded"); visit = 1; rule.waitForIdle()
        rule.onNodeWithText("Data volume").assertDoesNotExist(); rule.onNodeWithText("AMC contracts").assertExists()
    }

    @Test fun `the tabs stay in reach when the admin's front page is scrolled`() {
        busyShop(); show("dev"); tap("Tools"); tap("What PureFlow holds"); tap("About you"); rule.onNodeWithText("2 of 3 complete", substring = true).performScrollTo(); shot("front-scrolled")
        rule.onAllNodesWithText("Dev Admin").assertCountEquals(2); tap("Usage"); rule.onNodeWithText("Saves per day").assertIsDisplayed()
    }

    @Test @org.robolectric.annotation.Config(qualifiers = "+night") fun `the admin's front page in the dark`() { busyShop(); show("dev"); shot("front-dark"); tap("Usage"); shot("front-dark-usage") }

    @Test @org.robolectric.annotation.Config(qualifiers = "w320dp-h1100dp-xhdpi", fontScale = 1.3f) fun `the admin's front page on a small phone with large text`() {
        busyShop(); show("dev"); for (tab in listOf("Health", "People", "Usage", "Tools")) { tap(tab); shot("front-small-${tab.lowercase()}") }
    }

    @Test fun `the admin's front page claims nothing before GitHub has answered`() {
        health = null; show("dev"); shot("admin-front-loading")
        rule.onNodeWithText("Checking the app").assertExists(); rule.onNodeWithText("Everything is running well").assertDoesNotExist()
    }

    @Test fun `the admin's front page when all is well, and when the phone is offline`() {
        busyShop(); db.devices.values.first { it.id == "d3" }.let { apply(CheckIn("new", it.username, at, it.copy(version = "2.4.0", versionCode = 6))) }
        var offline by mutableStateOf(false)
        rule.setContent { PureFlowTheme { MainScreen(session("dev", offline = offline), remember { SnackbarHostState() }) } }
        rule.onNodeWithText("Everything is running well").assertExists(); shot("admin-front-well")
        offline = true; rule.waitForIdle(); rule.onNodeWithText("1 thing needs a look").assertExists(); rule.onNodeWithText("Down").assertExists()
    }

    @Test fun `only the engineering admin gets the profile front page`() {
        var viewer by mutableStateOf("sooraj"); show({ viewer })
        for (u in listOf("sooraj", "meera", "kiran")) { viewer = u; rule.waitForIdle(); for (hidden in listOf("App health", "Who uses PureFlow", "Your tools")) rule.onNodeWithText(hidden).assertDoesNotExist() }
    }

    @Test fun `nobody finds a reset in the app`() {
        apply(SetTestMode("t", "dev", at, true))
        var viewer by mutableStateOf("dev"); show({ viewer }, "more")
        for (u in listOf("dev", "sooraj")) { viewer = u; rule.waitForIdle(); rule.onNodeWithText("Share the app").assertExists(); for (word in listOf("reset", "test mode")) rule.onNodeWithText(word, substring = true, ignoreCase = true).assertDoesNotExist() }
        viewer = "dev"; tap("Home"); tap("Tools"); for (word in listOf("reset", "test mode")) rule.onNodeWithText(word, substring = true, ignoreCase = true).assertDoesNotExist()
        rule.mainClock.advanceTimeBy(1_000); shot("front-no-reset"); tap("Reports"); rule.onNodeWithText("Your tools").assertDoesNotExist()
    }

    @Test fun `owner follows the team and views a technician's home page`() {
        show("sooraj"); tap("Team"); shot("team"); rule.onNodeWithText("Dev Admin").assertDoesNotExist()
        tap("Kiran"); shot("team-member"); rule.onNodeWithText("Latest work in the app").performScrollTo(); rule.onNodeWithText("Create invoice").assertExists()
        rule.onNodeWithText("See their home page").performScrollTo(); tap("See their home page"); shot("view-home")
        rule.onNodeWithText("Your open jobs").assertExists()
        tap("Finish and create invoice"); rule.onNodeWithText("Your open jobs").assertExists()
        tap("New request"); rule.onNodeWithText("Your open jobs").assertExists()
        rule.onNodeWithText("Asha Nair").performScrollTo().performClick(); rule.waitForIdle(); rule.onNodeWithText("Water leaking from the tap").assertExists()
    }

    @Test fun `messages with read ticks`() {
        var viewer by mutableStateOf("sooraj")
        show({ viewer }); rule.onNodeWithContentDescription("Messages").performClick(); rule.waitForIdle(); rule.onNodeWithText("Dev Admin").assertDoesNotExist()
        tap("Kiran"); rule.onNode(hasSetTextAction()).performTextInput("Please visit Asha Nair at 4 pm"); rule.onNodeWithContentDescription("Send").performClick(); rule.waitForIdle()
        rule.onNodeWithContentDescription("Sent").assertExists(); shot("chat-sent")
        rule.onNodeWithContentDescription("Back").performClick(); rule.waitForIdle(); rule.onNodeWithContentDescription("Back").performClick(); rule.waitForIdle()
        viewer = "kiran"; rule.waitForIdle(); shot("home-new-message")
        assertEquals(1, db.unreadMessages("kiran").size)
        rule.onNodeWithText("Please visit Asha Nair at 4 pm").performClick(); rule.waitForIdle()
        assertEquals(0, db.unreadMessages("kiran").size)
        rule.onNode(hasSetTextAction()).performTextInput("On my way"); rule.onNodeWithContentDescription("Send").performClick(); rule.waitForIdle()
        viewer = "sooraj"; rule.waitForIdle()
        rule.onNodeWithContentDescription("Back").performClick(); rule.waitForIdle(); rule.onNodeWithContentDescription("Messages").performClick(); rule.waitForIdle(); shot("messages")
        tap("Kiran"); rule.onNodeWithContentDescription("Read").assertExists(); shot("chat-read")
    }

    @Test fun `viewing a home page never shows that person's messages`() {
        apply(SendMessage("m", "meera", at, "kiran", "Private words"))
        show("sooraj", "view-home/kiran"); rule.onNodeWithText("Your open jobs").assertExists(); rule.onNodeWithText("Private words").assertDoesNotExist()
    }

    @Test fun `the engineering admin works as an owner and comes back`() {
        apply(SendMessage("m", "meera", at, "sooraj", "Private words"))
        show("dev", "users"); tap("Sooraj"); rule.onNodeWithText("Work as Sooraj").performScrollTo(); shot("work-as-button"); tap("Work as Sooraj")
        rule.onNodeWithText("Working as Sooraj").assertIsDisplayed(); rule.onNodeWithText("Private words").assertDoesNotExist(); shot("work-as-home")
        rule.onAllNodesWithText("Reports").onFirst().performClick(); rule.waitForIdle(); rule.onNodeWithText("12 months").assertExists(); rule.onNodeWithText("Working as Sooraj").assertIsDisplayed(); shot("work-as-report")
        rule.onNodeWithContentDescription("Back").performClick(); rule.waitForIdle()
        tap("More"); for (hidden in listOf("Messages", "Sign out", "Change password", "Phones")) rule.onNodeWithText(hidden).assertDoesNotExist()
        tap("Brands"); tap("New brand"); type("Name", "Zen"); tap("Save"); assertNull(lastError); assertTrue(db.brands.values.any { it.name == "Zen" })
        lastOp!!.let { assertEquals("sooraj", it.by); assertEquals("dev", it.helper) }
        tap("Stop"); rule.onNodeWithText("Working as Sooraj").assertDoesNotExist(); rule.onNodeWithText("Work as Sooraj").assertExists()
        rule.onNodeWithContentDescription("Back").performClick(); rule.waitForIdle(); shot("work-as-back"); rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Kiran")); tap("Kiran"); tap("Work as Kiran"); rule.onNodeWithText("Your open jobs").assertExists()
        tap("Finish and create invoice"); rule.onNodeWithText("Working as Kiran").assertExists(); rule.onNodeWithText("Your open jobs").assertDoesNotExist(); shot("work-as-invoice")
    }

    @Test fun `a technician cannot open the team pages`() { show("kiran", "view-home/meera"); rule.onNodeWithText("Only owners can see how the team is doing.").assertExists() }

    @Test fun `accountant's home`() { show("meera"); shot("home-accountant-full"); rule.onNodeWithText("Needs a technician").assertExists() }

    @Test fun `first start and password screens`() {
        var step by mutableStateOf(0)
        var chosen: String? = null
        rule.setContent { PureFlowTheme {
            val bar = remember { SnackbarHostState() }
            when (step) {
                0 -> SetupScreen(bar, false, {}, {}, { _, _, _ -> })
                1 -> ChoosePasswordScreen(bar, db.users.getValue("kiran"), false) { chosen = it }
                else -> SignInScreen(bar, db.users.getValue("kiran"), false, {}, {}) {}
            }
        } }
        shot("setup")
        step = 1; rule.waitForIdle()
        type("New password", "filter-2026"); type("Repeat password", "filter-202")
        rule.onNodeWithText("The passwords do not match").assertExists()
        rule.onNodeWithText("Save password").assertIsNotEnabled()
        type("Repeat password", "6"); tap("Save password"); assertEquals("filter-2026", chosen)
        step = 2; shot("sign-in")
    }
}
