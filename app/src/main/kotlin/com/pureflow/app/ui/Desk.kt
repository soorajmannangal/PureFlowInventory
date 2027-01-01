package com.pureflow.app.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role as Kind
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.pureflow.app.R
import com.pureflow.core.*
import java.time.LocalDate
import java.time.LocalTime

/**
 * The accountant's layout on a tablet, which takes the place of the office computer: a menu at the side, and a
 * list next to the record that is open. Every other role keeps the phone layout on any screen.
 */
class Desk(
    /** A list and a record fit next to each other. */
    val split: Boolean,
    /** The menu has room for full names next to its icons. */
    val names: Boolean,
)

/** Null on phones, and for everyone but accountants. */
val LocalDesk = compositionLocalOf<Desk?> { null }

/** The record that is open beside the list, so that the list can mark it. */
val LocalPicked = compositionLocalOf<String?> { null }

/** True for the first record beside a list, where there is nothing to go back to. */
val LocalNoBack = compositionLocalOf { false }

/** Judged by the room the app has now, so it follows turning the tablet and sharing its screen. A phone on its side is too low. */
@Composable
fun deskFor(user: User): Desk? {
    val size = LocalWindowInfo.current.containerSize
    val (w, h) = with(LocalDensity.current) { size.width.toDp() to size.height.toDp() }
    return remember(user.role, w, h) { if (user.role == Role.ACCOUNTANT && w >= 600.dp && h >= 480.dp) Desk(w >= 900.dp, w >= 1100.dp) else null }
}

enum class Area(val route: String, val label: String, @DrawableRes val icon: Int, val choose: String = "") {
    HOME("home", "Home", R.drawable.ic_home),
    REQUESTS("requests", "Requests", R.drawable.ic_build, "Choose a request to see it here"),
    INQUIRIES("inquiries", "Inquiries", R.drawable.ic_storefront, "Choose an inquiry to see it here"),
    PLAN("plan", "Day plan", R.drawable.ic_calendar_month, "Choose a visit to see it here"),
    DUE("due", "Services due", R.drawable.ic_event_repeat, "Choose a service to see the last invoice here"),
    CUSTOMERS("customers", "Customers", R.drawable.ic_groups, "Choose a customer to see them here"),
    INVOICES("invoices", "Invoices", R.drawable.ic_receipt_long, "Choose an invoice to see it here"),
    PAYMENTS("payments", "Payments", R.drawable.ic_currency_rupee, "Choose a payment to see its invoice here"),
    AMCS("amcs", "AMC", R.drawable.ic_verified_user, "Choose a contract to see its purifier here"),
    STOCK("stock", "Stock", R.drawable.ic_inventory_2, "Choose a part to see it here"),
    MESSAGES("messages", "Messages", R.drawable.ic_chat, "Choose someone to write to"),
    MORE("more", "More", R.drawable.ic_grid_view, "Choose something from the list"),
}

fun inMenu(route: String?) = Area.entries.any { it.route == route }
/** Pages with unsaved typing. They get the whole width, and the menu asks before it leaves them. */
fun isForm(route: String?) = route != null && ("/new" in route || "/edit" in route || route.endsWith("/id"))

/** Where a record opens when it is tapped outside its own list, such as on the home page. */
fun areaOf(route: String): Area = when (route.substringBefore('/')) {
    "request" -> Area.REQUESTS
    "invoice" -> Area.INVOICES
    "customer", "purifier" -> Area.CUSTOMERS
    "inquiry" -> Area.INQUIRIES
    "part", "movements" -> Area.STOCK
    "chat" -> Area.MESSAGES
    else -> Area.MORE
}

private val MenuBrush = Brush.verticalGradient(listOf(Color(0xFF003B57), Color(0xFF005273)))
val MenuTop = Color(0xFF003B57)

/** Centred, and never so wide that lines get hard to follow. */
fun Modifier.atMost(width: Dp) = fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = width).fillMaxWidth()

/** Two halves of a form, next to each other where there is room. */
@Composable
fun Sides(first: @Composable ColumnScope.() -> Unit, second: @Composable ColumnScope.() -> Unit) {
    val gap = Arrangement.spacedBy(12.dp)
    if (LocalDesk.current?.split == true) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f), gap, content = first); Column(Modifier.weight(1f), gap, content = second)
    } else { Column(verticalArrangement = gap, content = first); Column(verticalArrangement = gap, content = second) }
}

