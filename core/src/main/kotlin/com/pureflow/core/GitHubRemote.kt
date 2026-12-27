package com.pureflow.core

import java.io.IOException
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** Everything the phone knows about the data repository at one commit. */
@Serializable
data class Snapshot(val commit: String, val tree: String, val files: Map<String, String>)

interface Remote {
    /** Returns [known] itself when nothing has changed. */
    fun pull(known: Snapshot?): Snapshot

    /** Saves [changes], where a null text removes the file, as one commit on top of [base], or throws [ConflictException] if someone saved first. */
    fun commit(base: Snapshot, changes: Map<String, String?>, message: String, author: String): Snapshot
}

/** One save, as GitHub's history recorded it. */
data class Save(val at: Instant, val by: String, val what: String) {
    /** False for phone reports and messages, which say nothing about the shop's work. */
    val isWork: Boolean get() = what !in setOf(CheckIn.SUMMARY, SendMessage.SUMMARY, ReadMessages.SUMMARY)
}

/** [left] of [limit] requests remain this hour, shared by every phone. */
data class Usage(val left: Int, val limit: Int, val sizeKb: Int)

class ConflictException : Exception("Someone else saved first")

/** A failure the user has to act on; retrying alone will not fix it. */
class AccessException(message: String) : Exception(message)

