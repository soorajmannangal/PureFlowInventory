package com.pureflow.app

import android.app.Application
import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.pureflow.core.Follow
import com.pureflow.core.GitHubRemote
import com.pureflow.core.Move
import com.pureflow.core.SetupCode
import com.pureflow.core.SyncEngine
import com.pureflow.core.AccessException
import com.pureflow.core.Action
import com.pureflow.core.Backups
import com.pureflow.core.ConflictException
import com.pureflow.core.RuleException
import com.pureflow.core.can
import com.pureflow.core.nowIso
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class PureFlowApp : Application() {
    val setupStore by lazy { SetupStore(this) }
    val report by lazy { PhoneReport(this, setupStore) }
    val notifier by lazy { Notifier(this) }
    /** True while the app is on screen. */
    @Volatile var visible = false
    private var engine: SyncEngine? = null
    var remote: GitHubRemote? = null; private set
    private val dataFile get() = File(filesDir, "data.json")

    override fun onCreate() {
        super.onCreate()
        report.watchForCrashes()
    }

    /** One engine for the whole process, shared by the screens and background sync. */
    @Synchronized
    fun engine(): SyncEngine? = engine ?: setupStore.load()?.let { code ->
        val github = GitHubRemote(code.repo, code.branch, code.token)
        remote = github
        checkInBackground()
        SyncEngine(github, dataFile, follow = ::follow, outbox = File(filesDir, "photos"), photoCache = File(cacheDir, "photos")).also { engine = it }
    }

    /** The data went to another repository or got a new key; this phone goes along by itself. */
    private fun follow(move: Move): Follow? {
        // An old setup code can bring a phone back to the old place, so there the same move counts again.
        if (move.id == setupStore.followed && move.isTo(setupStore.load()?.repo.orEmpty())) return null
        val address = move.addressFor(report.deviceId, setupStore.phoneKey().second) ?: return null
        val github = GitHubRemote(address.repo, address.branch, address.token)
        return Follow(github) { setupStore.follow(move.id, address); remote = github }
    }

    @Synchronized
    fun install(code: SetupCode): SyncEngine {
        val current = setupStore.load()
        // A replacement code for the same person keeps saves that have not been sent yet.
        val samePerson = current != null && current.username == code.username
        if (!samePerson) { dataFile.delete(); File(filesDir, "photos").deleteRecursively(); setupStore.backup = null } else if (!current.repo.equals(code.repo, ignoreCase = true)) SyncEngine.changePlace(dataFile)
        setupStore.save(code)
        engine = null
        return engine()!!
    }

    /** Looks for new messages while the app is closed. Android allows this at most every 15 minutes. */
    private fun checkInBackground() {
        val work = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork("messages", ExistingPeriodicWorkPolicy.KEEP, work)
        val now = LocalDateTime.now()
        val night = now.toLocalDate().atTime(1, 30).let { if (it > now) it else it.plusDays(1) }
        val backup = PeriodicWorkRequestBuilder<BackupWorker>(1, TimeUnit.DAYS).setInitialDelay(Duration.between(now, night).toMinutes(), TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES).build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork("backup", ExistingPeriodicWorkPolicy.KEEP, backup)
    }

    /** Backs up now: always on this phone, and in the backup repository if there is one. Throws [IOException] or [AccessException]. */
    suspend fun backUp() {
        val e = engine() ?: return
        if (!e.sync()) throw e.state.value.accessProblem?.let(::AccessException) ?: IOException("No connection")
        val db = e.state.value.db
        val me = db.users[setupStore.load()?.username]?.takeIf { it.can(Action.RUN_APP) } ?: return
        try {
            withContext(Dispatchers.IO) { Backup.keep(this@PureFlowApp, Backups.of(db.files)) }
            setupStore.backup?.let { e.backUpTo(GitHubRemote(it.repo, it.branch, it.token), me.username) }
            setupStore.backupAt = nowIso()
            setupStore.backupProblem = null
        } catch (e: IOException) {
            setupStore.backupProblem = "The connection broke off"; throw e
        } catch (e: AccessException) {
            setupStore.backupProblem = "The key for the backup repository no longer works"; throw e
        } catch (e: RuleException) {
            setupStore.backupProblem = e.message; throw AccessException(e.message!!)
        }
    }

    fun syncWhenOnline() {
        val work = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(this).enqueueUniqueWork("sync", ExistingWorkPolicy.REPLACE, work)
    }
}

/** Sends waiting saves and looks for new messages, even if the app was closed. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as PureFlowApp
        val engine = app.engine() ?: return Result.success()
        val done = engine.sync()
        val db = engine.state.value.db
        val me = db.users[app.setupStore.load()?.username]
        if (me != null && me.active && app.setupStore.signedIn && !app.visible) { app.notifier.announce(db, me); app.notifier.announceClosing(db, me) }
        return if (done || engine.state.value.accessProblem != null) Result.success() else Result.retry()
    }
}

/** The nightly backup. It does nothing on phones of owners and staff. */
class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as PureFlowApp
        if (!app.setupStore.signedIn) return Result.success()
        return try {
            app.backUp(); Result.success()
        } catch (e: IOException) {
            Result.retry()
        } catch (e: ConflictException) {
            Result.retry()
        } catch (e: AccessException) {
            Result.success() // Only the engineering admin can put this right; the Data storage page says so.
        }
    }
}
