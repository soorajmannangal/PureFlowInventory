package com.pureflow.core

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.util.Base64
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.*

/**
 * Serves the few GitHub endpoints the app uses from a real bare git repository, so blob ids, trees
 * and the fast-forward check are git's own and not this test's idea of them.
 */
class FakeGitHub(private val dir: File, seed: Map<String, String>?, private val name: String = "o/data", private val token: String = "token") : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val pool = Executors.newFixedThreadPool(8)
    val url get() = "http://127.0.0.1:${server.address.port}"
    val calls = java.util.Collections.synchronizedList(mutableListOf<String>())

    /** Runs just before the branch is moved; used to make another phone win the race. */
    @Volatile var beforeRefUpdate: (() -> Unit)? = null
    @Volatile var dropReplyAfterRefUpdate = false
    @Volatile var status: Int? = null

    init {
        git("init", "-q", "--bare")
        if (seed != null) start(seed)
        server.executor = pool
        server.createContext("/") { x -> try { handle(x) } catch (e: Exception) { e.printStackTrace(); x.close() } }
        server.start()
    }

    @Volatile var public = false
    @Volatile var readOnly = false
    @Volatile var refuseRefUpdate = false
    @Volatile var extraToken: String? = null

    private fun start(files: Map<String, String>) = git("update-ref", "refs/heads/main", git("commit-tree", writeTree(null, files), "-m", "seed"))
    fun remote() = GitHubRemote(name, "main", token, url)
    fun log(): List<String> = git("log", "--format=%an|%s", "main").lines()
    override fun close() { server.stop(0); pool.shutdownNow() }

    private fun handle(x: HttpExchange) {
        val path = x.requestURI.path.removePrefix("/repos/$name")
        calls += "${x.requestMethod} $path"
        status?.let { return reply(x, it, "{}") }
        if (x.requestHeaders.getFirst("Authorization") !in listOf("Bearer $token", "Bearer $extraToken")) return reply(x, 401, "{}")
        if (readOnly && x.requestMethod != "GET") return reply(x, 403, "{}")
        val body = x.requestBody.readBytes().decodeToString().ifEmpty { "{}" }.let { Json.parseToJsonElement(it).jsonObject }
        fun JsonObject.s(k: String) = getValue(k).jsonPrimitive.content
        when {
            path == "/git/ref/heads/main" && run("rev-parse", "--verify", "-q", "main") != 0 -> reply(x, 409, "{}")
            path == "/git/ref/heads/photos" -> if (run("rev-parse", "--verify", "-q", "refs/heads/photos") != 0) reply(x, 404, "{}") else reply(x, 200, """{"object":{"sha":"${git("rev-parse", "refs/heads/photos")}"}}""")
            path == "/git/refs" -> { git("update-ref", body.s("ref"), body.s("sha")); reply(x, 201, "{}") }
            path.startsWith("/contents/photos/") -> {
                val place = "refs/heads/photos:" + path.removePrefix("/contents/")
                if (run("cat-file", "-e", place) != 0) reply(x, 404, "{}") else reply(x, 200, gitBytes(null, "cat-file", "blob", place).decodeToString())
            }
            path == "/contents/README.md" -> { start(mapOf("README.md" to Base64.getDecoder().decode(body.s("content")).decodeToString())); reply(x, 201, "{}") }
            path == "/git/blobs" -> reply(x, 201, "{}")
            path == "/git/ref/heads/main" -> {
                val sha = git("rev-parse", "main")
                x.responseHeaders.add("ETag", "\"$sha\"")
                if (x.requestHeaders.getFirst("If-None-Match") == "\"$sha\"") { x.sendResponseHeaders(304, -1); x.close() }
                else reply(x, 200, """{"object":{"sha":"$sha"}}""")
            }
            x.requestMethod == "GET" && path.startsWith("/git/commits/") ->
                reply(x, 200, buildJsonObject {
                    put("message", git("log", "-1", "--format=%s", path.substringAfterLast('/')))
                    put("tree", buildJsonObject { put("sha", git("rev-parse", path.substringAfterLast('/') + "^{tree}")) })
                }.toString())
            x.requestMethod == "GET" && path.startsWith("/git/trees/") -> {
                val rows = git("ls-tree", "-r", "-l", path.substringAfterLast('/')).lines().filter { it.isNotBlank() }.map {
                    val (meta, p) = it.split("\t"); """{"path":"$p","type":"blob","sha":"${meta.split(" ")[2]}","size":${meta.substringAfterLast(" ")}}"""
                }
                reply(x, 200, """{"truncated":false,"tree":[${rows.joinToString(",")}]}""")
            }
            path.startsWith("/git/blobs/") -> {
                val raw = gitBytes(null, "cat-file", "blob", path.substringAfterLast('/'))
                reply(x, 200, buildJsonObject { put("content", Base64.getMimeEncoder().encodeToString(raw)) }.toString())
            }
            path.startsWith("/zipball/") -> {
                val out = ByteArrayOutputStream()
                ZipOutputStream(out).use { z ->
                    val at = path.substringAfterLast('/').let { if (it == "photos") "refs/heads/photos" else it }
                    for (p in git("ls-tree", "-r", "--name-only", at).lines()) {
                        z.putNextEntry(ZipEntry("o-data-abc/$p")); z.write(gitBytes(null, "cat-file", "blob", "$at:$p"))
                    }
                }
                x.sendResponseHeaders(200, out.size().toLong()); x.responseBody.use { it.write(out.toByteArray()) }
            }
            path == "/commits" -> {
                val rows = git("log", "--format=%an%x09%aI%x09%B%x09%H%x00", "main").split("\u0000").map { it.trim() }.filter { it.isNotEmpty() }.map { row ->
                    val (name, date, message, sha) = row.split("\t")
                    buildJsonObject { put("sha", sha); put("commit", buildJsonObject { put("message", message); put("author", buildJsonObject { put("name", name); put("date", date) }) }) }
                }
                reply(x, 200, JsonArray(rows).toString())
            }
            path == "/rate_limit" -> reply(x, 200, """{"resources":{"core":{"limit":5000,"remaining":4990}}}""")
            path == "" -> reply(x, 200, """{"size":12,"private":${!public},"default_branch":"main","full_name":"$name"}""")
            path == "/git/trees" -> {
                val files = body.getValue("tree").jsonArray.associate { it.jsonObject.s("path") to it.jsonObject["content"]?.jsonPrimitive?.content }
                reply(x, 201, """{"sha":"${writeTree(body["base_tree"]?.jsonPrimitive?.content, files)}"}""")
            }
            path == "/git/commits" -> {
                val parents = body.getValue("parents").jsonArray.flatMap { listOf("-p", it.jsonPrimitive.content) }.toTypedArray()
                val name = body.getValue("author").jsonObject.s("name")
                reply(x, 201, """{"sha":"${git("commit-tree", body.s("tree"), *parents, "-m", body.s("message"), author = name)}"}""")
            }
            x.requestMethod == "PATCH" -> {
                if (refuseRefUpdate) return reply(x, 500, "{}")
                beforeRefUpdate?.let { beforeRefUpdate = null; it() }
                check(body.s("force") == "false")
                val ref = "refs/heads/" + path.substringAfterLast('/')
                val ok = synchronized(this) {
                    val now = git("rev-parse", ref)
                    val direct = run("merge-base", "--is-ancestor", now, body.s("sha")) == 0
                    if (direct) git("update-ref", ref, body.s("sha"), now)
                    direct
                }
                if (ok && dropReplyAfterRefUpdate) { dropReplyAfterRefUpdate = false; x.close(); return }
                if (ok) reply(x, 200, "{}") else reply(x, 422, """{"message":"Update is not a fast forward"}""")
            }
            else -> reply(x, 404, "{}")
        }
    }

    private fun reply(x: HttpExchange, code: Int, text: String) {
        val b = text.toByteArray(); x.sendResponseHeaders(code, b.size.toLong()); x.responseBody.use { it.write(b) }
    }

    private fun writeTree(base: String?, files: Map<String, String?>): String {
        val index = File.createTempFile("index", "", dir).also { it.delete() }
        val env = mapOf("GIT_INDEX_FILE" to index.path)
        if (base != null) gitBytes(null, "read-tree", base, env = env)
        val lines = files.entries.joinToString("") { (p, t) ->
            if (t == null) "0 ${"0".repeat(40)}\t$p\n" else
            "100644 ${gitBytes(t.toByteArray(), "hash-object", "-w", "--stdin").decodeToString().trim()}\t$p\n"
        }
        gitBytes(lines.toByteArray(), "update-index", "--add", "--index-info", env = env)
        return gitBytes(null, "write-tree", env = env).decodeToString().trim().also { index.delete() }
    }

    private fun run(vararg a: String) = ProcessBuilder("git", *a).directory(dir).start().waitFor()
    private fun git(vararg a: String, author: String = "seed") = gitBytes(null, *a, env = mapOf(
        "GIT_AUTHOR_NAME" to author, "GIT_AUTHOR_EMAIL" to "a@b", "GIT_COMMITTER_NAME" to "c", "GIT_COMMITTER_EMAIL" to "c@d",
    )).decodeToString().trim()

    private fun gitBytes(input: ByteArray?, vararg a: String, env: Map<String, String> = emptyMap()): ByteArray {
        val p = ProcessBuilder("git", *a).directory(dir).redirectError(ProcessBuilder.Redirect.INHERIT).also { it.environment().putAll(env) }.start()
        p.outputStream.use { if (input != null) it.write(input) }
        val out = p.inputStream.readBytes()
        check(p.waitFor() == 0) { "git ${a.joinToString(" ")}" }
        return out
    }
}
