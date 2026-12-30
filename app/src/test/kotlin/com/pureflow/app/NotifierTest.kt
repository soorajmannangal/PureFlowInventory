package com.pureflow.app

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.core.app.NotificationCompat
import com.pureflow.core.*
import kotlin.test.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class NotifierTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val shown = shadowOf(app.getSystemService(NotificationManager::class.java))
    private val notifier = Notifier(app)
    private val kiran = User("kiran", "Kiran", Role.TECHNICIAN)
    private var db = Db(listOf(kiran, User("anu", "Anu", Role.OWNER), User("dev", "Dev", Role.OWNER, admin = true)).associate { Folders.users.write(it) })
    private fun send(id: String, from: String) { val op = SendMessage(id, from, nowIso(), "kiran", "Text $id"); db = db.with(op.apply(db)) }

    @Test fun `each message is announced once, and never after it was seen`() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        send("a", "anu"); send("b", "dev"); notifier.announce(db, kiran)
        assertEquals(setOf("Anu", "PureFlow support"), shown.allNotifications.map { it.extras.getString(NotificationCompat.EXTRA_TITLE) }.toSet())
        notifier.seen(db, kiran); assertEquals(0, shown.size())
        notifier.announce(db, kiran); assertEquals(0, shown.size())
        send("c", "anu"); notifier.announce(db, kiran); assertEquals(1, shown.size())
    }

    @Test fun `nothing is shown without permission`() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        send("a", "anu"); notifier.announce(db, kiran); assertEquals(0, shown.size())
    }

    @Test fun `new and changed jobs are announced once, and not the ones from before`() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val me = User("kiran", "Kiran", Role.TECHNICIAN, technicianId = "t"); val at = nowIso()
        db = db.with(listOf(Folders.users.write(me), Folders.technicians.write(Technician("t", "Kiran")), Folders.brands.write(Brand("b", "Kent")), Folders.models.write(Model("m", "b", "UV")), Folders.customers.write(Customer("c", "Asha", "9847012345"))).toMap())
        fun job(id: String) { db = db.with(CreateRequest(id, "anu", at, "c", null, "b", "m", "Leak", false, "2026-12-30", "t").apply(db)) }
        job("r1"); notifier.announce(db, me); assertEquals(0, shown.size())
        job("r2"); notifier.announce(db, me); notifier.announce(db, me)
        assertEquals(listOf("New job: Asha"), shown.allNotifications.map { it.extras.getString(NotificationCompat.EXTRA_TITLE) })
        db = db.with(UpdateJob("u", "anu", at, "r1", "2026-12-31", "10:00", JobStatus.WAITING).apply(db)); notifier.announce(db, me); assertEquals(2, shown.size())
        db = db.with(UpdateJob("v", "kiran", at, "r1", "2026-12-31", "12:00", JobStatus.WAITING).apply(db)); notifier.announce(db, me); assertEquals(2, shown.size())
    }

    @Test fun `owners get the closing once in the evening`() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val day = java.time.LocalDate.of(2026, 12, 30); val anu = db.users.getValue("anu"); val night = java.time.LocalTime.of(20, 5)
        notifier.announceClosing(db, anu, day, java.time.LocalTime.of(19, 59)); notifier.announceClosing(db, kiran, day, night); assertEquals(0, shown.size())
        notifier.announceClosing(db, anu, day, night); assertEquals(1, shown.size()); shown.setNotificationsEnabled(true); app.getSystemService(NotificationManager::class.java).cancelAll()
        notifier.announceClosing(db, anu, day, night); assertEquals(0, shown.size())
    }

    @Test fun `a backup kept on the phone can be read again`() {
        val files = Backups.of(db.files); Backup.keep(app, files, "2026-12-01"); repeat(12) { Backup.keep(app, files, "2026-12-${it + 10}") }
        assertEquals(10, Backup.kept(app).size); assertEquals(files, Backup.kept(app).first().inputStream().use(Backup::read)); assertFailsWith<java.io.IOException> { Backup.read("x".byteInputStream()) }
    }
}
