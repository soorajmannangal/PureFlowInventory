package com.pureflow.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.pureflow.core.Db
import com.pureflow.core.User
import com.pureflow.core.unreadMessages

/** Tells the user about new messages while the app is closed. Each message is announced once. */
class Notifier(private val context: Context) {
    private val prefs = context.getSharedPreferences("notifications", Context.MODE_PRIVATE)
    private val manager = context.getSystemService(NotificationManager::class.java)

    val allowed: Boolean
        get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Messages waiting while the app is on screen count as announced, because the pages show them. */
    fun seen(db: Db, me: User) {
        manager.cancelAll()
        remember(db, me)
    }

    fun announce(db: Db, me: User) {
        val told = prefs.getStringSet(TOLD, null).orEmpty()
        val waiting = db.unreadMessages(me.username)
        val senders = waiting.filter { it.id !in told }.map { it.from }.toSet()
        remember(db, me)
        if (senders.isEmpty() || !allowed) return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Messages", NotificationManager.IMPORTANCE_HIGH))
        for (from in senders) {
            val texts = waiting.filter { it.from == from }.map { it.text }
            val open = Intent(context, MainActivity::class.java).putExtra(OPEN_CHAT, from).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            manager.notify(
                from, 1,
                NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_chat).setContentTitle(db.personName(from, me))
                    .setContentText(texts.last()).setStyle(NotificationCompat.BigTextStyle().bigText(texts.takeLast(5).joinToString("\n")))
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setContentIntent(PendingIntent.getActivity(context, from.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                    .build(),
            )
        }
    }

    private fun remember(db: Db, me: User) =
        prefs.edit().putStringSet(TOLD, db.unreadMessages(me.username).map { it.id }.toSet()).apply()

    companion object {
        const val OPEN_CHAT = "chat"
        private const val CHANNEL = "messages"
        private const val TOLD = "told"
    }
}
