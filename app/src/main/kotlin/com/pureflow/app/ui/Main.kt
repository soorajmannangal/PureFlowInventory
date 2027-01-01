package com.pureflow.app.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.*
import com.pureflow.app.R
import com.pureflow.core.ReportKind
import com.pureflow.core.User

private enum class Tab(val route: String, val label: String, @DrawableRes val icon: Int) {
    HOME("home", "Home", R.drawable.ic_home), REQUESTS("requests", "Requests", R.drawable.ic_build),
    INVOICES("invoices", "Invoices", R.drawable.ic_receipt_long), STOCK("stock", "Stock", R.drawable.ic_inventory_2),
    USERS("users", "Users", R.drawable.ic_groups), ACTIVITY("activity", "Activity", R.drawable.ic_history),
    MORE("more", "More", R.drawable.ic_grid_view),
}

private fun tabsFor(user: User) =
    if (user.admin) listOf(Tab.HOME, Tab.USERS, Tab.ACTIVITY, Tab.MORE) else listOf(Tab.HOME, Tab.REQUESTS, Tab.INVOICES, Tab.STOCK, Tab.MORE)

@Composable
fun MainScreen(s: Session, snackbar: SnackbarHostState, start: String = Tab.HOME.route, openPage: String? = null, onPageOpened: () -> Unit = {}) {
    // The engineering admin can work as anyone else. Their own pages wait underneath, and come back as they were.
    var workingAs by rememberSaveable { mutableStateOf<String?>(null) }
    val other = s.db.users[workingAs]?.takeIf { s.user.admin && it.active && !it.admin }
    val frames = rememberSaveableStateHolder()
    val stop = { workingAs?.let(frames::removeState); workingAs = null }
    LaunchedEffect(openPage, other == null) { if (openPage != null || other == null) stop() }
    if (other == null) frames.SaveableStateProvider("") {
        Pages(s, snackbar, start, openPage, onPageOpened, { key -> s.user.admin && s.db.users[key]?.active == true && key != s.user.username && true.also { workingAs = key } })
    } else frames.SaveableStateProvider(other.username) { Pages(s.workingAs(other), snackbar, Tab.HOME.route, null, {}, { false }, stop) }
}

/** [workAs] returns false when that person's home page can only be looked at. */
@Composable
private fun Pages(s: Session, snackbar: SnackbarHostState, start: String, openPage: String?, onPageOpened: () -> Unit, workAs: (String) -> Boolean, stop: (() -> Unit)? = null) {
    BackHandler(stop != null) { stop?.invoke() }
    val nav = rememberNavController()
    val tabs = tabsFor(s.user)
    val route = nav.currentBackStackEntryAsState().value?.destination?.route
    val openTab: (String) -> Unit = {
        nav.navigate(it) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true; restoreState = true
        }
    }
    val desk = deskFor(s.user)
    val opening = remember { Opening() }
    var leavingFor by remember { mutableStateOf<String?>(null) }
    val go: (String) -> Unit = { to ->
        if (to.startsWith("view-home/") && workAs(to.substringAfter('/'))) Unit
        else if (tabs.any { it.route == to } || desk != null && inMenu(to)) openTab(to)
        else if (desk == null || isForm(to) || to == "technicians") nav.navigate(to) { launchSingleTop = true }
        else { opening.route = to; areaOf(to).route.let { if (nav.currentDestination?.route != it) openTab(it) } }
    }
    val back: () -> Unit = { nav.popBackStack() }
    LaunchedEffect(openPage) { if (openPage != null) { if (desk != null) go(openPage) else nav.navigate(openPage) { launchSingleTop = true }; onPageOpened() } }
    CompositionLocalProvider(LocalDesk provides desk) {
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            val hasTabs = desk == null && tabs.any { it.route == route }
            Column {
            if (stop != null) Surface(color = Tone.WARN.soft(), contentColor = Tone.WARN.strong()) {
                Row((if (hasTabs) Modifier else Modifier.navigationBarsPadding()).fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Working as ${s.user.name}", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    TextButton(stop, colors = ButtonDefaults.textButtonColors(contentColor = Tone.WARN.strong())) { Text("Stop") }
                }
            }
            if (hasTabs) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest) {
                for (tab in tabs) NavigationBarItem(
                    selected = route == tab.route,
                    onClick = { openTab(tab.route) },
                    icon = { Ic(tab.icon) },
                    label = { Text(tab.label) },
                )
            }
            }
        },
        contentWindowInsets = WindowInsets.navigationBars,
    ) { padding ->
        // One frame for phone and tablet, so a half-filled form survives when the window changes size.
        Row(if (desk == null) Modifier else Modifier.background(MenuTop)) {
            if (desk != null) {
                val shown = if (inMenu(route)) route else nav.previousBackStackEntry?.destination?.route?.takeIf { isForm(route) && inMenu(it) } ?: Area.MORE.route
                SideMenu(s, desk, shown, padding.calculateBottomPadding()) { to -> if (isForm(route)) leavingFor = to else go(to) }
            }
            val page = if (desk == null) Modifier else Modifier.statusBarsPadding().clip(RoundedCornerShape(topStart = 24.dp)).background(MaterialTheme.colorScheme.background)
            NavHost(nav, start, Modifier.weight(1f).then(page).padding(padding).consumeWindowInsets(padding)) {
                pages(s, nav, go, back, { back.takeIf { _ -> if (desk != null) !inMenu(it) else tabs.none { tab -> tab.route == it } } }) { route, list ->
                    val section = Area.entries.firstOrNull { it.route == route }
                    if (desk == null || section == null) list(go)
                    else AreaPanes(section, opening, go, back, list) { inner, onward -> pages(s, inner, onward, { inner.popBackStack() }, { null }) { _, other -> other(onward) } }
                }
            }
        }
    }
    leavingFor?.let { to ->
        ConfirmDialog("Leave this page?", "What you typed here is not saved yet.", "Leave", { leavingFor = null }) {
            leavingFor = null
            while (isForm(nav.currentDestination?.route) && nav.popBackStack()) Unit
            go(to)
        }
    }
    }
}

