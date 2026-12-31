package com.pureflow.app

import android.graphics.Bitmap
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.pureflow.app.ui.*
import com.pureflow.core.*
import java.io.File
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The owners' profile-style home page, with a shop in use. Pictures go to app/build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OwnerFrontTest {
    @get:Rule val rule = createComposeRule()
    private val at = nowIso(); private val today = LocalDate.now()
    private var db by mutableStateOf(Db(emptyMap()))
    private fun apply(op: Op) { db = db.with(op.apply(db)) }
    private fun face(): String {
        val b = Bitmap.createBitmap(360, 360, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(b); val p = android.graphics.Paint(1)
        c.drawColor(0xFFB9D8E8.toInt()); p.color = 0xFFF2C9A0.toInt(); c.drawCircle(180f, 144f, 72f, p); p.color = 0xFF00658A.toInt(); c.drawCircle(180f, 360f, 130f, p)
        val o = java.io.ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.JPEG, 90, o); return android.util.Base64.encodeToString(o.toByteArray(), android.util.Base64.NO_WRAP)
    }
    init {
        val pass = PasswordHash("", 1, "")
        db = Db(listOf(
            Folders.users.write(User("anu", "Anu Thomas", Role.OWNER, password = pass)),
            Folders.users.write(User("biju", "Biju", Role.OWNER, password = pass)), Folders.users.write(User("dev", "Dev Admin", Role.OWNER, password = pass, admin = true)),
            Folders.users.write(User("kiran", "Kiran", Role.TECHNICIAN, technicianId = "t1", password = pass)), Folders.users.write(User("arjun", "Arjun Das", Role.TECHNICIAN, technicianId = "t2", password = pass)),
            Folders.users.write(User("meera", "Meera Das", Role.ACCOUNTANT, password = pass)),
            Folders.technicians.write(Technician("t1", "Kiran", "9847000001")), Folders.technicians.write(Technician("t2", "Arjun Das", "9847000002")),
            Folders.brands.write(Brand("b1", "Kent")), Folders.models.write(Model("m1", "b1", "Grand Plus")),
            Folders.workTypes.write(WorkType("w1", "Service")), Folders.workTypes.write(WorkType("w2", "Replacement")),
            Folders.parts.write(Part("p1", "Carbon Filter")), Folders.parts.write(Part("p2", "RO Membrane")), Folders.parts.write(Part("p3", "Sediment Filter")),
            Folders.customers.write(Customer("c1", "Asha Nair", "9847012345", "12 Beach Road, Calicut")), Folders.customers.write(Customer("c2", "Ravi Menon", "9895011111", "Mavoor Road")),
            Folders.customers.write(Customer("c3", "Beena Paul", "9895022222", "Feroke")),
        ).toMap())
        apply(SavePhoto("ph", "anu", at, "anu", face()))
        apply(AdjustStock("a1", "anu", at, "p1", 40)); apply(AdjustStock("a2", "anu", at, "p2", 2)); apply(AdjustStock("a3", "anu", at, "p3", 3))
        apply(SavePurifier("u1", "anu", at, Purifier("u1", "c1", "b1", "m1", "KNT-4471", "Kitchen", "${today.minusYears(1)}", "${today.minusDays(2)}", createdBy = "", createdAt = "")))
        apply(CreateAmc("amc1", "anu", at, "u1", "t1", "${today.minusDays(350)}", "${today.minusDays(350)}", "${today.plusDays(14)}", 3, true, "${today.minusDays(250)}", 350_000, 350_000))
        val sales = listOf(4_200, 6_800, 3_100, 8_450, 5_600, 7_350, 4_850); val c = listOf("c1", "c2", "c3")
        for ((i, r) in sales.withIndex()) apply(CreateInvoice("i$i", "meera", at, c[i % 3], null, null, if (i % 3 == 0) "t2" else "t1", "${today.minusDays(6L - i)}", "${today.plusMonths(6)}", listOf(InvoiceLine("w1", amountPaise = r * 100L)), paidPaise = if (i in listOf(3, 5)) 0 else r * 100L))
        for (i in 0..13) apply(CreateInvoice("o$i", "meera", at, c[i % 3], null, null, if (i % 2 == 0) "t1" else "t2", "${today.minusDays(8L + i)}", "${today.plusMonths(5)}", listOf(InvoiceLine("w1", amountPaise = (2_900 + i * 210) * 100L)), paidPaise = (2_900 + i * 210) * 100L))
        // Two services nobody has booked.
        apply(CreateInvoice("late", "meera", at, null, NewCustomer("Latha Menon", "9847033333", "Beypore"), null, "t1", "${today.minusMonths(7)}", "${today.minusDays(9)}", listOf(InvoiceLine("w1", amountPaise = 90_000)), paidPaise = 90_000))
        apply(CreateInvoice("late2", "meera", at, null, NewCustomer("Joseph Mathew", "9847044444", "Kallai"), null, "t2", "${today.minusMonths(7)}", "${today.minusDays(3)}", listOf(InvoiceLine("w1", amountPaise = 90_000)), paidPaise = 90_000))
        apply(CreateRequest("r1", "meera", at, "c1", null, "b1", "m1", "Water tastes bad", false, "$today", "t1", null, false, "$today", "10:30"))
        apply(CreateRequest("r2", "meera", at, "c2", null, "b1", "m1", "No water flow", true, "$today", "t2", null, false, "$today", "14:00"))
        apply(CreateRequest("r3", "meera", at, "c3", null, "b1", "m1", "Leaking tap", false, "$today", null))
        apply(SaveInquiry("q1", "meera", at, Inquiry("q1", "Fathima", "9847055555", "Feroke", createdBy = "", createdAt = "", interest = "RO purifier"), true))
        apply(SaveInquiry("q2", "meera", at, Inquiry("q2", "Suresh", "9847066666", "Ramanattukara", createdBy = "", createdAt = ""), true))
    }
    private fun session(pending: List<Op> = emptyList(), offline: Boolean = false) =
        Session(SyncState(db, true, pending, emptyList(), offline = offline), db.users.getValue("anu"), false, { _, _ -> }, {}, {}, {}, { _, _, _ -> }, "2.8.7", null, {}, {}, {}, { _, _ -> null }, null, {}, { apply(it) }, {})
    private fun show() = rule.setContent { PureFlowTheme { MainScreen(session(), remember { SnackbarHostState() }, "home") } }
    private fun shot(name: String) {
        rule.waitForIdle(); val file = File("build/screens/owner-$name.png").also { it.parentFile!!.mkdirs() }
        file.outputStream().use { rule.onAllNodes(isRoot()).onLast().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun tap(text: String) {
        val node = rule.onAllNodes(hasText(text) and hasClickAction()).onLast()
        try { node.performScrollTo() } catch (e: AssertionError) { /* already on a page that does not scroll */ }
        node.performClick(); rule.waitForIdle()
    }
    private fun tab(name: String) { rule.onAllNodes(hasText(name) and SemanticsMatcher.expectValue(SemanticsProperties.Role, androidx.compose.ui.semantics.Role.Tab)).onFirst().performClick(); rule.waitForIdle() }
    private val tabs = listOf("Sales", "Team", "Shop", "Today")
    private val scrolls get() = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).onFirst().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue()
    private fun words(): List<String> { rule.waitForIdle(); return rule.onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true).fetchSemanticsNodes().flatMap { n ->
        n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() } }

    @Test fun `every tab fits on one screen and shows what the old page showed`() {
        show()
        for ((name, parts) in listOf(
            "Today" to listOf("Open requests", "1 has no technician", "Open inquiries", "Overdue services", "2 not booked yet", "Low stock", "AMC to renew", "₹15,800", "From 2 invoices", "10:30 AM Asha Nair, 2:00 PM Ravi Menon"),
            "Sales" to listOf("Sales, last 7 days", "Today, from 1 invoice", "To collect", "₹8,450", "₹7,350"),
            "Team" to listOf("Team this week", "4 done", "3 done", "Jobs done this week", "4 jobs"),
            "Shop" to listOf("New request", "New invoice", "Customers", "Staff", "Reports", "RO Membrane 2 left, Sediment Filter 3 left", "About you"),
        )) {
            tab(name); shot(name.lowercase()); for (part in parts) rule.onAllNodesWithText(part).onFirst().assertExists()
            rule.onNodeWithText("4 things need a look").assertExists(); rule.onNodeWithText("Sales today").assertExists(); assertEquals(0f, scrolls, "$name needs scrolling")
        }
        tab("Sales"); rule.onNodeWithContentDescription("${today.minusDays(1).format(java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH))}: ₹7,350").performClick(); rule.onNodeWithText("Yesterday, from 1 invoice").assertExists()
        tab("Today"); rule.onNodeWithContentDescription("Everything is saved").assertExists()
        tap("To collect"); rule.onNodeWithText("Still to collect").assertExists()
    }

    @Test fun `sections fold and the page comes back as it was left`() {
        var visit by mutableStateOf(0); rule.setContent { PureFlowTheme { key(visit) { MainScreen(session(), remember { SnackbarHostState() }, "home") } } }
        fun fold(title: String) { rule.onAllNodes(hasText(title) and SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription)).onFirst().performScrollTo().performClick(); rule.waitForIdle() }
        fold("Your shop today"); rule.onNodeWithText("Nobody to call today").assertDoesNotExist(); fold("Visits today"); rule.onNodeWithText("Water tastes bad", substring = true).assertExists(); shot("visits")
        tab("Shop"); fold("Running low"); rule.onNodeWithText("Sediment Filter").assertExists(); fold("Shortcuts"); rule.onNodeWithText("Customers").assertDoesNotExist()
        visit = 1; rule.waitForIdle(); rule.onNodeWithText("Sediment Filter").assertExists(); rule.onNodeWithText("Customers").assertDoesNotExist()
    }

    @Test fun `what needs a look is opened or closed, and comes back when something is new`() {
        var visit by mutableStateOf(0)
        rule.setContent { PureFlowTheme { androidx.compose.runtime.CompositionLocalProvider(LocalInlineDialogs provides true) { key(visit) { MainScreen(session(), remember { SnackbarHostState() }, "home") } } } }
        fun press(label: String) { rule.onNodeWithContentDescription(label).performClick(); rule.waitForIdle() }
        fun sees(text: String) { rule.waitForIdle(); rule.onAllNodesWithText(text).onFirst().assertExists() }
        tap("4 things need a look"); sees("RO Membrane 2 left, Sediment Filter 3 left"); sees("Latha Menon, Joseph Mathew"); shot("look")
        press("Close Low stock"); shot("look-closed"); tap("Done"); sees("3 things need a look"); sees("Parts running out"); shot("look-after")
        visit = 1; sees("3 things need a look")
        // One more of the same part gone is nothing new. Running out is, and so is another part.
        apply(AdjustStock("b1", "anu", at, "p2", -1)); sees("3 things need a look")
        apply(AdjustStock("b2", "anu", at, "p2", -1)); sees("4 things need a look")
        tap("4 things need a look"); press("Close Low stock"); tap("Done"); sees("3 things need a look")
        apply(AdjustStock("b3", "anu", at, "p1", -38)); sees("4 things need a look")
        // A part that was filled up and runs low again counts again.
        tap("4 things need a look"); press("Close Low stock"); tap("Done")
        apply(AdjustStock("b4", "anu", at, "p1", 30)); sees("3 things need a look"); apply(AdjustStock("b5", "anu", at, "p1", -30)); sees("4 things need a look")
        tap("4 things need a look"); for (t in listOf("Low stock", "Open requests", "Overdue services", "AMC to renew")) press("Close $t"); sees("Nothing new to look at."); tap("Done"); shot("look-none")
        tap("Nothing new to look at"); press("Show again Low stock"); tap("Low stock: parts running out"); rule.onNodeWithText("Needs a look").assertDoesNotExist(); rule.onNodeWithText("Your shop today").assertDoesNotExist()
    }

    @Test fun `the list as the phone shows it`() { show(); tap("4 things need a look"); shot("look-dialog") }

    @Test fun `the page is the same whoever the admin owner is`() {
        val seen = mutableListOf<List<String>>(); show()
        fun read() = tabs.flatMap { tab(it); words() }
        apply(SetAdminOwner("a1", "dev", at, "anu")); seen += read(); apply(SetAdminOwner("a2", "dev", at, "biju")); seen += read()
        assertEquals(seen[0], seen[1]); assertTrue(seen[0].none { "admin" in it.lowercase() || "Dev" in it || "Biju" in it }, "${seen[0]}")
    }

    @Test fun `a new shop starts with what is missing`() {
        db = Db(listOf(Folders.users.write(db.users.getValue("anu"))).toMap()); show(); shot("new-shop")
        rule.onNodeWithText("Get your shop ready").assertExists(); rule.onNodeWithText("Nothing is waiting").assertExists(); rule.onNodeWithText("Everything is paid").assertExists()
        tab("Sales"); rule.onNodeWithText("No sales in the last 7 days.").assertExists(); tab("Team"); shot("new-shop-team"); rule.onNodeWithText("Add your accountant", substring = true).assertExists(); tab("Shop"); rule.onNodeWithText("Running low").assertDoesNotExist()
    }

    @Test fun `offline shows in the header`() { rule.setContent { PureFlowTheme { MainScreen(session(offline = true), remember { SnackbarHostState() }, "home") } }; rule.onNodeWithContentDescription("Not connected").assertExists(); shot("offline") }

    @Test @Config(qualifiers = "+night") fun dark() { show(); shot("dark"); tab("Team"); shot("dark-team") }

    @Test @Config(qualifiers = "w320dp-h1100dp-xhdpi", fontScale = 1.3f) fun `small phone with large text`() { show(); for (t in tabs) { tab(t); shot("small-${t.lowercase()}") } }
}
