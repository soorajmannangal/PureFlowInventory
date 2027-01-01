package com.pureflow.app

import android.Manifest
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.CompositionLocalProvider
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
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

class MainActivity : FragmentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Every page has a dark header, so the clock and battery are always drawn light.
        if (savedInstanceState == null) openPage = intent.getStringExtra(Notifier.OPEN_PAGE)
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
        setContent { CompositionLocalProvider(LocalLang provides (vm.language ?: Lang.ENGLISH)) { PureFlowTheme { Root() } } }
    }

    @androidx.compose.runtime.Composable
    private fun Root() {
        val snackbar = remember { SnackbarHostState() }
        LaunchedEffect(Unit) { vm.messages.collect { snackbar.currentSnackbarData?.dismiss(); launch { snackbar.showSnackbar(translate(vm.language ?: Lang.ENGLISH, it)) } } }
        if (!vm.ready) return
        val sync = vm.sync
        val username = vm.username
        if (sync == null || username == null) return SetupScreen(snackbar, vm.busy, ::scan, vm::setUp, vm::setUpWithKey)
        val user = sync.db.users[username]
        LaunchedEffect(user, vm.signedIn, sync.db.lockedCards, sync.syncing) {
            if (user != null && user.active && vm.signedIn) { vm.removeLockedCards(user); vm.reportPhone(user) }
        }
        when {
            !sync.loaded -> LoadingScreen(snackbar, sync, vm::refresh, ::scan, vm::setUp)
            user == null || !user.active -> LockedScreen(snackbar, username, vm::refresh)
            user.password == null -> ChoosePasswordScreen(snackbar, user, vm.busy) { vm.choosePassword(user, it) }
            !vm.signedIn -> SignInScreen(snackbar, user, vm.busy, ::scan, vm::setUp, vm.newCodeTaken, sync.accessProblem) { vm.signIn(user, it) }
            else -> MainScreen(
                Session(sync, user, vm.busy, vm::save, vm::dismiss, vm::refresh, vm::signOut,
                    { now, next, done -> vm.changePassword(user, now, next, done) },
                    vm.version, vm.update, ::installUpdate, { if (FROM_PLAY) openLink(PlayStore.page(this)) else vm.checkForUpdate(asked = true) }, ::shareApp, vm::setupCode, vm.health, vm::loadHealth, vm::saveQuietly, ::allowNotifications,
                    storage = StorageDesk(vm.repo, vm.moving, vm.moveProblem, vm.oldPlace, vm::checkOldPlace, vm::moveData, ::exportBackup,
                        vm.backup, vm::loadBackups, vm::backUpNow, vm::setBackupPlace, vm::forgetBackupPlace, vm::restoreKept, vm::restoreNight, { pickBackup.launch(arrayOf("application/zip", "application/octet-stream")) }, vm.volume, vm::loadVolume),
                    phone = PhoneDesk(vm.language, vm::chooseLanguage, if (canLock) vm.lockOn else null, ::turnLock, vm::photo, vm::addPhoto), updateNote = vm.updateNote),
                snackbar, openPage = openPage, onPageOpened = { openPage = null },
            )
        }
        if (vm.locked && vm.signedIn && user != null) LockScreen(user.name, canLock, { askFingerprint(vm::unlock) }, vm::usePassword) { moveTaskToBack(true) }
    }

    private val pickBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) vm.restoreFile(it) }

    /** Read again on every start, because the screen lock can be removed in the phone's settings. */
    private var canLock by mutableStateOf(false)

    private fun askFingerprint(onSuccess: () -> Unit) {
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()
        })
        // The phone's own PIN or pattern is always the second way in.
        prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle("PureFlow").setSubtitle(translate(vm.language ?: Lang.ENGLISH, "Confirm that it is you")).setAllowedAuthenticators(LOCKS).build())
    }

    /** Asked first either way, so that nobody else can switch it. */
    private fun turnLock(on: Boolean) = askFingerprint { vm.turnLock(on) }

    /** The page of a tapped notification. */
    private var openPage by mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openPage = intent.getStringExtra(Notifier.OPEN_PAGE)
    }

    override fun onStart() {
        super.onStart()
        pureFlow.visible = true
        canLock = BiometricManager.from(this).canAuthenticate(LOCKS) == BiometricManager.BIOMETRIC_SUCCESS
        vm.cameBack()
        // Keeps customers' details out of the list of recent apps.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(!vm.lockOn)
        markSeen()
    }

    override fun onStop() {
        if (!isChangingConfigurations) vm.left()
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
        if (FROM_PLAY) return startActivity(PlayStore.share())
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

    private companion object { const val LOCKS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL }
}