/** Every page. [backOn] gives pages of the menu their back arrow, or none. [section] frames the lists that can have a record beside them. */
private fun NavGraphBuilder.pages(
    s: Session, nav: NavHostController, go: (String) -> Unit, back: () -> Unit, backOn: (String) -> (() -> Unit)?,
    section: @Composable (String, @Composable ((String) -> Unit) -> Unit) -> Unit,
) {
    composable("home") { HomeScreen(s, go) }
    composable("due") { section("due") { open -> DueScreen(s, open, backOn("due")) } }
    composable("requests") { section("requests") { open -> RequestsScreen(s, open, backOn("requests")) } }
    composable("request/new?customer={customer}&purifier={purifier}") { NewRequestScreen(s, it.arguments?.getString("customer"), it.arguments?.getString("purifier"), back) }
    composable("purifier/{id}") { PurifierScreen(s, it.arguments!!.getString("id")!!, go, back) }
    composable("amcs") { section("amcs") { open -> AmcsScreen(s, open, backOn("amcs")) } }
    composable("amc/new?purifier={purifier}") { NewAmcScreen(s, it.arguments?.getString("purifier"), go, back) }
    composable("payments") { section("payments") { open -> PaymentsScreen(s, open, backOn("payments")) } }
    composable("plan") { section("plan") { open -> PlanScreen(s, open, backOn("plan")) } }
    composable("shop") { ShopScreen(s, back) }
    composable("owner-home") { OwnerHomeScreen(s, go, back) }
    composable("request/{id}") { RequestScreen(s, it.arguments!!.getString("id")!!, go, back) }
    composable("invoices") { section("invoices") { open -> InvoicesScreen(s, open, backOn("invoices")) } }
    composable("invoice/new?request={request}&inquiry={inquiry}") {
        NewInvoiceScreen(s, it.arguments?.getString("request"), it.arguments?.getString("inquiry"), back)
    }
    composable("invoice/{id}") { InvoiceScreen(s, it.arguments!!.getString("id")!!, go, back) }
    composable("inquiries") { section("inquiries") { open -> InquiriesScreen(s, open, backOn("inquiries")) } }
    composable("inquiry/new") { InquiryFormScreen(s, null, back) }
    composable("inquiry/{id}") { InquiryScreen(s, it.arguments!!.getString("id")!!, go, back) }
    composable("inquiry/{id}/edit") { InquiryFormScreen(s, it.arguments!!.getString("id"), back) }
    composable("stock") { section("stock") { open -> StockScreen(s, open, backOn("stock")) } }
    composable("part/{id}") { PartScreen(s, it.arguments!!.getString("id")!!, back) }
    composable("movements") { MovementsScreen(s, back) }
    composable("more") { section("more") { open -> MoreScreen(s, open) } }
    composable("customers") { section("customers") { open -> CustomersScreen(s, open, backOn("customers")) } }
    composable("customer/{id}") { CustomerScreen(s, it.arguments!!.getString("id")!!, go, back) }
    composable("technicians") { TechniciansScreen(s, go, back) }
    composable("technician/{id}") { TechnicianScreen(s, it.arguments!!.getString("id")!!, go, back) }
    composable("messages") { section("messages") { open -> MessagesScreen(s, open, backOn("messages")) } }
    composable("chat/{username}") { ChatScreen(s, it.arguments!!.getString("username")!!, back) }
    composable("team") { TeamScreen(s, go, back) }
    composable("team/{key}") { TeamMemberScreen(s, it.arguments!!.getString("key")!!, go, back) }
    composable("view-home/{key}") { ViewHomeScreen(s, it.arguments!!.getString("key")!!, go, back) }
    composable("reports") { ReportsScreen(s, go, back) }
    composable("report/{kind}") { ReportScreen(s, ReportKind.valueOf(it.arguments!!.getString("kind")!!), back) }
    composable("lists/{kind}") { ListScreen(s, ListKind.valueOf(it.arguments!!.getString("kind")!!), back) }
    composable("users") { UsersScreen(s, go, backOn("users")) }
    composable("activity") { ActivityScreen(s, backOn("activity")) }
    composable("phones") { PhonesScreen(s, back) }
    composable("volume") { VolumeScreen(s, back) }
    composable("storage") { StorageScreen(s, back) }
    composable("user/new?role={role}&technician={technician}") { entry ->
        UserFormScreen(s, null, entry.arguments?.getString("role"), entry.arguments?.getString("technician"), back) { username ->
            nav.navigate("setup-code/$username") { popUpTo("user/new?role={role}&technician={technician}") { inclusive = true } }
        }
    }
    composable("user/{username}") { UserScreen(s, it.arguments!!.getString("username")!!, go, back) }
    composable("user/{username}/edit") { UserFormScreen(s, it.arguments!!.getString("username"), null, null, back) { back() } }
    composable("profile/{username}") { ProfileScreen(s, it.arguments!!.getString("username")!!, go, back) }
    composable("profile/{username}/edit") { ProfileFormScreen(s, it.arguments!!.getString("username")!!, back) }
    composable("profile/{username}/id") { IdCardFormScreen(s, it.arguments!!.getString("username")!!, back) }
    composable("profile/{username}/id/open") { IdCardScreen(s, it.arguments!!.getString("username")!!, back) }
    composable("setup-code/{username}") { SetupCodeScreen(s, it.arguments!!.getString("username")!!, back) }
    composable("password") { ChangePasswordScreen(s, back) }
}

