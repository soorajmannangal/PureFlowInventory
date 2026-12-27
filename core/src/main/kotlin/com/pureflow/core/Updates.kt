package com.pureflow.core

import java.io.File
import java.io.IOException
import java.security.DigestInputStream
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** The version.json that tools/release.sh puts next to the APK on the "releases" branch. */
@Serializable
data class Release(val versionCode: Int, val versionName: String, val file: String, val sha256: String, val notes: String = "")

/** Reads new versions from the public app repository, so it needs no key. */
class UpdateSource(
    private val base: String = "https://raw.githubusercontent.com/soorajmannangal/PureFlowInventory/releases",
    private val client: OkHttpClient = GitHubRemote.defaultClient,
) {
    /** The newest version, or null when [installed] is already it. */
    fun newerThan(installed: Int): Release? = get("version.json") { r ->
        try {
            PrettyJson.decodeFromString(Release.serializer(), r.body.string())
        } catch (e: IllegalArgumentException) {
            throw IOException("The update information could not be read", e)
        }
    }.takeIf { it.versionCode > installed }

    /** Downloads the APK to [target], and refuses it unless it is exactly the file that was published. */
    fun download(release: Release, target: File, onProgress: (percent: Int) -> Unit) = get(release.file) { r ->
        val total = r.body.contentLength()
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(r.body.byteStream(), digest).use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    output.write(buffer, 0, n)
                    done += n
                    if (total > 0) onProgress((done * 100 / total).toInt())
                }
            }
        }
        if (digest.digest().joinToString("") { "%02x".format(it) } != release.sha256.lowercase()) {
            target.delete()
            throw IOException("The download was damaged")
        }
    }

    private fun <T> get(path: String, read: (Response) -> T): T =
        client.newCall(Request.Builder().url("$base/$path").build()).execute().use {
            if (!it.isSuccessful) throw IOException("No update found (${it.code})")
            read(it)
        }
}
