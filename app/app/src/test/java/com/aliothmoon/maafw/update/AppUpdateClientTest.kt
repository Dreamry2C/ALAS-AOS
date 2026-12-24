package com.aliothmoon.maafw.update

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

class AppUpdateClientTest {

    private fun withServer(test: (HttpServer, String, File) -> Unit) {
        val dir = Files.createTempDirectory(
            File(requireNotNull(System.getProperty("java.io.tmpdir"))).toPath(),
            "app-update-http-",
        ).toFile()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.start()
        try {
            test(server, "http://127.0.0.1:${server.address.port}", dir)
        } finally {
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    @Test
    fun `parses latest stable release json and skips draft or prerelease`() = withServer { server, base, _ ->
        var payload = """
            {
              "tag_name": "v1.2.0",
              "name": "ALAS-AOS v1.2.0",
              "body": "Bug fixes and update prompt",
              "html_url": "$base/releases/tag/v1.2.0",
              "draft": false,
              "prerelease": false,
              "assets": [
                {
                  "name": "ALAS-AOS-v1.2.0-universal-lite.apk",
                  "browser_download_url": "$base/lite.apk",
                  "size": 12345
                },
                {
                  "name": "SHA256SUMS",
                  "browser_download_url": "$base/SHA256SUMS",
                  "size": 200
                }
              ]
            }
        """.trimIndent()
        server.createContext("/api/latest") { exchange ->
            val bytes = payload.toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        val client = AppUpdateClient(apiUrl = "$base/api/latest", latestWebUrl = "$base/web/latest", repoUrl = base)

        val release = client.fetchLatestRelease()
        assertNotNull(release)
        assertEquals("v1.2.0", release!!.tagName)
        assertEquals(AppVersion.parse("1.2.0"), release.version)
        assertEquals("Bug fixes and update prompt", release.notes)
        assertEquals(1, release.assets.size)
        assertEquals("ALAS-AOS-v1.2.0-universal-lite.apk", release.assets[0].name)
        assertEquals("$base/SHA256SUMS", release.checksumsUrl)

        payload = """{"tag_name": "v1.3.0-beta.1", "draft": false, "prerelease": true, "assets": []}"""
        assertNull(client.fetchLatestRelease())

        payload = """{"tag_name": "v1.3.0", "draft": true, "prerelease": false, "assets": []}"""
        assertNull(client.fetchLatestRelease())
    }

    @Test
    fun `falls back to web redirect when api returns 403`() = withServer { server, base, _ ->
        server.createContext("/api/latest") { exchange ->
            exchange.sendResponseHeaders(403, -1)
            exchange.close()
        }
        server.createContext("/releases/latest") { exchange ->
            exchange.responseHeaders.add("Location", "$base/releases/tag/v1.4.2")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        val client = AppUpdateClient(
            apiUrl = "$base/api/latest",
            latestWebUrl = "$base/releases/latest",
            repoUrl = base,
        )

        val release = client.fetchLatestRelease()
        assertNotNull(release)
        assertEquals("v1.4.2", release!!.tagName)
        assertEquals(AppVersion.parse("1.4.2"), release.version)
        assertEquals("$base/releases/tag/v1.4.2", release.htmlUrl)
        assertEquals("$base/releases/download/v1.4.2/SHA256SUMS", release.checksumsUrl)
        assertTrue(release.assets.isEmpty())
    }

    @Test
    fun `downloads valid apk and falls back past non-apk or checksum mismatch`() = withServer { server, base, dir ->
        val goodApk = ByteArray(300_000) { (it % 251).toByte() }.apply {
            this[0] = 0x50
            this[1] = 0x4B
            this[2] = 0x03
            this[3] = 0x04
        }
        val expectedHash = sha256(goodApk)
        val htmlPage = "<html>not an apk</html>".toByteArray()
        val badApk = goodApk.copyOf().apply { this[10] = (this[10].toInt() xor 0xFF).toByte() }

        server.createContext("/html") { exchange ->
            exchange.sendResponseHeaders(200, htmlPage.size.toLong())
            exchange.responseBody.use { it.write(htmlPage) }
        }
        server.createContext("/badhash") { exchange ->
            exchange.sendResponseHeaders(200, badApk.size.toLong())
            exchange.responseBody.use { it.write(badApk) }
        }
        server.createContext("/good") { exchange ->
            exchange.sendResponseHeaders(200, goodApk.size.toLong())
            exchange.responseBody.use { it.write(goodApk) }
        }

        val client = AppUpdateClient(apiUrl = "$base/api", latestWebUrl = "$base/web", repoUrl = base)
        val result = client.downloadApk(
            workDir = dir,
            fileName = "update.apk",
            candidates = listOf("$base/html", "$base/badhash", "$base/good"),
            expectedSizeBytes = goodApk.size.toLong(),
            expectedSha256 = expectedHash,
            onProgress = {},
        )
        assertArrayEquals(goodApk, result.readBytes())
        assertFalse(File(dir, "update.apk.part").exists())
    }

    @Test
    fun `cancelling mid-download cleans up partial file`() = withServer { server, base, dir ->
        val body = ByteArray(600_000) { 0x11 }.apply {
            this[0] = 0x50
            this[1] = 0x4B
            this[2] = 0x03
            this[3] = 0x04
        }
        server.createContext("/slow") { exchange ->
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }

        val cancelled = AtomicBoolean(false)
        val client = AppUpdateClient(apiUrl = "$base/api", latestWebUrl = "$base/web", repoUrl = base)
        assertThrows(CancellationException::class.java) {
            client.downloadApk(
                workDir = dir,
                fileName = "cancel.apk",
                candidates = listOf("$base/slow"),
                expectedSizeBytes = body.size.toLong(),
                isCancelled = { cancelled.get() },
                onProgress = { progress ->
                    if (progress.doneBytes >= 256 * 1024L) {
                        cancelled.set(true)
                    }
                },
            )
        }
        assertFalse(File(dir, "cancel.apk").exists())
        assertFalse(File(dir, "cancel.apk.part").exists())
    }

    @Test
    fun `rejects html body when no fallback succeeds`() = withServer { server, base, dir ->
        val html = "<html>oops</html>".toByteArray()
        server.createContext("/only-html") { exchange ->
            exchange.sendResponseHeaders(200, html.size.toLong())
            exchange.responseBody.use { it.write(html) }
        }
        val client = AppUpdateClient(apiUrl = "$base/api", latestWebUrl = "$base/web", repoUrl = base)
        assertThrows(IOException::class.java) {
            client.downloadApk(
                workDir = dir,
                fileName = "bad.apk",
                candidates = listOf("$base/only-html"),
                onProgress = {},
            )
        }
        assertFalse(File(dir, "bad.apk").exists())
        assertFalse(File(dir, "bad.apk.part").exists())
    }
}
