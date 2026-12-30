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
    /** "account/name". */
    val repo: String

    /** Returns [known] itself when nothing has changed. */
    fun pull(known: Snapshot?): Snapshot

    /** Saves [changes], where a null text removes the file, as one commit on top of [base], or throws [ConflictException] if someone saved first. */
    fun commit(base: Snapshot, changes: Map<String, String?>, message: String, author: String): Snapshot

    /** Uploads base64 JPEGs by photo id. Uploading one again does no harm. */
    fun savePhotos(photos: Map<String, String>) {}

    /** Null when the photo has not arrived yet. */
    fun photo(id: String): String? = null
}

/** One night's state of a backup repository. */
data class Version(val commit: String, val at: Instant)

/** One save, as GitHub's history recorded it. */
data class Save(val at: Instant, val by: String, val what: String, /** The engineering admin, if they did this while working as [by]. */ val helper: String? = null) {
    /** Who really held the phone. */
    val doneBy: String get() = helper ?: by

    /** False for phone reports and messages, which say nothing about the shop's work. */
    val isWork: Boolean get() = what !in setOf(CheckIn.SUMMARY, SendMessage.SUMMARY, ReadMessages.SUMMARY, Move.COPY, Move.MOVE, Move.NEW_KEY, Backups.RESTORE)

    companion object { const val HELPER = "Done by: " }
}

/** [left] of [limit] requests remain this hour, shared by every phone. */
data class Usage(val left: Int, val limit: Int, val sizeKb: Int)

class ConflictException : Exception("Someone else saved first")

/** A failure the user has to act on; retrying alone will not fix it. */
class AccessException(message: String) : Exception(message)

