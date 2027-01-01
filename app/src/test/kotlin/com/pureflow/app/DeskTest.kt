package com.pureflow.app

import android.graphics.Bitmap
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.Role as Kind
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.pureflow.app.ui.*
import com.pureflow.core.*
import java.io.File
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The accountant's tablet layout. Pictures go to app/build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-land-xhdpi")
class DeskTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val at = nowIso(); private val today = LocalDate.now()
    private var db by mutableStateOf(Db(emptyMap()))
    private var page by mutableStateOf<String?>(null)
    private fun apply(op: Op) { db = db.with(op.apply(db)) }
    init {
        val pass = PasswordHash("", 1, "")
        db = Db(listOf(
            Folders.users.write(User("anu", "Anu Thomas", Role.OWNER, password = pass)), Folders.users.write(User("meera", "Meera Das", Role.ACCOUNTANT, password = pass)),
            Folders.users.write(User("kiran", "Kiran", Role.TECHNICIAN, technicianId = "t1", password = pass)),
            Folders.technicians.write(Technician("t1", "Kiran", "9847000001")), Folders.technicians.write(Technician("t2", "Arjun Das", "9847000002")),
            Folders.brands.write(Brand("b1", "Kent")), Folders.models.write(Model("m1", "b1", "Grand Plus")),
            Folders.workTypes.write(WorkType("w1", "Service")), Folders.workTypes.write(WorkType("w2", "Replacement")),
            Folders.parts.write(Part("p1", "Carbon Filter")), Folders.parts.write(Part("p2", "RO Membrane")), Folders.parts.write(Part("p3", "Sediment Filter")),
            Folders.customers.write(Customer("c1", "Asha Nair", "9847012345", "12 Beach Road, Calicut")), Folders.customers.write(Customer("c2", "Ravi Menon", "9895011111", "Mavoor Road")),
            Folders.customers.write(Customer("c3", "Beena Paul", "9895022222", "Feroke")),
        ).toMap())
        apply(AdjustStock("a1", "anu", at, "p1", 40)); apply(AdjustStock("a2", "anu", at, "p2", 2)); apply(AdjustStock("a3", "anu", at, "p3", 3))
        apply(SavePurifier("u1", "anu", at, Purifier("u1", "c1", "b1", "m1", "KNT-4471", "Kitchen", "${today.minusYears(1)}", "${today.plusDays(90)}", createdBy = "", createdAt = "")))
        apply(CreateAmc("amc1", "anu", at, "u1", "t1", "${today.minusDays(350)}", "${today.minusDays(350)}", "${today.plusDays(14)}", 3, true, "${today.minusDays(250)}", 350_000, 350_000))
        val c = listOf("c1", "c2", "c3")
        for (i in 0..11) apply(CreateInvoice("i$i", "meera", at, c[i % 3], null, null, if (i % 2 == 0) "t1" else "t2", "$today", "${today.plusMonths(5)}",
            listOf(InvoiceLine("w2", "p1", 1, 145_000), InvoiceLine("w1", amountPaise = 60_000 + i * 2_500L)), paidPaise = if (i % 4 == 1) 0 else 205_000 + i * 2_500L))
        apply(CreateInvoice("late", "meera", at, null, NewCustomer("Latha Menon", "9847033333", "Beypore"), null, "t1", "${today.minusMonths(7)}", "${today.minusDays(9)}", listOf(InvoiceLine("w1", amountPaise = 90_000)), paidPaise = 90_000))
        apply(CreateInvoice("late2", "meera", at, null, NewCustomer("Joseph Mathew", "9847044444", "Kallai"), null, "t2", "${today.minusMonths(7)}", "${today.minusDays(3)}", listOf(InvoiceLine("w1", amountPaise = 90_000)), paidPaise = 90_000))
        apply(CreateRequest("r1", "meera", at, "c1", null, "b1", "m1", "Water tastes bad", false, "$today", "t1", null, false, "$today", "10:30"))
        apply(CreateRequest("r2", "meera", at, "c2", null, "b1", "m1", "No water flow", true, "$today", "t2", null, false, "$today", "14:00"))
        apply(CreateRequest("r3", "meera", at, "c3", null, "b1", "m1", "Leaking tap", false, "$today", null))
        apply(SaveInquiry("q1", "meera", at, Inquiry("q1", "Fathima", "9847055555", "Feroke", createdBy = "", createdAt = "", interest = "RO purifier", followUpDate = "$today"), true))
        apply(SendMessage("m1", "anu", at, "meera", "Please call Ravi about the payment"))
    }
    private fun session(user: String) = Session(SyncState(db, true, emptyList(), emptyList()), db.users.getValue(user), false, { op, done -> apply(op); done() }, {}, {}, {}, { _, _, _ -> }, "2.9.0", null, {}, {}, {}, { _, _ -> null }, null, {}, { apply(it) }, {})
    private fun show(user: String = "meera") = rule.setContent { PureFlowTheme { CompositionLocalProvider(LocalInlineDialogs provides true) {
        Room { MainScreen(session(user), remember { SnackbarHostState() }, "home", page) { page = null } }
    } } }
    private fun shot(name: String) {
        rule.waitForIdle(); val file = File("build/screens/desk-$name.png").also { it.parentFile!!.mkdirs() }
        file.outputStream().use { rule.onAllNodes(isRoot()).onLast().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun tap(text: String) {
        val node = rule.onAllNodes(hasText(text) and hasClickAction()).onLast()
        try { node.performScrollTo() } catch (e: AssertionError) { /* already in view */ }
        node.performClick(); rule.waitForIdle()
    }
    private val isMenu = SemanticsMatcher.expectValue(SemanticsProperties.Role, Kind.Tab)
    private fun menu(name: String) { rule.onNode(hasText(name) and isMenu).performScrollTo().performClick(); rule.waitForIdle() }
    private fun type(label: String, text: String) { rule.onNode(hasSetTextAction() and hasText(label)).performTextInput(text); rule.waitForIdle() }
    private fun sees(text: String) = rule.onAllNodesWithText(text).onFirst().assertIsDisplayed()
    private fun gone(text: String) = rule.onNodeWithText(text).assertDoesNotExist()
    private fun back() { rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; rule.waitForIdle() }
    /** The room the app has. MainActivity handles a turn itself; the activity of these tests would start over. */
    private var room by mutableStateOf<DpSize?>(null)
    private fun turn(w: Int, h: Int) { room = DpSize(w.dp, h.dp); rule.waitForIdle() }
    @Composable private fun Room(content: @Composable () -> Unit) {
        val density = LocalDensity.current; val real = LocalWindowInfo.current; val size = room
        val info = if (size == null) real else object : WindowInfo { override val isWindowFocused = true; override val containerSize = with(density) { IntSize(size.width.roundToPx(), size.height.roundToPx()) } }
        CompositionLocalProvider(LocalWindowInfo provides info) { Box(if (size == null) Modifier else Modifier.size(size)) { content() } }
    }

    @Test fun `a record opens beside its list and leads on`() {
        show(); shot("home"); sees("Visits today"); sees("New invoice"); sees("Inquiries")
        menu("Requests"); sees("Choose a request to see it here"); shot("requests-empty")
        tap("Ravi Menon"); sees("Product and problem"); sees("Search customer or problem"); shot("request")
        rule.onNodeWithContentDescription("Back").assertDoesNotExist()
        tap("Beena Paul"); sees("Not under warranty")
        menu("Customers"); tap("Asha Nair"); sees("Purifiers"); shot("customer")
        // On to the purifier in the same pane, and back to the customer.
        tap("Kent Grand Plus (Kitchen)"); sees("Parts and visits"); rule.onNodeWithContentDescription("Back").performClick(); rule.waitForIdle(); sees("Purifiers")
        // Each section keeps what was open.
        menu("Requests"); sees("Not under warranty")
        back(); sees("Services to book"); rule.onNode(hasText("Home") and isMenu).assertIsSelected()
    }

    @Test fun `the home page opens records in their section`() {
        show(); tap("Latha Menon"); rule.onNode(hasText("Invoices") and isMenu).assertIsSelected(); sees("Details"); shot("from-home")
        page = "chat/anu"; rule.waitForIdle(); rule.onNode(hasText("Messages") and isMenu).assertIsSelected(); shot("chat"); rule.onNodeWithContentDescription("Send").assertExists()
    }

    @Test fun `every section opens`() {
        show()
        for (x in Area.entries - Area.HOME) { menu(x.label); shot("list-${x.route}"); rule.onNode(hasText(x.label) and isMenu).assertIsSelected(); rule.onNodeWithContentDescription("Back").assertDoesNotExist(); sees(x.choose) }
        menu("Services due"); sees("Latha Menon"); menu("Stock"); tap("RO Membrane"); sees("Where it is"); shot("part")
        menu("More"); gone("AMC contracts"); tap("Brands"); sees("New brand"); shot("more-brands"); tap("Technicians"); sees("New technician"); rule.onNodeWithContentDescription("Back").performClick(); rule.waitForIdle(); sees("New brand")
        menu("Invoices"); rule.onAllNodesWithText("Beena Paul").onFirst().performClick(); rule.waitForIdle(); sees("Items"); shot("invoice")
    }

    @Test fun `an invoice is made on one page, and typing is not lost by accident`() {
        show(); tap("New invoice"); type("Mobile number", "9895011111"); sees("Existing customer")
        menu("Stock"); sees("Leave this page?"); tap("Go back"); sees("Existing customer")
        tap("Technician"); tap("Arjun Das"); tap("Add item"); tap("Work type"); tap("Service"); type("Amount for this item (₹)", "450"); tap("Add"); shot("new-invoice")
        // Turning the tablet, or giving half of the screen to another app, keeps the form.
        turn(720, 800); sees("Existing customer"); turn(420, 800); sees("Existing customer"); turn(1280, 800); sees("Existing customer")
        tap("Save invoice"); assertNotNull(db.invoices.values.find { it.totalPaise == 45_000L }); sees("Services to book")
        tap("New request"); type("Mobile number", "9000000001"); shot("new-request"); menu("Stock"); tap("Leave"); sees("Carbon Filter"); gone("New request"); menu("Home"); sees("New request")
        assertNull(db.customerByPhone("9000000001"))
    }

    @Test @Config(qualifiers = "w800dp-h1280dp-port-xhdpi") fun `held upright, a record covers its list`() {
        show(); shot("home-portrait"); menu("Requests"); shot("requests-portrait"); tap("Ravi Menon"); shot("request-portrait"); sees("Product and problem"); gone("Search customer or problem")
        back(); sees("Search customer or problem"); back(); sees("Services to book"); tap("New invoice"); shot("new-invoice-portrait")
    }

    @Test fun `turning the tablet keeps the open record`() {
        show(); menu("Requests"); tap("Ravi Menon"); turn(760, 800); sees("Product and problem"); gone("Search customer or problem")
        turn(1280, 800); sees("Product and problem"); sees("Search customer or problem")
        turn(760, 800); back(); sees("Search customer or problem")
    }

    @Test @Config(qualifiers = "w960dp-h600dp-land-hdpi") fun `small tablet`() { show(); shot("home-small"); menu("Invoices"); rule.onAllNodesWithText("Beena Paul").onFirst().performClick(); shot("invoice-small"); sees("Items"); sees("Search customer or number") }

    @Test @Config(qualifiers = "+night") fun dark() { show(); shot("home-dark"); menu("Requests"); tap("Ravi Menon"); shot("request-dark") }

    @Test fun `the owner keeps the usual layout`() { show("anu"); rule.onAllNodes(hasText("Services due") and isMenu).assertCountEquals(0); rule.onAllNodes(hasText("More") and isMenu).assertCountEquals(1) }

    @Test @Config(qualifiers = "w900dp-h411dp-land-xhdpi") fun `a phone on its side keeps the phone layout`() { show(); assertEquals(0, rule.onAllNodes(hasText("Services due") and isMenu).fetchSemanticsNodes().size) }

    @Test fun `signing in looks right on a tablet`() {
        rule.setContent { PureFlowTheme { SignInScreen(remember { SnackbarHostState() }, db.users.getValue("meera"), false, {}, {}) {} } }; shot("sign-in")
    }
}
