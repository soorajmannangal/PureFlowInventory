package com.pureflow.app

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pureflow.app.ui.BackupState
import com.pureflow.app.ui.Lang
import com.pureflow.app.ui.OldPlace
import com.pureflow.core.AddJobPhoto
import com.pureflow.core.Backups
import com.pureflow.core.ConflictException
import com.pureflow.core.Version
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import com.pureflow.core.AccessException
import com.pureflow.core.Action
import com.pureflow.core.RemoveLockedCards
import com.pureflow.core.can
import com.pureflow.core.ChangePassword
import com.pureflow.core.CheckIn
import com.pureflow.core.Device
import com.pureflow.core.GitHubRemote
import com.pureflow.core.Move
import com.pureflow.core.OnlineVolume
import com.pureflow.core.Op
import com.pureflow.core.Passwords
import com.pureflow.core.Release
import com.pureflow.core.Role
import com.pureflow.core.RuleException
import com.pureflow.core.Save
import com.pureflow.core.SaveResult
import com.pureflow.core.SetupCode
import com.pureflow.core.SyncEngine
import com.pureflow.core.SyncState
import com.pureflow.core.UpdateSource
import com.pureflow.core.Usage
import com.pureflow.core.User
import com.pureflow.core.newId
import com.pureflow.core.nowIso
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the engineering admin's pages show from GitHub. */
class Health(val saves: List<Save>, val usage: Usage, val latest: Release)

/** [percent] is null until the user taps Update. */
data class UpdateState(val release: Release, val percent: Int? = null)

