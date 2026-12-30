package com.pureflow.app

import android.Manifest
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.pureflow.app.ui.*
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Every page has a dark header, so the clock and battery are always drawn light.
        if (savedInstanceState == null) openChat = intent.getStringExtra(Notifier.OPEN_CHAT)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        lifecycleScope.launch {
            // While the app is open, look for other people's saves. Unchanged checks are free on GitHub.
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) { vm.refresh(); delay(30_000) }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) { vm.checkForUpdate(); delay(60 * 60_000) }
            }
        }
        setContent { PureFlowTheme { Root() } }
    }

    @androidx.compose.runtime.Composable
    private fun Root() {
        val snackbar = remember { SnackbarHostState() }
        LaunchedEffect(Unit) { vm.messages.collect { snackbar.currentSnackbarData?.dismiss(); launch { snackbar.showSnackbar(it) } } }
        if (!vm.ready) return
        val sync = vm.sync
        val username = vm.username
        if (sync == null || username == null) return SetupScreen(snackbar, vm.busy, ::scan, vm::setUp, vm::setUpWithKey)
        val user = sync.db.users[username]
        LaunchedEffect(user, vm.signedIn, sync.db.idKey == null, sync.syncing) { 
            if (user != null && user.active && vm.signedIn) { vm.ensureIdKey(user); vm.reportPhone(user) }
        }
        when {
            !sync.loaded -> LoadingScreen(snackbar, sync, vm::refresh, ::scan, vm::setUp)
            user == null || !user.active -> LockedScreen(snackbar, username, vm::refresh)
            user.password == null -> ChoosePasswordScreen(snackbar, user, vm.busy) { vm.choosePassword(user, it) }
            !vm.signedIn -> SignInScreen(snackbar, user, vm.busy, ::scan, vm::setUp) { vm.signIn(user, it) }
            else -> MainScreen(
                Session(sync, user, vm.busy, vm::save, vm::dismiss, vm::refresh, vm::signOut,
                    { now, next, done -> vm.changePassword(user, now, next, done) },
                    vm.version, vm.update, ::installUpdate, { vm.checkForUpdate(asked = true) }, ::shareApp, vm::setupCode, vm.idSecret, { vm.replaceIdKey(user) }, ::scan, vm.health, vm::loadHealth, vm::saveQuietly, ::allowNotifications,
                    storage = StorageDesk(vm.repo, vm.moving, vm.moveProblem, vm.oldPlace, vm::checkOldPlace, vm::moveData, ::exportBackup)),
                snackbar, openChat = openChat, onChatOpened = { openChat = null },
            )
        }
    }

    /** The conversation of a tapped notification. */
    private var openChat by mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openChat = intent.getStringExtra(Notifier.OPEN_CHAT)
    }

    override fun onStart() {
        super.onStart()
        pureFlow.visible = true
        markSeen()
    }

    override fun onStop() {
        markSeen()
        pureFlow.visible = false
        super.onStop()
    }

    private val pureFlow get() = application as PureFlowApp

    private fun markSeen() {
        val db = vm.sync?.db ?: return
        db.users[vm.username]?.let { pureFlow.notifier.seen(db, it) }
    }

    private val notificationAnswer = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    private fun allowNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !pureFlow.notifier.allowed) notificationAnswer.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private val allowInstalls = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (packageManager.canRequestPackageInstalls()) vm.installUpdate()
        else vm.say("Allow PureFlow to install apps, then tap Update again")
    }

    private fun installUpdate() {
        if (packageManager.canRequestPackageInstalls()) return vm.installUpdate()
        allowInstalls.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", packageName, null)))
    }

    private fun shareApp() {
        lifecycleScope.launch {
            try {
                startActivity(withContext(Dispatchers.IO) { ShareApp.prepare(this@MainActivity, vm.version) })
            } catch (e: IOException) {
                vm.say("Could not prepare the app for sharing. Check the free space on the phone")
            }
        }
    }

    private fun exportBackup() {
        val files = vm.sync?.db?.files ?: return
        lifecycleScope.launch {
            try {
                startActivity(withContext(Dispatchers.IO) { Backup.prepare(this@MainActivity, files) })
            } catch (e: IOException) {
                vm.say("Could not make the backup. Check the free space on the phone")
            }
        }
    }

    private fun scan() {
        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        GmsBarcodeScanning.getClient(this, options).startScan()
            .addOnSuccessListener { it.rawValue?.let(vm::setUp) }
            .addOnFailureListener { vm.say("The scanner is not ready. Try again, or paste the code instead") }
    }
}