/** Anything about syncing the user should know. Shows nothing when all is well. */
@Composable
fun SyncBanner(s: Session) {
    val state = s.sync
    @Composable
    fun notice(text: String, bad: Boolean, action: String? = null, icon: Int = if (bad) R.drawable.ic_warning else R.drawable.ic_cloud_off, onAction: () -> Unit = {}) {
        val tone = if (bad) Tone.BAD else Tone.WARN
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = tone.soft(), contentColor = tone.strong()) {
            Row(Modifier.padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Ic(icon, 20.dp)
                Text(text, Modifier.weight(1f).padding(vertical = 12.dp), style = MaterialTheme.typography.bodyMedium)
                if (action != null) TextButton(onAction, colors = ButtonDefaults.textButtonColors(contentColor = tone.strong())) { Text(action) }
            }
        }
    }
    val waiting = state.pending.size.let { if (it == 0) "" else if (it == 1) " 1 save is waiting to sync." else " $it saves are waiting to sync." }
    when {
        state.accessProblem != null -> notice(state.accessProblem!! + "." + waiting, true, "Retry", onAction = s.refresh)
        state.offline -> notice("Offline. You are seeing the last synced data.$waiting", false, "Retry", onAction = s.refresh)
        waiting.isNotEmpty() && !state.syncing -> notice(waiting.trim(), false, "Sync now", onAction = s.refresh)
    }
    for (r in state.rejected) notice("Not saved: ${r.op.summary} (${time(r.op.at)}). ${r.reason}.", true, "OK") { s.dismiss(r.op.id) }
    if (s.db.unreadable.isNotEmpty()) {
        notice("${s.db.unreadable.size} damaged file(s) were skipped, so stock and totals may be wrong. Tell the owner.", true)
    }
}

@Composable
fun UpdateCard(s: Session) {
    if (s.update != null) Panel { UpdateSteps(s) }
}

/** The offer, the download and what went wrong, all in one place. */
@Composable
fun UpdateSteps(s: Session) {
    val u = s.update ?: return
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Item("PureFlow ${u.release.versionName} is ready", u.release.notes, leading = { IconTile(R.drawable.ic_system_update, Tone.GOOD) })
        val percent = u.percent
        if (percent == null) {
            Hint("The app closes while it updates. Open it again afterwards.")
            Button(s.installUpdate, Modifier.fillMaxWidth()) { Text("Update") }
            s.updateNote?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } else {
            Text(if (percent < 100) "Downloading, $percent%" else "Installing")
            LinearProgressIndicator({ percent / 100f }, Modifier.fillMaxWidth())
        }
    }
}
