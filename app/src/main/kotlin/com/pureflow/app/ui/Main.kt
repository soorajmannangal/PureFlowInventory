package com.pureflow.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.*
import com.pureflow.core.*
import java.time.LocalDate

private enum class Tab(val route: String, val label: String) { HOME("home", "Home"), REQUESTS("requests", "Requests"), INVOICES("invoices", "Invoices"), STOCK("stock", "Stock"), MORE("more", "More") }

@Composable
fun MainScreen(s: Session, snackbar: SnackbarHostState, start: String = Tab.HOME.route) {
    val nav = rememberNavController()
    val route = nav.currentBackStackEntryAsState().value?.destination?.route
    val go: (String) -> Unit = { nav.navigate(it) { launchSingleTop = true } }
    val back: () -> Unit = { nav.popBackStack() }
    val tabs = Tab.entries.map { it.route }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (route in tabs) NavigationBar {
                for (tab in Tab.entries) NavigationBarItem(
                    selected = route == tab.route,
                    onClick = {
                        nav.navigate(tab.route) {
                            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true; restoreState = true
                        }
                    },
                    icon = {
                        Icon(when (tab) {
                            Tab.HOME -> Icons.Default.Home
                            Tab.REQUESTS -> Icons.Default.Build
                            Tab.INVOICES -> Icons.AutoMirrored.Filled.List
                            Tab.STOCK -> Icons.Default.ShoppingCart
                            Tab.MORE -> Icons.Default.Menu
                        }, null)
                    },
                    label = { Text(tab.label) },
                )
            }
        },
        contentWindowInsets = WindowInsets.navigationBars,
    ) { padding ->
        NavHost(nav, start, Modifier.padding(padding).consumeWindowInsets(padding)) {
            composable("home") { HomeScreen(s, go) }
            composable("requests") { RequestsScreen(s, go) }
            composable("request/new") { NewRequestScreen(s, back) }
            composable("request/{id}") { RequestScreen(s, it.arguments!!.getString("id")!!, go, back) }
            composable("invoices") { InvoicesScreen(s, go) }
            composable("invoice/new?request={request}") { NewInvoiceScreen(s, it.arguments?.getString("request"), back) }
            composable("invoice/{id}") { InvoiceScreen(s, it.arguments!!.getString("id")!!, go, back) }
            composable("stock") { StockScreen(s, go) }
            composable("part/{id}") { PartScreen(s, it.arguments!!.getString("id")!!, back) }
            composable("more") { MoreScreen(s, go) }
            composable("customers") { CustomersScreen(s, go, back) }
            composable("customer/{id}") { CustomerScreen(s, it.arguments!!.getString("id")!!, go, back) }
            composable("movements") { MovementsScreen(s, back) }
            composable("lists/{kind}") { ListScreen(s, ListKind.valueOf(it.arguments!!.getString("kind")!!), back) }
            composable("setup-code") { SetupCodeScreen(s, back) }
            composable("password") { ChangePasswordScreen(s, back) }
        }
    }
}

/** Anything about syncing the user should know. Shows nothing when all is well. */
@Composable
fun SyncBanner(s: Session) {
    val state = s.sync
    @Composable
    fun notice(text: String, bad: Boolean, action: String? = null, onAction: () -> Unit = {}) = Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(if (bad) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f).padding(vertical = 8.dp))
            if (action != null) TextButton(onAction) { Text(action) }
        }
    }
    val waiting = state.pending.size.let { if (it == 0) "" else if (it == 1) " 1 save is waiting to sync." else " $it saves are waiting to sync." }
    when {
        state.accessProblem != null -> notice(state.accessProblem!! + "." + waiting, true, "Retry", s.refresh)
        state.offline -> notice("Offline. You are seeing the last synced data.$waiting", false, "Retry", s.refresh)
        waiting.isNotEmpty() && !state.syncing -> notice(waiting.trim(), false, "Sync now", s.refresh)
    }
    for (r in state.rejected) notice("Not saved: ${r.op.summary} (${time(r.op.at)}). ${r.reason}.", true, "OK") { s.dismiss(r.op.id) }
    if (s.db.unreadable.isNotEmpty()) {
        notice("${s.db.unreadable.size} damaged file(s) in the data repository were skipped, so stock and totals may be wrong. Tell the owner.", true)
    }
}

@Composable
fun UpdateCard(s: Session) {
    val u = s.update ?: return
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Heading("PureFlow ${u.release.versionName} is ready")
            if (u.release.notes.isNotBlank()) Text(u.release.notes)
            val percent = u.percent
            if (percent == null) {
                Text("The app closes while it updates. Open it again afterwards.")
                Button(s.installUpdate) { Text("Update") }
            } else {
                Text(if (percent < 100) "Downloading, $percent%" else "Installing")
                LinearProgressIndicator({ percent / 100f }, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
fun HomeScreen(s: Session, go: (String) -> Unit) {
    val today = LocalDate.now()
    var from by rememberSaveable { mutableStateOf(today) }
    var to by rememberSaveable { mutableStateOf(today.plusDays(14)) }
    val due = remember(s.db, s.user, from, to) { s.db.servicesDue(from, to).filter { s.user.canSee(it) } }
    val open = remember(s.db, s.user) { s.db.requests.values.count { it.status == RequestStatus.PLACED && s.user.canSee(it) } }
    val low = remember(s.db) { s.db.lowStock().size }
    Page("Hello, ${s.user.name}") { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            item {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    UpdateCard(s)
                    SyncBanner(s)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button({ go("request/new") }, Modifier.weight(1f).heightIn(min = 52.dp)) { Text("New request") }
                        if (s.can(Action.INVOICE_ANYONE)) {
                            FilledTonalButton({ go("invoice/new") }, Modifier.weight(1f).heightIn(min = 52.dp)) { Text("New invoice") }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Tile("Open requests", open, Modifier.weight(1f)) { go("requests") }
                        Tile("Low stock", low, Modifier.weight(1f)) { go("stock") }
                    }
                    Heading("Services due")
                    DateRange(from, to) { a, b -> from = a; to = b }
                    if (due.isEmpty()) Hint("No services due in these dates.")
                }
            }
            items(due, key = { it.id }) { i ->
                val c = s.db.customers[i.customerId]
                RecordRow(c?.name ?: "Unknown customer", "Due ${day(i.nextServiceDate)}. Last ${i.label} on ${day(i.date)}", phone = c?.phone) { go("invoice/${i.id}") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Tile(label: String, count: Int, modifier: Modifier, onClick: () -> Unit) = OutlinedCard(onClick, modifier) {
    Column(Modifier.padding(16.dp)) {
        Text("$count", style = MaterialTheme.typography.headlineMedium)
        Hint(label)
    }
}
