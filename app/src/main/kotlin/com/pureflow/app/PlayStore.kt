package com.pureflow.app

import android.content.Context
import android.content.Intent
import com.pureflow.core.DOWNLOAD_LINK

/** True in the "play" build, which Google Play updates. The other builds look for updates on GitHub. */
val FROM_PLAY = BuildConfig.BUILD_TYPE == "play"

/** Where invited testers join and install. It works only for the Google accounts on the tester list in Play Console. */
private const val TESTER_LINK = "https://play.google.com/apps/testing/com.pureflow.app"

object PlayStore {
    /** The play build's version codes are this much above the same GitHub version, so that Play can replace that one. */
    const val CODES_ABOVE = 1000

    /** For people who do not have the app yet. */
    fun appLink(fromPlay: Boolean = FROM_PLAY) = if (fromPlay) TESTER_LINK else DOWNLOAD_LINK

    /** The version code as GitHub counts it, so that the phones of both builds can be compared. */
    fun commonCode(installed: Long): Int = (if (installed > CODES_ABOVE) installed - CODES_ABOVE else installed).toInt()

    fun page(context: Context) = "https://play.google.com/store/apps/details?id=${context.packageName}"

    /** A link, because the copy on a phone that Play installed is in parts and cannot be passed on. */
    fun share(): Intent =
        Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Install PureFlow: ${appLink(true)}"), "Share PureFlow")
}
