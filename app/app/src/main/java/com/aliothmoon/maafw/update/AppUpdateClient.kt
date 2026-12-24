package com.aliothmoon.maafw.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CancellationException

class AppUpdateClient(
    private val apiUrl: String = AppUpdateConfig.GITHUB_LATEST_API_URL,
    private val latestWebUrl: String = AppUpdateConfig.GITHUB_LATEST_WEB_URL,
    private val repoUrl: String = AppUpdateConfig.GITHUB_REPO_URL,
    private val userAgent: String = "ALAS-AOS/app-updater",
) {

    data class DownloadProgress(
        val doneBytes: Long,
        val totalBytes: Long,
        val bytesPerSecond: Long,
    )

    @Throws(IOException::class)
    fun fetchLatestRelease(): AppReleaseInfo? {
        val apiError = try {
            return fetchFromApi()
        } catch (e: IOException) {
            e
        }
        return try {
            fetchFromWebRedirect()
        } catch (_: IOException) {
            throw apiError
        }
    }

    private fun fetchFromApi(): AppReleaseInfo? {
        val connection = openFollowing(
            rawUrl = apiUrl,
            headers = mapOf("Accept" to "application/vnd.github+json"),
            notFoundReturnsNull = true,
        ) ?: return null
        val body = try {
            readTextCapped(connection, MAX_API_BYTES)
        } finally {
            connection.disconnect()
        }
        val obj = try {
            Json.parseToJsonElement(body).jsonObject
        } catch (e: Exception) {
            throw IOException("invalid release JSON: ${e.message}", e)
        }
        if (obj.boolean("draft") == true || obj.boolean("prerelease") == true) {
            return null
        }
        val tagName = obj.string("tag_name")?.trim().orEmpty()
        if (tagName.isEmpty()) return null
        val version = AppVersion.parse(tagName) ?: return null
        val title = obj.string("name")?.trim().takeUnless { it.isNullOrEmpty() } ?: tagName
        val notes = obj.string("body").orEmpty()
        val htmlUrl = obj.string("html_url")?.trim().takeUnless { it.isNullOrEmpty() }
            ?: "${repoUrl.trimEnd('/')}/releases/tag/$tagName"

        val assetsArray: JsonArray = runCatching { obj["assets"]?.jsonArray }.getOrNull() ?: JsonArray(emptyList())
        val assets = mutableListOf<AppReleaseAsset>()
        var checksumsUrl: String? = null
        for (element in assetsArray) {
            val item = runCatching { element.jsonObject }.getOrNull() ?: continue
            val name = item.string("name")?.trim().orEmpty()
            val url = item.string("browser_download_url")?.trim().orEmpty()
            if (name.isEmpty() || url.isEmpty()) continue
            val size = item.long("size") ?: -1L
            if (name == "SHA256SUMS") {
                checksumsUrl = url
            } else {
                assets.add(AppReleaseAsset(name = name, downloadUrl = url, sizeBytes = size))
            }
        }
        return AppReleaseInfo(
            tagName = tagName,
            version = version,
            title = title,
            notes = notes,
            htmlUrl = htmlUrl,
            assets = assets,
            checksumsUrl = checksumsUrl,
        )
    }

    private fun fetchFromWebRedirect(): AppReleaseInfo? {
        val connection = openConnection(latestWebUrl, emptyMap())
        try {
            connection.instanceFollowRedirects = false
            val code = connection.responseCode
            if (code == HttpURLConnection.HTTP_OK) return null
            if (code in REDIRECT_CODES) {
                val location = connection.getHeaderField("Location")
                    ?: throw IOException("redirect without Location: $latestWebUrl")
                val match = TAG_PATH_REGEX.find(location)
                    ?: throw IOException("unexpected release redirect location: $location")
                val tagName = match.groupValues[1]
                val version = AppVersion.parse(tagName) ?: return null
                val cleanRepo = repoUrl.trimEnd('/')
                return AppReleaseInfo(
                    tagName = tagName,
                    version = version,
                    title = tagName,
                    notes = "",
                    htmlUrl = "$cleanRepo/releases/tag/$tagName",
                    assets = emptyList(),
                    checksumsUrl = "$cleanRepo/releases/download/$tagName/SHA256SUMS",
                )
            }
            throw IOException("HTTP $code from $latestWebUrl")
        } finally {
            connection.disconnect()
        }
    }

    fun fetchExpectedSha256(checksumUrls: List<String>, fileName: String): String? {
        for (url in checksumUrls) {
            val connection = runCatching { openFollowing(url, emptyMap(), notFoundReturnsNull = true) }.getOrNull()
                ?: continue
            try {
                val text = readTextCapped(connection, MAX_CHECKSUM_BYTES)
                AppReleaseAssetSelector.parseSha256Sums(text, fileName)?.let { return it }
            } catch (_: IOException) {
                // Best effort; continue to next candidate.
            } finally {
                connection.disconnect()
            }
        }
        return null
    }

    @Throws(IOException::class)
    fun downloadApk(
        workDir: File,
        fileName: String,
        candidates: List<String>,
        expectedSizeBytes: Long = -1L,
        expectedSha256: String? = null,
        isCancelled: () -> Boolean = { false },
        onProgress: (DownloadProgress) -> Unit,
    ): File {
        require(candidates.isNotEmpty()) { "no download candidate" }
        workDir.mkdirs()
        var lastError: IOException? = null
        for (url in candidates) {
            if (isCancelled()) throw CancellationException("download cancelled")
            try {
                return downloadOne(
                    rawUrl = url,
                    workDir = workDir,
                    fileName = fileName,
                    expectedSizeBytes = expectedSizeBytes,
                    expectedSha256 = expectedSha256?.lowercase(),
                    isCancelled = isCancelled,
                    onProgress = onProgress,
                )
            } catch (e: CancellationException) {
                File(workDir, "$fileName.part").delete()
                throw e
            } catch (e: IOException) {
                File(workDir, "$fileName.part").delete()
                lastError = e
            }
        }
        throw lastError ?: IOException("all download candidates failed")
    }

    private fun downloadOne(
        rawUrl: String,
        workDir: File,
        fileName: String,
        expectedSizeBytes: Long,
        expectedSha256: String?,
        isCancelled: () -> Boolean,
        onProgress: (DownloadProgress) -> Unit,
    ): File {
        val partFile = File(workDir, "$fileName.part")
        partFile.delete()
        val startedAt = System.nanoTime()
        val digest = MessageDigest.getInstance("SHA-256")
        val magicHeader = ByteArray(APK_MAGIC.size)
        var magicCount = 0

        val connection = openFollowing(rawUrl, emptyMap(), notFoundReturnsNull = false)
            ?: throw IOException("HTTP 404 from $rawUrl")
        try {
            val contentLength = connection.contentLengthLong
            val totalForProgress = if (contentLength > 0) contentLength else expectedSizeBytes
            val buffer = ByteArray(BUFFER_SIZE)
            var readTotal = 0L
            var sinceEmit = 0L
            connection.inputStream.use { input ->
                partFile.outputStream().buffered(BUFFER_SIZE).use { output ->
                    while (true) {
                        if (isCancelled()) {
                            throw CancellationException("download cancelled")
                        }
                        val n = input.read(buffer)
                        if (n < 0) break
                        if (magicCount < APK_MAGIC.size) {
                            val toCopy = minOf(APK_MAGIC.size - magicCount, n)
                            System.arraycopy(buffer, 0, magicHeader, magicCount, toCopy)
                            magicCount += toCopy
                        }
                        digest.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                        readTotal += n
                        sinceEmit += n
                        if (sinceEmit >= PROGRESS_EMIT_BYTES) {
                            sinceEmit = 0L
                            val seconds = ((System.nanoTime() - startedAt) / 1_000_000_000.0).coerceAtLeast(0.001)
                            onProgress(DownloadProgress(readTotal, totalForProgress, (readTotal / seconds).toLong()))
                        }
                    }
                    output.flush()
                    val seconds = ((System.nanoTime() - startedAt) / 1_000_000_000.0).coerceAtLeast(0.001)
                    onProgress(DownloadProgress(readTotal, totalForProgress, (readTotal / seconds).toLong()))
                }
            }
            if (readTotal <= 0L) {
                throw IOException("empty body from $rawUrl")
            }
            if (contentLength >= 0 && partFile.length() != contentLength) {
                throw IOException("incomplete download: ${partFile.length()} of $contentLength bytes")
            }
            if (expectedSizeBytes > 0 && partFile.length() != expectedSizeBytes) {
                throw IOException("size mismatch: ${partFile.length()} of $expectedSizeBytes bytes")
            }
            if (magicCount < APK_MAGIC.size || !magicHeader.contentEquals(APK_MAGIC)) {
                throw IOException("downloaded file is not a valid APK")
            }
            if (expectedSha256 != null) {
                val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                if (!actual.equals(expectedSha256, ignoreCase = true)) {
                    throw IOException("SHA-256 mismatch")
                }
            }
        } finally {
            connection.disconnect()
        }

        val finalFile = File(workDir, fileName)
        finalFile.delete()
        if (!partFile.renameTo(finalFile)) {
            partFile.delete()
            throw IOException("rename ${partFile.name} -> $fileName failed")
        }
        return finalFile
    }

    private fun openFollowing(
        rawUrl: String,
        headers: Map<String, String>,
        notFoundReturnsNull: Boolean,
    ): HttpURLConnection? {
        var url = rawUrl
        repeat(MAX_REDIRECTS) {
            val connection = openConnection(url, headers)
            connection.instanceFollowRedirects = false
            val code = connection.responseCode
            if (code in REDIRECT_CODES) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location == null) throw IOException("redirect without Location: $url")
                url = URL(URL(url), location.replace(" ", "%20")).toString()
                return@repeat
            }
            if (code == HttpURLConnection.HTTP_OK) return connection
            if (notFoundReturnsNull && code == HttpURLConnection.HTTP_NOT_FOUND) {
                connection.disconnect()
                return null
            }
            connection.disconnect()
            throw IOException("HTTP $code from $url")
        }
        throw IOException("too many redirects: $rawUrl")
    }

    private fun openConnection(rawUrl: String, headers: Map<String, String>): HttpURLConnection {
        val connection = URL(rawUrl).openConnection() as HttpURLConnection
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.setRequestProperty("User-Agent", userAgent)
        headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
        return connection
    }

    private fun readTextCapped(connection: HttpURLConnection, maxBytes: Int): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        connection.inputStream.use { input ->
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (out.size() + n > maxBytes) {
                    throw IOException("response exceeds $maxBytes bytes")
                }
                out.write(buffer, 0, n)
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun JsonObject.string(key: String): String? =
        runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()

    private fun JsonObject.boolean(key: String): Boolean? =
        runCatching { this[key]?.jsonPrimitive?.booleanOrNull }.getOrNull()

    private fun JsonObject.long(key: String): Long? =
        runCatching { this[key]?.jsonPrimitive?.longOrNull }.getOrNull()

    private companion object {
        const val BUFFER_SIZE = 256 * 1024
        const val PROGRESS_EMIT_BYTES = 256 * 1024L
        const val MAX_REDIRECTS = 5
        const val CONNECT_TIMEOUT_MS = 10_000
        const val READ_TIMEOUT_MS = 15_000
        const val MAX_API_BYTES = 2 * 1024 * 1024
        const val MAX_CHECKSUM_BYTES = 64 * 1024
        val REDIRECT_CODES = setOf(
            HttpURLConnection.HTTP_MOVED_PERM,
            HttpURLConnection.HTTP_MOVED_TEMP,
            HttpURLConnection.HTTP_SEE_OTHER,
            307,
            308,
        )
        val TAG_PATH_REGEX = Regex("""/releases/tag/([^/?#]+)""")
        val APK_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
    }
}
