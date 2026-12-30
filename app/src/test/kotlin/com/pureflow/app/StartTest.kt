package com.pureflow.app

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.core.content.IntentCompat
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Starts the real app, as on a new phone. */
@RunWith(RobolectricTestRunner::class)
class StartTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun `sharing offers a readable copy of the installed app`() {
        val app = rule.activity
        val installed = java.io.File.createTempFile("base", ".apk").apply { writeBytes(ByteArray(5000) { it.toByte() }) }
        app.applicationInfo.sourceDir = installed.path
        val chooser = ShareApp.prepare(app, "9.9.9")
        val send = IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java)!!
        val uri = IntentCompat.getParcelableExtra(send, Intent.EXTRA_STREAM, Uri::class.java)!!
        assertEquals("PureFlow-9.9.9.apk", uri.lastPathSegment)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
        assertContentEquals(installed.readBytes(), app.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
    }

    @Test fun `a new phone asks for a setup code and refuses a wrong one`() {
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Scan setup code").fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasSetTextAction()).performTextInput("hello")
        rule.onNodeWithText("Use typed code").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("no setup code in it", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }
}