private const val LOCK_AFTER = 60_000L

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as PureFlowApp
    private var engine: SyncEngine? = null
    private var watcher: Job? = null

    /** False until the saved setup has been read, so the setup screen does not flash at start. */
    var ready by mutableStateOf(false); private set
    var username by mutableStateOf<String?>(null); private set
    var repo by mutableStateOf(""); private set
    var sync by mutableStateOf<SyncState?>(null); private set
    var signedIn by mutableStateOf(false); private set
    var busy by mutableStateOf(false); private set

    var update by mutableStateOf<UpdateState?>(null); private set

    /** How the last check or update went. Shown next to the button that was tapped. */
    var updateNote by mutableStateOf<String?>(null); private set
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
            if (found != null) watch(found)
            ready = true
        }
        viewModelScope.launch { Installer.problems.collect { problem -> update = update?.copy(percent = null); updateNote = problem } }
    }

    /** [asked] is true when the user tapped the button, and so expects an answer either way. */
    fun checkForUpdate(asked: Boolean = false) {
        if (FROM_PLAY) return
        if (update?.percent != null) return
        if (asked) updateNote = "Checking for updates"
        viewModelScope.launch {
            try {
                val release = withContext(Dispatchers.IO) { updates.newerThan(installedCode()) }
                update = release?.let { UpdateState(it) }
                if (release != null) updateNote = null else if (asked) updateNote = "You have the latest version"
            } catch (e: IOException) {
                if (asked) updateNote = "Could not check for updates. Check the internet connection"
            }
        }
    }

    fun installUpdate() {
        var release = update?.takeIf { it.percent == null }?.release ?: return
        update = UpdateState(release, 0)
        updateNote = null
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    // A newer version may have come out since this one was offered.
                    updates.newerThan(installedCode())?.let { release = it }
                    val apk = File(app.cacheDir, "update.apk")
                    updates.download(release, apk) { percent -> update = UpdateState(release, percent) }
                    Installer.install(app, apk)
                    apk.delete()
                }
            } catch (e: IOException) {
                update = UpdateState(release)
                updateNote = "The update stopped. Check the internet connection, then tap Update again"
            }
        }
    }

    private fun installedCode() =
        PlayStore.commonCode(PackageInfoCompat.getLongVersionCode(app.packageManager.getPackageInfo(app.packageName, 0)))

    private fun watch(e: SyncEngine) {
        engine = e
        sync = e.state.value
        watcher?.cancel()
        watcher = viewModelScope.launch {
            e.state.collect {
                sync = it
                app.remote?.let { r -> repo = r.repo }
            }
        }
        refresh()
    }

    fun refresh() { engine?.let { viewModelScope.launch { it.sync() } } }
    fun dismiss(opId: String) { engine?.dismiss(opId) }
    fun say(message: String) { messageChannel.trySend(message) }

    /** True from a new setup code until the next sign-in. */
    var newCodeTaken by mutableStateOf(false); private set

    fun setUp(text: String) =
        SetupCode.parse(text)?.let(::setUp) ?: say("That is not a PureFlow setup code")

    fun setUpWithKey(repo: String, username: String, key: String) =
        setUp(SetupCode(repo.trim(), username = username.trim().lowercase(), token = key.trim()).encode())

    private fun setUp(code: SetupCode) {
        work {
            val e = withContext(Dispatchers.IO) { app.install(code) }
            signedIn = false
            newCodeTaken = true
            username = code.username
            repo = code.repo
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
        return mine.copy(username = user.username, token = key ?: mine.token).encode()
    }

    /** What the move of the data is doing right now, or null. */
    var moving by mutableStateOf<String?>(null); private set
    var moveProblem by mutableStateOf<String?>(null); private set
    var oldPlace by mutableStateOf<OldPlace?>(null); private set

    /** Moves all data to [target], or only replaces the key if the data is already there. [phones] follow by themselves. */
    fun moveData(target: String, key: String, phones: List<Device>, onDone: () -> Unit) {
        val e = engine ?: return
        val me = username ?: return
        if (moving != null) return
        moving = "Checking the repository and key"; moveProblem = null
        // Not tied to the page: leaving it must not stop the work halfway.
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val remote = GitHubRemote.connect(target, key)
                    val old = app.setupStore.load()!!
                    if (old.token == key && old.repo.equals(remote.repo, ignoreCase = true)) throw RuleException("The phones already use this key")
                    val keys = phones.mapNotNull { d -> d.publicKey?.let { d.id to it } }.toMap() + (app.report.deviceId to app.setupStore.phoneKey().first)
                    moving = if (old.repo.equals(remote.repo, ignoreCase = true)) "Sending the new key to the phones" else "Copying and comparing the data"
                    e.moveTo(remote, Move.create(newId(), me, nowIso(), remote.address, keys))
                    moving = "Switching this phone"
                    e.sync()
                }
                say(if (e.state.value.offline) "Done. This phone switches when it is online again" else "Done. The other phones follow by themselves")
                onDone()
            } catch (refused: RuleException) {
                moveProblem = refused.message
            } catch (refused: AccessException) {
                moveProblem = refused.message
            } catch (e: IOException) {
                moveProblem = "The connection broke off. Check the internet, then try again. It is safe to repeat"
            } finally {
                moving = null
            }
        }
    }

    /** Looks for saves that an old version of the app still made in the place the data has left. */
    fun checkOldPlace() {
        viewModelScope.launch {
            oldPlace = withContext(Dispatchers.IO) {
                val old = app.setupStore.previous ?: return@withContext null
                val since = sync?.db?.move?.at ?: return@withContext null
                try {
                    OldPlace.Open(old.repo, GitHubRemote(old.repo, old.branch, old.token).history(Instant.parse(since)).filter { it.isWork })
                } catch (e: AccessException) {
                    OldPlace.Closed
                } catch (e: IOException) {
                    null
                }
            }
        }
    }

    var volume by mutableStateOf<OnlineVolume?>(null); private set

    fun loadVolume() {
        viewModelScope.launch {
            try {
                volume = withContext(Dispatchers.IO) { app.remote?.volume() }
            } catch (e: IOException) {
                // The page keeps the last figures and says when it is offline.
            } catch (e: AccessException) {
                // The sync notice already explains this.
            }
        }
    }

    var health by mutableStateOf<Health?>(null); private set
    private var healthJob: Job? = null

    fun loadHealth() {
        if (healthJob?.isActive == true) return
        healthJob = viewModelScope.launch {
            try {
                health = withContext(Dispatchers.IO) {
                    val github = app.remote ?: return@withContext null
                    Health(github.history(Instant.now().minus(14, ChronoUnit.DAYS)), github.usage(), updates.latest())
                }
            } catch (e: IOException) {
                // The page keeps the last figures and says when it is offline.
            } catch (e: AccessException) {
                // The sync notice already explains this.
            }
        }
    }

    private var reporting = false

    /** Sends this phone's daily report once the phone is idle and online. */
    fun reportPhone(user: User) {
        val s = sync ?: return
        if (reporting || !s.loaded || s.offline || s.syncing || s.syncMs == null || s.accessProblem != null || s.pending.isNotEmpty()) return
        reporting = true
        viewModelScope.launch {
            try {
                val (device, mark) = withContext(Dispatchers.IO) { app.report.due(user.username, installedCode(), s.syncMs) } ?: return@launch
                engine?.submit(CheckIn(newId(), user.username, nowIso(), device))
                app.report.sent(mark)
            } catch (refused: RuleException) {
                // Not worth interrupting anyone; the next start tries again.
            } finally {
                reporting = false
            }
        }
    }

    /** An owner's phone clears cards that an older version encrypted, because nothing can show them now. */
    fun removeLockedCards(user: User) {
        val s = sync ?: return
        if (user.can(Action.MANAGE_USERS) && s.loaded && !s.offline && !s.syncing && s.pending.isEmpty() && s.accessProblem == null && s.db.lockedCards.isNotEmpty()) {
            saveQuietly(RemoveLockedCards(newId(), user.username, nowIso()))
        }
    }

    fun signOut() = remember(false)

    fun choosePassword(user: User, password: String) = work { setPassword(user, password) { remember(true) } }

    fun changePassword(user: User, current: String, password: String, onDone: () -> Unit) = work {
        val ok = withContext(Dispatchers.Default) { Passwords.matches(current, user.password!!) }
        if (ok) setPassword(user, password, onDone) else say("Your current password is wrong")
    }

    fun save(op: Op, onDone: () -> Unit) = work { submit(op, onDone) }

    fun addPhoto(op: AddJobPhoto, picture: String) = work {
        val e = engine ?: return@work
        try {
            if (e.addPhoto(op, picture) == SaveResult.WAITING) app.syncWhenOnline()
            say("Photo added")
        } catch (refused: RuleException) {
            say(refused.message!!)
        } catch (full: IOException) {
            say("Could not save the photo. Check the free space on the phone")
        }
    }

    suspend fun photo(id: String): String? = engine?.photo(id)

    var language by mutableStateOf(app.setupStore.language?.let { saved -> Lang.entries.firstOrNull { it.name == saved } }); private set
    fun chooseLanguage(lang: Lang) { app.setupStore.language = lang.name; language = lang }

    /** Whether this phone asks for a fingerprint, and whether it is asking right now. */
    var lockOn by mutableStateOf(app.setupStore.locked); private set
    var locked by mutableStateOf(app.setupStore.locked); private set
    private var leftAt = 0L

    fun turnLock(on: Boolean) { app.setupStore.locked = on; lockOn = on; say(if (on) "Fingerprint lock is on" else "Fingerprint lock is off") }
    fun unlock() { locked = false }
    fun left() { if (!locked) leftAt = SystemClock.elapsedRealtime() }
    /** A short trip to the camera, a call or WhatsApp does not lock the app. */
    fun cameBack() { if (lockOn && leftAt > 0 && SystemClock.elapsedRealtime() - leftAt > LOCK_AFTER) locked = true }

    /** The way in when the fingerprint does not work: the password is asked instead. */
    fun usePassword() { locked = false; signOut() }

    // Above [backup], which reads it as soon as it is made.
    private var backupNights: List<Version> = emptyList()
    var backup by mutableStateOf(readBackup()); private set
    private fun readBackup(working: String? = null, problem: String? = null) = BackupState(
        app.setupStore.backup?.repo, app.setupStore.backupAt, problem ?: app.setupStore.backupProblem, working, Backup.kept(app).map { it.nameWithoutExtension }, backupNights,
    )

    private fun backupWork(doing: String, done: String?, block: suspend () -> Unit) {
        if (backup.working != null) return
        backup = readBackup(doing)
        viewModelScope.launch {
            var problem: String? = null
            try {
                withContext(Dispatchers.IO) { block() }
                if (done != null) say(done)
            } catch (e: IOException) {
                problem = e.message?.takeIf { it == "Not a PureFlow backup" } ?: "The connection broke off. Try again"
            } catch (e: AccessException) {
                problem = e.message
            } catch (e: RuleException) {
                problem = e.message
            } catch (e: ConflictException) {
                problem = "Someone else saved at the same moment. Try again"
            } finally {
                backup = readBackup(problem = problem)
            }
        }
    }

    fun loadBackups() {
        val place = app.setupStore.backup ?: return
        backupWork("Looking for backups", null) { backupNights = GitHubRemote(place.repo, place.branch, place.token).versions() }
    }

    fun backUpNow() = backupWork("Backing up", "Backup made") { app.backUp() }

    fun setBackupPlace(repo: String, key: String) = backupWork("Checking the repository and key", "Backup made. It repeats every night") {
        val target = GitHubRemote.connect(repo, key)
        if (target.repo.equals(app.setupStore.load()?.repo, ignoreCase = true)) throw RuleException("The backup must go to another repository than the data")
        val before = app.setupStore.backup
        app.setupStore.backup = target.address
        try { app.backUp() } catch (e: AccessException) { app.setupStore.backup = before; app.setupStore.backupProblem = null; throw e }
        backupNights = target.versions()
    }

    fun forgetBackupPlace() { app.setupStore.backup = null; app.setupStore.backupProblem = null; backupNights = emptyList(); backup = readBackup() }

    fun restoreKept(name: String) = restore { Backup.kept(app).first { it.nameWithoutExtension == name }.inputStream().use(Backup::read) }
    fun restoreNight(night: Version) = restore { app.setupStore.backup!!.let { GitHubRemote(it.repo, it.branch, it.token).filesAt(night) } }
    fun restoreFile(uri: Uri) = restore { (app.contentResolver.openInputStream(uri) ?: throw IOException()).use(Backup::read) }

    private fun restore(files: suspend () -> Map<String, String>) = backupWork("Restoring", "The backup is restored. The other phones follow by themselves") {
        val e = engine ?: return@backupWork
        val old = files()
        if (!Backups.looksRight(old)) throw IOException("Not a PureFlow backup")
        if (!e.sync()) throw IOException()
        // A way back, should the wrong backup have been chosen.
        Backup.keep(app, Backups.of(e.state.value.db.files), "${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HHmm"))} before restoring")
        e.restore(old, username!!)
    }

    /** For messages: the page shows by itself whether one is waiting, sent or read. */
    fun saveQuietly(op: Op) {
        viewModelScope.launch {
            try {
                if (engine?.submit(op) == SaveResult.WAITING) app.syncWhenOnline()
            } catch (refused: RuleException) {
                say(refused.message!!)
            }
        }
    }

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
                    say("Saved on this phone. It will sync when it is online")
                }
            }
            onDone()
        } catch (refused: RuleException) {
            say(refused.message!!)
        }
    }

    private fun remember(value: Boolean) {
        newCodeTaken = false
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
