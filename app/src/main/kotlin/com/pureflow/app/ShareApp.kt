package com.pureflow.app

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException

/**
 * Offers this phone's own copy of the app to WhatsApp, Bluetooth, Nearby Share and so on.
 * The APK holds no key, login or business data, so whoever gets it still needs a setup code.
 */
object ShareApp {
    /** Copies the installed APK to a folder other apps may read. Throws [IOException] if the phone is full. */
    fun prepare(context: Context, version: String): Intent {
        val folder = File(context.cacheDir, "share").apply { mkdirs() }
        val apk = File(folder, "PureFlow-$version.apk")
        folder.listFiles()?.filter { it != apk }?.forEach { it.delete() }
        File(context.applicationInfo.sourceDir).copyTo(apk, overwrite = true)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        val send = Intent(Intent.ACTION_SEND)
            .setType("application/vnd.android.package-archive")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(apk.name, uri)
        return Intent.createChooser(send, "Share PureFlow")
    }
}
