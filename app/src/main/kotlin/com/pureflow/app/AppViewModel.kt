package com.pureflow.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pureflow.core.ChangePassword
import com.pureflow.core.IdVault
import com.pureflow.core.Op
import com.pureflow.core.Passwords
import com.pureflow.core.Release
import com.pureflow.core.Role
import com.pureflow.core.RuleException
import com.pureflow.core.SaveResult
import com.pureflow.core.SetIdKey
import com.pureflow.core.SetupCode
import com.pureflow.core.SyncEngine
import com.pureflow.core.SyncState
import com.pureflow.core.UpdateSource
import com.pureflow.core.User
import com.pureflow.core.newId
import com.pureflow.core.nowIso
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** [percent] is null until the user taps Update. */
data class UpdateState(val release: Release, val percent: Int? = null)

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as PureFlowApp
    private var engine: SyncEngine? = null
    private var watcher: Job? = null

    /** False until the saved setup has been read, so the setup screen does not flash at start. */
    var ready by mutableStateOf(false); private set
    var username by mutableStateOf<String?>(null); private set
    var repo by mutableStateOf(""); private set
    /** Opens ID cards; only owners' phones have it. */
    var idSecret by mutableStateOf<String?>(null); private set
    var sync by mutableStateOf<SyncState?>(null); private set
    var signedIn by mutableStateOf(false); private set
    var busy by mutableStateOf(false); private set

    var update by mutableStateOf<UpdateState?>(null); private set
    val version: String = app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: ""
    private val updates = UpdateSource()

    private val messageChannel = Channel<String>(Channel.BUFFERED)
    val messages = messageChannel.receiveAsFlow()

    init {
        viewModelScope.launch {
            val (code, found) = withContext(Dispatchers.IO) { app.setupStore.load() to app.engine() }
            signedIn = app.setupStore.signedIn
            username = code?.username
            repo = code?.repo ?: ""
            idSecret = code?.idSecret
            if (found != null) watch(found)
            ready = true
        }
        viewModelScope.launch { Installer.problems.collect { problem -> update = update?.copy(percent = null); say(problem) } }
    }

    /** [asked] is true when the user tapped the button, and so expects an answer either way. */
    fun checkForUpdate(asked: Boolean = false) {
        if (update?.percent != null) return
        viewModelScope.launch {
            try {
                val release = withContext(Dispatchers.IO) { updates.newerThan(installedCode()) }
                update = release?.let { UpdateState(it) }
                if (asked) say(if (release == null) "You have the latest version" else "Version ${release.versionName} is ready to install")
            } catch (e: IOException) {
                if (asked) say("Could not check for updates. Check the internet connection")
            }
        }
    }

    fun installUpdate() {
        val release = update?.takeIf { it.percent == null }?.release ?: return
        update = UpdateState(release, 0)
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val apk = File(app.cacheDir, "update.apk")
                    updates.download(release, apk) { percent -> update = UpdateState(release, percent) }
                    Installer.install(app, apk)
                    apk.delete()
                }
            } catch (e: IOException) {
                update = UpdateState(release)
                say("The update could not be downloaded. Try again")
            }
        }
    }

    private fun installedCode() =
        PackageInfoCompat.getLongVersionCode(app.packageManager.getPackageInfo(app.packageName, 0)).toInt()

    private fun watch(e: SyncEngine) {
        engine = e
        sync = e.state.value
        watcher?.cancel()
        watcher = viewModelScope.launch { e.state.collect { sync = it } }
        refresh()
    }

    fun refresh() { engine?.let { viewModelScope.launch { it.sync() } } }
    fun dismiss(opId: String) { engine?.dismiss(opId) }
    fun say(message: String) { messageChannel.trySend(message) }

    fun setUp(text: String) =
        SetupCode.parse(text)?.let(::setUp) ?: say("That is not a PureFlow setup code")

    fun setUpWithKey(repo: String, username: String, key: String) =
        setUp(SetupCode(repo.trim(), username = username.trim().lowercase(), token = key.trim()).encode())

    private fun setUp(code: SetupCode) {
        work {
            val e = withContext(Dispatchers.IO) { app.install(code) }
            signedIn = false
            username = code.username
            repo = code.repo
            idSecret = app.setupStore.load()?.idSecret
            watch(e)
        }
    }

    fun signIn(user: User, password: String) = work {
        val ok = withContext(Dispatchers.Default) { Passwords.matches(password, user.password!!) }
        if (ok) remember(true) else say("Wrong password")
    }

    /** A code that sets up another person's phone, with [key] or else the GitHub key this phone already uses. */
    fun setupCode(user: User, key: String?): String? {
        val mine = app.setupStore.load() ?: return null
        return mine.copy(username = user.username, token = key ?: mine.token, idSecret = mine.idSecret.takeIf { user.role == Role.OWNER }).encode()
    }

    /** Makes the lock for ID cards the first time an owner is online, so staff can add theirs. */
    fun ensureIdKey(user: User) {
        val s = sync ?: return
        if (user.role == Role.OWNER && s.loaded && s.db.idKey == null && !s.offline && !s.syncing && s.accessProblem == null) work { makeIdKey(user) }
    }

    /** Starts again with a new lock when no owner's phone can open the old cards any more. */
    fun replaceIdKey(user: User) = work { makeIdKey(user) }

    private suspend fun makeIdKey(user: User) {
        val before = app.setupStore.load() ?: return
        val (key, secret) = withContext(Dispatchers.Default) { IdVault.create() }
        // Kept first: a lock whose key was lost in a crash would be worse than no lock.
        app.setupStore.save(before.copy(idSecret = secret), staySignedIn = true)
        try {
            engine?.submit(SetIdKey(newId(), user.username, nowIso(), key, sync?.db?.idKey?.id))
            idSecret = secret
        } catch (refused: RuleException) {
            app.setupStore.save(before, staySignedIn = true)
        }
    }

    fun signOut() = remember(false)

    fun choosePassword(user: User, password: String) = work { setPassword(user, password) { remember(true) } }

    fun changePassword(user: User, current: String, password: String, onDone: () -> Unit) = work {
        val ok = withContext(Dispatchers.Default) { Passwords.matches(current, user.password!!) }
        if (ok) setPassword(user, password, onDone) else say("Your current password is wrong")
    }

    fun save(op: Op, onDone: () -> Unit) = work { submit(op, onDone) }

    private suspend fun setPassword(user: User, password: String, onDone: () -> Unit) {
        Passwords.problem(password)?.let { return say(it) }
        val hash = withContext(Dispatchers.Default) { Passwords.hash(password) }
        submit(ChangePassword(newId(), user.username, nowIso(), user.password, hash), onDone)
    }

    private suspend fun submit(op: Op, onDone: () -> Unit) {
        val e = engine ?: return
        try {
            when (e.submit(op)) {
                SaveResult.SAVED -> say("Saved")
                SaveResult.WAITING -> {
                    app.syncWhenOnline()
                    say("Saved on this phone. It will sync when it can reach GitHub")
                }
            }
            onDone()
        } catch (refused: RuleException) {
            say(refused.message!!)
        }
    }

    private fun remember(value: Boolean) {
        app.setupStore.signedIn = value
        signedIn = value
    }

    /** One save at a time, so a double tap cannot create two invoices. */
    private fun work(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch { try { block() } finally { busy = false } }
    }
}
