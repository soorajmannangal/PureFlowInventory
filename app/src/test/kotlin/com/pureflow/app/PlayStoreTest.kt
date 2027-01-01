package com.pureflow.app

import android.content.Intent
import androidx.core.content.IntentCompat
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlayStoreTest {
    @Test fun `phones from Play and from GitHub count versions the same way`() {
        assertEquals(23, PlayStore.commonCode(23))
        assertEquals(23, PlayStore.commonCode(1023))
    }

    @Test fun `each build passes on its own link`() {
        assertTrue(PlayStore.appLink(fromPlay = true).startsWith("https://play.google.com/"))
        assertTrue(PlayStore.appLink(fromPlay = false).endsWith("/releases/PureFlow.apk"))
        val send = IntentCompat.getParcelableExtra(PlayStore.share(), Intent.EXTRA_INTENT, Intent::class.java)!!
        assertTrue(PlayStore.appLink(fromPlay = true) in send.getStringExtra(Intent.EXTRA_TEXT)!!)
    }
}