class GitHubRemote(
    private val repo: String,
    private val branch: String,
    private val token: String,
    private val api: String = "https://api.github.com",
    private val client: OkHttpClient = defaultClient,
) : Remote {
    private var etag: String? = null
    private var etagCommit: String? = null

    override fun pull(known: Snapshot?): Snapshot {
        val head = head(known?.commit)
        if (known != null && head == known.commit) return known
        val treeSha = getJson("/git/commits/$head").obj("tree").text("sha")
        val listing = getJson("/git/trees/$treeSha?recursive=1")
        val entries = listing.getValue("tree").jsonArray.map { it.jsonObject }
            .filter { it.text("type") == "blob" && isData(it.text("path")) }
            .associate { it.text("path") to it.text("sha") }
        val have = known?.files.orEmpty()
        val missing = entries.filter { (path, sha) -> have[path]?.let(::blobSha) != sha }
        val truncated = listing["truncated"]?.jsonPrimitive?.boolean == true
        if (truncated || missing.size > MAX_SINGLE_DOWNLOADS) return Snapshot(head, treeSha, downloadAll(head))
        return Snapshot(head, treeSha, entries.mapValues { (path, sha) -> if (path in missing) blob(sha) else have.getValue(path) })
    }

    override fun commit(base: Snapshot, changes: Map<String, String?>, message: String, author: String): Snapshot {
        val tree = postJson("/git/trees", buildJsonObject {
            put("base_tree", base.tree)
            put("tree", buildJsonArray {
                for ((path, text) in changes) add(buildJsonObject {
                    put("path", path); put("mode", "100644"); put("type", "blob")
                    if (text == null) put("sha", JsonNull) else put("content", text)
                })
            })
        }).text("sha")
        val commit = postJson("/git/commits", buildJsonObject {
            put("message", message)
            put("tree", tree)
            put("parents", JsonArray(listOf(JsonPrimitive(base.commit))))
            put("author", buildJsonObject { put("name", author); put("email", "$author@pureflow.invalid") })
        }).text("sha")
        // force=false makes GitHub refuse the update unless our commit directly follows the current one.
        val body = buildJsonObject { put("sha", commit); put("force", false) }
        call(request("/git/refs/heads/$branch").patch(body.body()).build()).use { r ->
            if (r.code == 409 || r.code == 422) throw ConflictException()
            check(r)
        }
        return Snapshot(commit, tree, base.files.changedBy(changes))
    }

    /** Every save since [since], newest first. Reads at most 500. */
    fun history(since: Instant): List<Save> = buildList {
        for (page in 1..5) {
            val batch = call(request("/commits?sha=$branch&since=$since&per_page=100&page=$page").build()).use {
                check(it)
                PrettyJson.parseToJsonElement(it.body.string()).jsonArray
            }
            for (entry in batch) {
                val commit = entry.jsonObject.obj("commit")
                val author = commit.obj("author")
                val by = author.text("name")
                add(Save(Instant.parse(author.text("date")), by, commit.text("message").lineSequence().first().removeSuffix(" ($by)")))
            }
            if (batch.size < 100) break
        }
    }

    fun usage(): Usage {
        val limits = call(request("").url("$api/rate_limit").build()).use { check(it); parse(it) }.obj("resources").obj("core")
        return Usage(limits.text("remaining").toInt(), limits.text("limit").toInt(), getJson("").text("size").toInt())
    }

    private fun head(knownCommit: String?): String {
        val request = request("/git/ref/heads/$branch")
        val usable = etag.takeIf { etagCommit != null && etagCommit == knownCommit }
        if (usable != null) request.header("If-None-Match", usable)
        call(request.build()).use { r ->
            if (r.code == 304) return knownCommit!!
            if (r.code == 409) throw AccessException("The data repository is empty. It has to be set up first")
            check(r)
            val sha = parse(r).obj("object").text("sha")
            etag = r.header("ETag")
            etagCommit = sha
            return sha
        }
    }

    private fun blob(sha: String): String {
        val content = getJson("/git/blobs/$sha").text("content")
        return Base64.getMimeDecoder().decode(content).decodeToString()
    }

    private fun downloadAll(commit: String): Map<String, String> =
        call(request("/zipball/$commit").build()).use { r ->
            check(r)
            buildMap {
                ZipInputStream(r.body.byteStream()).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        val path = entry.name.substringAfter('/')
                        if (!entry.isDirectory && isData(path)) put(path, zip.readBytes().decodeToString())
                    }
                }
            }
        }

    private fun isData(path: String) = path.endsWith(".json") && (path.startsWith("data/") || path.startsWith("users/"))

    private fun request(path: String) = Request.Builder().url("$api/repos/$repo$path")
        .header("Authorization", "Bearer $token")
        .header("Accept", "application/vnd.github+json")
        .header("X-GitHub-Api-Version", "2022-11-28")
        .header("User-Agent", "PureFlow-Android")

    private fun getJson(path: String): JsonObject = call(request(path).build()).use { check(it); parse(it) }
    private fun postJson(path: String, body: JsonObject): JsonObject =
        call(request(path).post(body.body()).build()).use { check(it); parse(it) }

    private fun call(request: Request): Response = client.newCall(request).execute()

    private fun parse(r: Response): JsonObject = try {
        PrettyJson.parseToJsonElement(r.body.string()).jsonObject
    } catch (e: IllegalArgumentException) {
        throw IOException("GitHub sent an unexpected reply", e)
    }

    private fun check(r: Response) {
        if (r.isSuccessful) return
        val limited = r.code == 429 || r.header("x-ratelimit-remaining") == "0" || r.header("retry-after") != null
        throw when {
            r.code == 401 -> AccessException("This phone's key no longer works. Ask the owner for a new setup code")
            limited || r.code >= 500 -> IOException("GitHub is busy. Saving will be tried again shortly")
            r.code == 403 || r.code == 404 -> AccessException("This phone's key cannot open the data repository")
            else -> IOException("GitHub refused the request (${r.code})")
        }
    }

    private fun JsonObject.body() = toString().toRequestBody("application/json".toMediaType())
    private fun JsonObject.obj(key: String): JsonObject = getValue(key).jsonObject
    private fun JsonObject.text(key: String): String = getValue(key).jsonPrimitive.content

    companion object {
        /** Beyond this many changed files, one zip download is cheaper than one request per file. */
        private const val MAX_SINGLE_DOWNLOADS = 20

        val defaultClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()

        /** The id git gives a file, so unchanged files are recognised without downloading them. */
        fun blobSha(text: String): String {
            val bytes = text.encodeToByteArray()
            val digest = MessageDigest.getInstance("SHA-1")
            digest.update("blob ${bytes.size}\u0000".encodeToByteArray())
            return digest.digest(bytes).joinToString("") { "%02x".format(it) }
        }
    }
}