class GitHubRemote(
    override val repo: String,
    val branch: String,
    val token: String,
    private val api: String = "https://api.github.com",
    private val client: OkHttpClient = defaultClient,
) : Remote {
    val address get() = Address(repo, branch, token)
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
        val tree = batches(changes).fold(base.tree) { tree, batch ->
            postJson("/git/trees", buildJsonObject {
                put("base_tree", tree)
                put("tree", buildJsonArray {
                    for ((path, text) in batch) add(buildJsonObject {
                        put("path", path); put("mode", "100644"); put("type", "blob")
                        if (text == null) put("sha", JsonNull) else put("content", text)
                    })
                })
            }).text("sha")
        }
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

    /** A copy of the whole shop is too large for one request. An ordinary save always fits in one. */
    private fun batches(changes: Map<String, String?>): List<List<Map.Entry<String, String?>>> {
        val result = mutableListOf(mutableListOf<Map.Entry<String, String?>>())
        var size = 0
        for (change in changes.entries) {
            val length = change.value?.length ?: 0
            if (result.last().isNotEmpty() && (size + length > MAX_BATCH_CHARS || result.last().size >= MAX_BATCH_FILES)) {
                result += mutableListOf<Map.Entry<String, String?>>()
                size = 0
            }
            result.last() += change
            size += length
        }
        return result
    }

    // Photos live on a branch of their own. The data branch stays small, and phones fetch a photo only to show it.

    override fun savePhotos(photos: Map<String, String>) {
        if (photos.isEmpty()) return
        for (attempt in 1..PHOTO_ATTEMPTS) {
            val head = photoHead()
            var tree = head?.let { getJson("/git/commits/$it").obj("tree").text("sha") }
            for (batch in batches(photos)) tree = postJson("/git/trees", buildJsonObject {
                if (tree != null) put("base_tree", tree)
                put("tree", buildJsonArray {
                    for ((id, text) in batch) add(buildJsonObject { put("path", photoPath(id)); put("mode", "100644"); put("type", "blob"); put("content", text) })
                })
            }).text("sha")
            val commit = postJson("/git/commits", buildJsonObject {
                put("message", "Add photos")
                put("tree", tree)
                put("parents", JsonArray(listOfNotNull(head).map(::JsonPrimitive)))
                put("author", buildJsonObject { put("name", "PureFlow"); put("email", "photos@pureflow.invalid") })
            }).text("sha")
            val move = if (head == null) request("/git/refs").post(buildJsonObject { put("ref", "refs/heads/$PHOTOS"); put("sha", commit) }.body())
            else request("/git/refs/heads/$PHOTOS").patch(buildJsonObject { put("sha", commit); put("force", false) }.body())
            val saved = call(move.build()).use { r -> if (r.code == 409 || r.code == 422) false else { check(r); true } }
            if (saved) return
        }
        throw IOException("Several phones are sending photos. This is tried again shortly")
    }

    override fun photo(id: String): String? =
        call(request("/contents/${photoPath(id)}?ref=$PHOTOS").header("Accept", "application/vnd.github.raw+json").build()).use { r ->
            if (r.code == 404) return null
            check(r)
            r.body.string()
        }

    private fun photoPath(id: String) = "photos/$id.txt"

    private fun photoHead(): String? = call(request("/git/ref/heads/$PHOTOS").build()).use { r ->
        if (r.code == 404 || r.code == 409) return null
        check(r)
        parse(r).obj("object").text("sha")
    }

    /** Photo ids with the id git gives each file. */
    private fun photoList(): Map<String, String> {
        val head = photoHead() ?: return emptyMap()
        return getJson("/git/trees/$head?recursive=1").getValue("tree").jsonArray.map { it.jsonObject }
            .filter { it.text("type") == "blob" && it.text("path").startsWith("photos/") }
            .associate { it.text("path").removePrefix("photos/").removeSuffix(".txt") to it.text("sha") }
    }

    /** Copies the photos [target] does not have yet. */
    fun copyPhotosTo(target: GitHubRemote) {
        val missing = photoList() - target.photoList().keys
        val waiting = mutableMapOf<String, String>()
        fun add(id: String, text: String) {
            waiting[id] = text
            if (waiting.values.sumOf { it.length } > MAX_BATCH_CHARS) { target.savePhotos(waiting); waiting.clear() }
        }
        if (missing.size <= MAX_SINGLE_DOWNLOADS) for ((id, sha) in missing) add(id, blob(sha))
        else eachFile(PHOTOS) { path, read -> path.removePrefix("photos/").removeSuffix(".txt").let { if (it in missing) add(it, read()) } }
        target.savePhotos(waiting)
    }

    /** The states this repository has been in, newest first. */
    fun versions(): List<Version> = call(request("/commits?sha=$branch&per_page=60").build()).use { r ->
        check(r)
        PrettyJson.parseToJsonElement(r.body.string()).jsonArray.map { it.jsonObject }
            .filter { it.obj("commit").text("message").startsWith(Backups.MESSAGE) }
            .map { Version(it.text("sha"), Instant.parse(it.obj("commit").obj("author").text("date"))) }
    }

    fun filesAt(version: Version): Map<String, String> = downloadAll(version.commit)

    fun messageOf(commit: String): String = getJson("/git/commits/$commit").text("message")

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
                val message = commit.text("message").lines()
                add(Save(Instant.parse(author.text("date")), by, message.first().removeSuffix(" ($by)"), message.drop(1).firstOrNull { it.startsWith(Save.HELPER) }?.removePrefix(Save.HELPER)?.trim()))
            }
            if (batch.size < 100) break
        }
    }

    fun usage(): Usage {
        val limits = call(request("").url("$api/rate_limit").build()).use { check(it); parse(it) }.obj("resources").obj("core")
        return Usage(limits.text("remaining").toInt(), limits.text("limit").toInt(), getJson("").text("size").toInt())
    }

    fun volume(): OnlineVolume {
        val photos = photoHead()?.let { head -> getJson("/git/trees/$head?recursive=1").getValue("tree").jsonArray.map { it.jsonObject }.filter { it.text("type") == "blob" && it.text("path").startsWith("photos/") } }.orEmpty()
        return OnlineVolume(photos.size, photos.sumOf { it.text("size").toLong() }, getJson("").text("size").toInt())
    }

    private fun head(knownCommit: String?): String {
        val request = request("/git/ref/heads/$branch")
        val usable = etag.takeIf { etagCommit != null && etagCommit == knownCommit }
        if (usable != null) request.header("If-None-Match", usable)
        call(request.build()).use { r ->
            if (r.code == 304) return knownCommit!!
            if (r.code == 409) throw AccessException("The shop's data has not been set up yet")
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

    private fun downloadAll(commit: String): Map<String, String> = buildMap { eachFile(commit) { path, read -> if (isData(path)) put(path, read()) } }

    private fun eachFile(commit: String, use: (path: String, read: () -> String) -> Unit) = call(request("/zipball/$commit").build()).use { r ->
        check(r)
        ZipInputStream(r.body.byteStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory) use(entry.name.substringAfter('/')) { zip.readBytes().decodeToString() }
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
            limited || r.code >= 500 -> IOException("The data storage is busy. Saving will be tried again shortly")
            r.code == 403 || r.code == 404 -> AccessException("This phone's key cannot open the shop's data")
            else -> IOException("GitHub refused the request (${r.code})")
        }
    }

    private fun JsonObject.body() = toString().toRequestBody(JSON)
    private fun JsonObject.obj(key: String): JsonObject = getValue(key).jsonObject
    private fun JsonObject.text(key: String): String = getValue(key).jsonPrimitive.content

    companion object {
        /** Beyond this many changed files, one zip download is cheaper than one request per file. */
        private const val MAX_SINGLE_DOWNLOADS = 20

        private const val MAX_BATCH_CHARS = 2_000_000
        const val PHOTOS = "photos"
        private const val PHOTO_ATTEMPTS = 5
        private const val MAX_BATCH_FILES = 200

        /**
         * Checks a repository the engineering admin has just entered, and starts it if it is still empty.
         * Throws [AccessException] saying what to correct.
         */
        fun connect(repo: String, token: String, api: String = "https://api.github.com", client: OkHttpClient = defaultClient): GitHubRemote {
            val probe = GitHubRemote(repo, "", token, api, client)
            val info = probe.call(probe.request("").build()).use { r ->
                when (r.code) {
                    401 -> throw AccessException("GitHub does not accept this key. Copy it again, or make a new one")
                    403, 404 -> if (r.header("x-ratelimit-remaining") != "0") throw AccessException("This key cannot open $repo. Check the name, and that the key was made for this repository")
                }
                probe.check(r)
                probe.parse(r)
            }
            if (!info.getValue("private").jsonPrimitive.boolean) throw AccessException("$repo is public, so anyone could read the shop's data. Make it private first")
            val branch = info.getValue("default_branch").jsonPrimitive.content
            val remote = GitHubRemote(info.getValue("full_name").jsonPrimitive.content, branch, token, api, client)
            val started = remote.call(remote.request("/git/ref/heads/$branch").build()).use { r ->
                if (r.code != 404 && r.code != 409) remote.check(r)
                r.isSuccessful
            }
            // Either request also proves that the key may save. GitHub refuses the second one in an empty repository.
            val test = if (started) remote.request("/git/blobs").post(buildJsonObject { put("content", "PureFlow") }.toString().toRequestBody(JSON))
            else remote.request("/contents/README.md").put(buildJsonObject {
                put("message", "Start")
                put("content", Base64.getEncoder().encodeToString("# PureFlow data\n\nThe PureFlow app's live data. Keep this repository private, and do not edit it by hand.\n".encodeToByteArray()))
            }.toString().toRequestBody(JSON))
            remote.call(test.build()).use { r ->
                if (r.code == 403 || r.code == 404) throw AccessException("This key can read $repo but not save to it. It needs Contents: Read and write")
                remote.check(r)
            }
            return remote
        }

        private val JSON = "application/json".toMediaType()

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
