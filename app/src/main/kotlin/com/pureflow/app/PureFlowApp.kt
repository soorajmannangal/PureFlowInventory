package com.pureflow.app

import android.app.Application
import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.pureflow.core.GitHubRemote
import com.pureflow.core.SetupCode
import com.pureflow.core.SyncEngine
import java.io.File
import java.util.concurrent.TimeUnit

class PureFlowApp : Application() {
    val setupStore by lazy { SetupStore(this) }
    val report by lazy { PhoneReport(this) }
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
        SyncEngine(github, dataFile).also { engine = it }
    }

    @Synchronized
    fun install(code: SetupCode): SyncEngine {
        val current = setupStore.load()
        // A replacement code for the same person keeps saves that have not been sent yet.
        val samePerson = current != null && current.repo == code.repo && current.username == code.username
        if (!samePerson) dataFile.delete()
        setupStore.save(if (samePerson && code.idSecret == null) code.copy(idSecret = current.idSecret) else code)
        engine = null
        return engine()!!
    }

    fun syncWhenOnline() {
        val work = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(this).enqueueUniqueWork("sync", ExistingWorkPolicy.REPLACE, work)
    }
}

/** Sends waiting saves once the phone is online, even if the app was closed. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val engine = (applicationContext as PureFlowApp).engine() ?: return Result.success()
        return if (engine.sync() || engine.state.value.accessProblem != null) Result.success() else Result.retry()
    }
}
