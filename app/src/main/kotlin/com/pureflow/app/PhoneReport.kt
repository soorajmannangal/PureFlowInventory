package com.pureflow.app

import android.content.Context
import android.os.Build
import com.pureflow.core.Crash
import com.pureflow.core.Device
import com.pureflow.core.newId
import com.pureflow.core.nowIso
import java.io.File
import java.time.LocalDate
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** What this phone tells the engineering admin: version, speed and crashes, once a day. */
class PhoneReport(private val context: Context, private val store: SetupStore) {
    private val prefs = context.getSharedPreferences("report", Context.MODE_PRIVATE)
    private val file = File(context.filesDir, "crashes.json")
    private val version get() = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""

    /** Names this installation of the app. */
    val deviceId: String @Synchronized get() = prefs.getString("id", null) ?: newId().also { prefs.edit().putString("id", it).commit() }

    /** Notes where the app stopped, then lets Android handle the crash as usual. */
    fun watchForCrashes() {
        val usual = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                file.writeText(Json.encodeToString(serializer, (listOf(Crash(nowIso(), version, describe(error))) + crashes()).take(5)))
            } catch (e: Exception) {
                // Nothing more can be done while the app is going down.
            }
            usual?.uncaughtException(thread, error)
        }
    }

    /** Null when today's report has already been sent and nothing changed since. */
    fun due(username: String, versionCode: Int, syncMs: Long?): Pair<Device, String>? {
        val crashes = crashes()
        val publicKey = store.phoneKey().first
        val mark = listOf(LocalDate.now(), username, versionCode, crashes.firstOrNull()?.at, publicKey, store.followed).joinToString("|")
        if (prefs.getString("sent", null) == mark) return null
        val model = if (Build.MODEL.startsWith(Build.MANUFACTURER, true)) Build.MODEL else "${Build.MANUFACTURER} ${Build.MODEL}"
        return Device(deviceId, username, version, versionCode, model.replaceFirstChar(Char::uppercase), Build.VERSION.RELEASE, nowIso(), syncMs, crashes, publicKey, store.followed) to mark
    }

    fun sent(mark: String) = prefs.edit().putString("sent", mark).apply()

    private fun crashes(): List<Crash> = try {
        if (file.exists()) Json.decodeFromString(serializer, file.readText()) else emptyList()
    } catch (e: IllegalArgumentException) {
        emptyList()
    }

    companion object {
        private val serializer = ListSerializer(Crash.serializer())

        /** Only the kind of error and the places in the code: a message could contain a customer's details. */
        fun describe(error: Throwable): String {
            val cause = generateSequence(error) { it.cause }.last()
            val frames = cause.stackTrace
            val shown = (frames.take(3) + frames.filter { it.className.startsWith("com.pureflow") }.take(5)).distinct()
            return (listOf(cause.javaClass.simpleName) + shown.map { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }).joinToString("\n")
        }
    }
}
