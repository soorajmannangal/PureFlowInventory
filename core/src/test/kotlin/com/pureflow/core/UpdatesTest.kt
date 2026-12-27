package com.pureflow.core

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.security.MessageDigest
import kotlin.test.*

class UpdatesTest {
    private val apk = ByteArray(300_000) { (it % 251).toByte() }
    private val hash = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private var info = """{"versionCode":7,"versionName":"2.0.6","file":"pureflow-2.0.6.apk","sha256":"$hash","notes":"Faster"}"""
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { x ->
            val b = when (x.requestURI.path) { "/version.json" -> info.toByteArray(); "/pureflow-2.0.6.apk" -> apk; else -> null }
            x.sendResponseHeaders(if (b == null) 404 else 200, b?.size?.toLong() ?: -1); if (b != null) x.responseBody.write(b); x.close()
        }
        start()
    }
    private val source = UpdateSource("http://127.0.0.1:${server.address.port}")
    private val target = File.createTempFile("update", ".apk")

    @AfterTest fun stop() { server.stop(0); target.delete() }

    @Test fun `only a newer version is offered`() {
        assertNull(source.newerThan(7)); assertNull(source.newerThan(8))
        assertEquals("2.0.6", source.newerThan(6)!!.versionName)
        info = "<html>"; assertFailsWith<IOException> { source.newerThan(1) }
    }

    @Test fun `the published file is downloaded whole`() {
        val seen = mutableListOf<Int>()
        source.download(source.newerThan(6)!!, target) { seen += it }
        assertContentEquals(apk, target.readBytes()); assertEquals(100, seen.last())
    }

    @Test fun `a file that does not match is refused and removed`() {
        assertFailsWith<IOException> { source.download(source.newerThan(6)!!.copy(sha256 = "00"), target) {} }
        assertFalse(target.exists())
    }
}
