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
}
