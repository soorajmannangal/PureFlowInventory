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
import com.pureflow.app.ui.visitWhen
import com.pureflow.app.ui.product
import com.pureflow.core.Db
import com.pureflow.core.RequestStatus
import com.pureflow.core.isAssigned
import com.pureflow.core.job
import com.pureflow.core.Action
import com.pureflow.core.can
import com.pureflow.core.closing
import com.pureflow.app.ui.rupees
import java.time.LocalDate
import java.time.LocalTime
import com.pureflow.core.User
import com.pureflow.core.unreadMessages

/** Tells the user about new messages and new jobs while the app is closed. Each is announced once. */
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

    /** A technician's open jobs, each with its planned visit, so that another day or time counts as news. */
    private fun jobs(db: Db, me: User): Map<String, String> = db.requests.values.filter { it.status == RequestStatus.PLACED && me.isAssigned(it) }
        .associateBy { r -> db.job(r.id).let { "${r.id}|${it.date ?: ""}|${it.time ?: ""}" } }.mapValues { it.value.id }

    private fun announceJobs(db: Db, me: User) {
        // Nothing is remembered yet after an update: the jobs of that moment are not news.
        val told = prefs.getStringSet(JOBS, null) ?: return
        val knownIds = told.map { it.substringBefore('|') }.toSet()
        // Technicians plan visits themselves too, and need no news of that.
        val fresh = jobs(db, me).filter { (key, id) -> key !in told && !(id in knownIds && db.job(id).by == me.username) }
        if (fresh.isEmpty() || !allowed) return
        manager.createNotificationChannel(NotificationChannel(JOB_CHANNEL, "New jobs", NotificationManager.IMPORTANCE_HIGH))
        for (id in fresh.values) {
            val r = db.requests.getValue(id)
            val customer = db.customers[r.customerId]
            val lines = listOfNotNull(db.product(r), r.details.ifBlank { null }, customer?.address?.ifBlank { null }, visitWhen(db.job(id))?.let { "Visit: $it" })
            manager.notify(
                id, 2,
                NotificationCompat.Builder(context, JOB_CHANNEL).setSmallIcon(R.drawable.ic_build)
                    .setContentTitle((if (id in knownIds) "Visit changed: " else "New job: ") + (customer?.name ?: ""))
                    .setContentText(lines.first()).setStyle(NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n")))
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setContentIntent(open("request/$id")).build(),
            )
        }
    }

    private fun open(page: String): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).putExtra(OPEN_PAGE, page).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(context, page.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** The day's figures for owners, once each evening. */
    fun announceClosing(db: Db, me: User, today: LocalDate = LocalDate.now(), now: LocalTime = LocalTime.now()) {
        if (!me.can(Action.SEE_REPORTS) || now < CLOSING || prefs.getString(CLOSED, null) == "$today" || !allowed) return
        prefs.edit().putString(CLOSED, "$today").apply()
        val c = db.closing(today, today)
        manager.createNotificationChannel(NotificationChannel(REPORT_CHANNEL, "Daily closing", NotificationManager.IMPORTANCE_DEFAULT))
        val text = "Sales ${rupees(c.salesPaise)}, received ${rupees(c.receivedPaise)}. ${c.jobsDone} jobs done, ${c.jobsOpen} open."
        manager.notify(
            "closing", 3,
            NotificationCompat.Builder(context, REPORT_CHANNEL).setSmallIcon(R.drawable.ic_bar_chart).setContentTitle("Daily closing").setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setAutoCancel(true)
                .setContentIntent(open("report/DAILY")).build(),
        )
    }

    fun announce(db: Db, me: User) {
        announceJobs(db, me)
        val told = prefs.getStringSet(TOLD, null).orEmpty()
        val waiting = db.unreadMessages(me.username)
        val senders = waiting.filter { it.id !in told }.map { it.from }.toSet()
        remember(db, me)
        if (senders.isEmpty() || !allowed) return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Messages", NotificationManager.IMPORTANCE_HIGH))
        for (from in senders) {
            val texts = waiting.filter { it.from == from }.map { it.text }
            manager.notify(
                from, 1,
                NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_chat).setContentTitle(db.personName(from, me))
                    .setContentText(texts.last()).setStyle(NotificationCompat.BigTextStyle().bigText(texts.takeLast(5).joinToString("\n")))
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setContentIntent(open("chat/$from"))
                    .build(),
            )
        }
    }

    private fun remember(db: Db, me: User) =
        prefs.edit().putStringSet(TOLD, db.unreadMessages(me.username).map { it.id }.toSet()).putStringSet(JOBS, jobs(db, me).keys.toSet()).apply()

    companion object {
        const val OPEN_PAGE = "page"
        private const val CHANNEL = "messages"
        private const val TOLD = "told"
        private const val JOB_CHANNEL = "jobs"
        private const val JOBS = "jobs"
        private const val REPORT_CHANNEL = "reports"
        private const val CLOSED = "closed"
        private val CLOSING: LocalTime = LocalTime.of(20, 0)
    }
}