@Composable
fun SideMenu(s: Session, desk: Desk, route: String?, bottom: Dp, go: (String) -> Unit) = Column(
    Modifier.width(if (desk.names) 216.dp else 92.dp).fillMaxHeight().background(MenuBrush).statusBarsPadding().padding(bottom = bottom).padding(horizontal = if (desk.names) 12.dp else 6.dp),
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), Arrangement.spacedBy(10.dp, if (desk.names) Alignment.Start else Alignment.CenterHorizontally), Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(Color.White.copy(alpha = 0.16f)), Alignment.Center) { Ic(R.drawable.ic_water_drop, 22.dp, OnHeader) }
        if (desk.names) PlainText("PureFlow", color = OnHeader, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
    }
    val unread = if (s.helper == null) remember(s.db, s.user) { s.db.unreadMessages(s.user.username).size } else 0
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(2.dp)) {
        for (x in Area.entries) {
            if (x == Area.MESSAGES && s.helper != null) continue
            MenuItem(x, x.route == route, desk.names, if (x == Area.MESSAGES) unread else 0) { go(x.route) }
        }
    }
    HorizontalDivider(color = Color.White.copy(alpha = 0.14f))
    val photo = s.db.profile(s.user.username).photo
    val (icon, state) = syncState(s)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp).clip(RoundedCornerShape(14.dp)).clickable(onClickLabel = "Open your profile") { go("profile/${s.user.username}") }.padding(8.dp),
        Arrangement.spacedBy(10.dp, if (desk.names) Alignment.Start else Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) {
        Box {
            Avatar(s.user.name, 40.dp, photo)
            if (!desk.names) Box(Modifier.align(Alignment.BottomEnd).size(18.dp).clip(CircleShape).background(MenuTop), Alignment.Center) { Ic(icon, 12.dp, OnHeader, state) }
        }
        if (desk.names) Column {
            PlainText(s.user.name, color = OnHeader, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Ic(icon, 14.dp, OnHeaderSoft); Text(state, color = OnHeaderSoft, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun MenuItem(x: Area, selected: Boolean, names: Boolean, count: Int, onClick: () -> Unit) {
    val color = if (selected) OnHeader else OnHeaderSoft
    val row = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (selected) Color.White.copy(alpha = 0.18f) else Color.Transparent)
        .selectable(selected, role = Kind.Tab, onClick = onClick)
    val weight = if (selected) FontWeight.SemiBold else FontWeight.Medium
    if (names) Row(row.height(48.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Ic(x.icon, 22.dp, color)
        Text(x.label, Modifier.weight(1f), color, fontWeight = weight, maxLines = 1, style = MaterialTheme.typography.bodyLarge)
        UnreadBadge(count)
    } else Column(row.heightIn(min = 54.dp).padding(vertical = 7.dp), Arrangement.spacedBy(3.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        BadgedBox({ UnreadBadge(count) }) { Ic(x.icon, 22.dp, color) }
        Text(x.label, color = color, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
    }
}

/** A record that should open in its section as soon as that section shows. */
class Opening { var route by mutableStateOf<String?>(null) }

private const val NOTHING = "nothing"

/**
 * A list, and the record picked from it. Where only one of them fits, the record covers the list. [go] leads out of
 * the section, [leave] back to the page before it, and [pages] are the records that can open here.
 */
@Composable
fun AreaPanes(
    section: Area, opening: Opening, go: (String) -> Unit, leave: () -> Unit, list: @Composable ((String) -> Unit) -> Unit,
    pages: NavGraphBuilder.(NavHostController, (String) -> Unit) -> Unit,
) {
    val split = LocalDesk.current?.split == true
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val open = entry?.destination?.route.let { it != null && it != NOTHING }
    val first = open && nav.previousBackStackEntry?.destination?.route == NOTHING
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    fun leadsOut(to: String) = isForm(to) || inMenu(to) || to == "technicians"
    val pick: (String) -> Unit = { to -> if (leadsOut(to)) go(to) else { picked = to; nav.navigate(to) { popUpTo(NOTHING); launchSingleTop = true } } }
    val onward: (String) -> Unit = { to -> if (leadsOut(to)) go(to) else nav.navigate(to) { launchSingleTop = true } }
    LaunchedEffect(opening.route) { opening.route?.let { if (areaOf(it) == section) { opening.route = null; pick(it) } } }
    val lists = rememberSaveableStateHolder()
    val showList = @Composable { lists.SaveableStateProvider("list") { CompositionLocalProvider(LocalPicked provides picked.takeIf { split && open }) { list(pick) } } }
    Row(Modifier.fillMaxSize()) {
        if (split) { Box(Modifier.width(if (LocalDesk.current?.names == true) 400.dp else 344.dp).fillMaxHeight()) { showList() }; VerticalDivider() }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            CompositionLocalProvider(LocalNoBack provides (split && first)) {
                NavHost(nav, NOTHING, Modifier.fillMaxSize(), enterTransition = { fadeIn(tween(150)) }, exitTransition = { fadeOut(tween(100)) }) {
                    composable(NOTHING) { if (split) Nothing(section) }
                    pages(nav, onward)
                }
            }
            if (!split && !open) Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { showList() }
            // Beside its list, a record is not a step of its own.
            BackHandler(split && first, leave)
        }
    }
}

@Composable
private fun Nothing(section: Area) = Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
    IconTile(section.icon, Tone.WATER, 72.dp)
    Hint(section.choose)
}

/** The accountant's day at a glance. Every figure and line opens what it stands for. */
@Composable
fun DeskHome(s: Session, go: (String) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val three = maxWidth >= 940.dp
    val today = LocalDate.now()
    val open = remember(s.db) { s.db.openRequests() }
    val toAssign = open.filter { it.technicianId == null }
    val calls = remember(s.db, today) { s.db.inquiriesToCall(today) }
    val due = remember(s.db, today) { s.db.servicesOverdue(today) + s.db.servicesDue(today, today.plusDays(7)) }
    val plan = remember(s.db, today) { s.db.plan(today) }
    val unpaid = remember(s.db) { s.db.unpaid() }
    val low = remember(s.db) { s.db.lowStock() }
    @Composable
    fun more(all: Int) { if (all > SHOWN) Hint("${all - SHOWN} more") }
    val visits = @Composable {
        Panel("Visits today", action = "Day plan", onAction = { go("plan") }) {
            if (plan.isEmpty()) Hint("No visits planned for today.")
            for (j in plan.take(SHOWN)) RequestItem(s, j.request, calls = false) { go("request/${j.request.id}") }
            more(plan.size)
        }
    }
    val assign = @Composable {
        Panel("Needs a technician", action = "Requests", onAction = { go("requests") }) {
            if (toAssign.isEmpty()) Hint(if (open.isEmpty()) "No open requests." else "All ${open.size} open requests have a technician.")
            for (r in toAssign.take(SHOWN)) RequestItem(s, r) { go("request/${r.id}") }
            more(toAssign.size)
        }
    }
    val callBack = @Composable {
        Panel("Call back today", action = "Inquiries", onAction = { go("inquiries") }) {
            if (calls.isEmpty()) Hint("Nobody to call back today.")
            for (q in calls.take(SHOWN)) InquiryItem(s, q) { go("inquiry/${q.id}") }
            more(calls.size)
        }
    }
    val services = @Composable {
        Panel("Services to book", action = "See all", onAction = { go("due") }) {
            if (due.isEmpty()) Hint("Nothing overdue or due this week.")
            for (d in due.take(SHOWN)) DueItem(s, d) { go("invoice/${d.invoice.id}") }
            more(due.size)
        }
    }
    val collect = @Composable {
        Panel("To collect", action = "Payments", onAction = { go("payments") }) {
            if (unpaid.isEmpty()) Hint("Everything is paid.")
            for (i in unpaid.take(SHOWN)) {
                val name = s.db.customers[i.customerId]?.name ?: "Unknown customer"
                Item(name, "${i.label}, ${ago(i.date)}", leading = { Avatar(name) }, end = { Text(rupees(s.db.duePaise(i)), style = MaterialTheme.typography.titleSmall) }) { go("invoice/${i.id}") }
            }
            more(unpaid.size)
        }
    }
    val stock = @Composable {
        Panel("Running low", action = "Stock", onAction = { go("stock") }) {
            if (low.isEmpty()) Hint("Enough of every part.")
            for (p in low.take(SHOWN)) Item(p.name, p.details, leading = { IconTile(R.drawable.ic_inventory_2, Tone.QUIET) }, end = { StockChip(s.db.stock(p.id), p) }) { go("part/${p.id}") }
            more(low.size)
        }
    }
    val first = @Composable { NewMessages(s, go); callBack() }
    val last = @Composable { stock(); ProfilePrompt(s, go) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(16.dp)) {
        FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column {
                val greeting = when (LocalTime.now().hour) { in 4..11 -> "Good morning"; in 12..16 -> "Good afternoon"; else -> "Good evening" }
                Text("$greeting, ${s.user.name.substringBefore(' ')}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Hint(longDate(today))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton({ go("inquiry/new") }, Modifier.height(48.dp)) { Text("New inquiry") }
                FilledTonalButton({ go("request/new") }, Modifier.height(48.dp)) { Text("New request") }
                Button({ go("invoice/new") }, Modifier.height(48.dp)) { Text("New invoice") }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val m = Modifier.weight(1f)
            Stat("${plan.size}", "Visits today", R.drawable.ic_calendar_month, Tone.WATER, m) { go("plan") }
            Stat("${toAssign.size}", "To assign", R.drawable.ic_build, if (toAssign.isEmpty()) Tone.QUIET else Tone.WARN, m) { go("requests") }
            Stat("${calls.size}", "Calls to make", R.drawable.ic_call, if (calls.isEmpty()) Tone.QUIET else Tone.VIOLET, m) { go("inquiries") }
            Stat("${due.size}", "Services to book", R.drawable.ic_event_repeat, if (due.isEmpty()) Tone.QUIET else Tone.WARN, m) { go("due") }
            Stat(rupees(unpaid.sumOf(s.db::duePaise)), "To collect", R.drawable.ic_currency_rupee, Tone.GOOD, m) { go("payments") }
        }
        UpdateCard(s)
        SyncBanner(s)
        GettingStarted(s, go)
        val columns = if (three) listOf(listOf(visits, services), listOf(assign, collect), listOf(first, last)) else listOf(listOf(visits, assign, collect), listOf(first, services, last))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (c in columns) Column(Modifier.weight(1f), Arrangement.spacedBy(12.dp)) { for (panel in c) panel() }
        }
    }
}

private const val SHOWN = 4
