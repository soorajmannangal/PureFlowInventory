package com.pureflow.core

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** The version.json that tools/release.sh puts next to the APK on the "releases" branch. */
@Serializable
data class Release(val versionCode: Int, val versionName: String, val file: String, val sha256: String, val notes: String = "")

/** Always the newest APK, for people who do not have the app yet. */
const val DOWNLOAD_LINK = "https://raw.githubusercontent.com/soorajmannangal/PureFlowInventory/releases/PureFlow.apk"

/** Reads new versions from the public app repository, so it needs no key. */
class UpdateSource(
    private val base: String = "https://raw.githubusercontent.com/soorajmannangal/PureFlowInventory/releases",
    private val client: OkHttpClient = GitHubRemote.defaultClient,
) {
    /** The newest version, or null when [installed] is already it. */
    fun newerThan(installed: Int): Release? = latest().takeIf { it.versionCode > installed }

    fun latest(): Release = get("version.json") { r ->
        try {
            PrettyJson.decodeFromString(Release.serializer(), r.body.string())
        } catch (e: IllegalArgumentException) {
            throw IOException("The update information could not be read", e)
        }
    }

    /**
     * Downloads the APK to [target], and refuses it unless it is exactly the file that was published.
     * When a weak connection breaks off, it continues where it stopped, for up to [attempts] tries.
     */
    fun download(release: Release, target: File, attempts: Int = 5, onProgress: (percent: Int) -> Unit) {
        target.delete()
        for (attempt in 1..attempts) {
            try {
                fetch(release, target, onProgress)
                break
            } catch (e: IOException) {
                if (attempt == attempts) throw e
                Thread.sleep(attempt * 500L)
            }
        }
        val digest = MessageDigest.getInstance("SHA-256")
        target.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            generateSequence { input.read(buffer).takeIf { it >= 0 } }.forEach { digest.update(buffer, 0, it) }
        }
        if (digest.digest().joinToString("") { "%02x".format(it) } != release.sha256.lowercase()) {
            target.delete()
            throw IOException("The download was damaged")
        }
    }

    private fun fetch(release: Release, target: File, onProgress: (percent: Int) -> Unit) {
        val have = target.length()
        get(release.file, from = have) { r ->
            val resumed = r.code == 206
            var done = if (resumed) have else 0L
            val total = r.body.contentLength().let { if (it < 0) it else it + done }
            FileOutputStream(target, resumed).use { output ->
                val input = r.body.byteStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    output.write(buffer, 0, n)
                    done += n
                    if (total > 0) onProgress((done * 100 / total).toInt())
                }
            }
        }
    }

    private fun <T> get(path: String, from: Long = 0, read: (Response) -> T): T =
        client.newCall(Request.Builder().url("$base/$path").apply { if (from > 0) header("Range", "bytes=$from-") }.build()).execute().use {
            if (!it.isSuccessful) throw IOException("No update found (${it.code})")
            read(it)
        }
}
