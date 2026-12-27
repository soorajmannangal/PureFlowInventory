package com.pureflow.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.content.IntentCompat
import java.io.File
import kotlinx.coroutines.flow.MutableSharedFlow

/** Hands a downloaded update to Android, which itself refuses an APK signed with a different key. */
object Installer {
    /** Emits when Android did not install the update; on success Android closes the app instead. */
    val problems = MutableSharedFlow<String>(extraBufferCapacity = 1)

    fun install(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        params.setSize(apk.length())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // After the first in-app update Android can skip its own confirmation; the user already tapped Update.
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        installer.openSession(installer.createSession(params)).use { session ->
            session.openWrite("pureflow.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            // Android fills in the result, so this intent has to be mutable; it can only reach our own receiver.
            val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val result = Intent(context, InstallReceiver::class.java)
            session.commit(PendingIntent.getBroadcast(context, 0, result, PendingIntent.FLAG_UPDATE_CURRENT or mutable).intentSender)
        }
    }
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION ->
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                    ?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED -> Installer.problems.tryEmit("The update was not installed")
            PackageInstaller.STATUS_FAILURE_STORAGE -> Installer.problems.tryEmit("There is not enough space on the phone for the update")
            else -> Installer.problems.tryEmit("Android could not install the update. Try again")
        }
    }
}
