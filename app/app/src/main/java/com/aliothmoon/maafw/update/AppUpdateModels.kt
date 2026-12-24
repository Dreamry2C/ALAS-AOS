package com.aliothmoon.maafw.update

import com.aliothmoon.maafw.provision.RootfsSource

object AppUpdateConfig {
    const val GITHUB_REPO_URL = "https://github.com/Dreamry2C/ALAS-AOS"
    const val GITHUB_RELEASES_URL = "https://github.com/Dreamry2C/ALAS-AOS/releases"
    const val GITHUB_LATEST_API_URL = "https://api.github.com/repos/Dreamry2C/ALAS-AOS/releases/latest"
    const val GITHUB_LATEST_WEB_URL = "https://github.com/Dreamry2C/ALAS-AOS/releases/latest"
}

data class AppVersion(
    val numbers: List<Int>,
    val preRelease: String? = null,
) : Comparable<AppVersion> {

    val normalized: String
        get() = numbers.joinToString(".") + (preRelease?.let { "-$it" } ?: "")

    override fun compareTo(other: AppVersion): Int {
        val maxLen = maxOf(numbers.size, other.numbers.size)
        for (i in 0 until maxLen) {
            val a = numbers.getOrElse(i) { 0 }
            val b = other.numbers.getOrElse(i) { 0 }
            if (a != b) return a.compareTo(b)
        }
        val aPre = preRelease
        val bPre = other.preRelease
        if (aPre == bPre) return 0
        if (aPre == null) return 1
        if (bPre == null) return -1

        val aParts = aPre.split('.')
        val bParts = bPre.split('.')
        val minPre = minOf(aParts.size, bParts.size)
        for (i in 0 until minPre) {
            val ap = aParts[i]
            val bp = bParts[i]
            if (ap == bp) continue
            val ai = ap.toIntOrNull()
            val bi = bp.toIntOrNull()
            return when {
                ai != null && bi != null -> ai.compareTo(bi)
                ai != null -> -1
                bi != null -> 1
                else -> ap.compareTo(bp)
            }
        }
        return aParts.size.compareTo(bParts.size)
    }

    companion object {
        fun parse(raw: String): AppVersion? {
            var trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            if (trimmed.startsWith("v", ignoreCase = true)) {
                trimmed = trimmed.substring(1)
            }
            trimmed = trimmed.substringBefore('+').trim()
            if (trimmed.isEmpty()) return null

            val dashIndex = trimmed.indexOf('-')
            val core = if (dashIndex >= 0) trimmed.substring(0, dashIndex) else trimmed
            val pre = if (dashIndex >= 0) trimmed.substring(dashIndex + 1).ifBlank { null } else null

            val parts = core.split('.')
            if (parts.size < 2) return null
            val nums = parts.map { part ->
                val value = part.toIntOrNull() ?: return null
                if (value < 0) return null
                value
            }
            return AppVersion(numbers = nums, preRelease = pre)
        }
    }
}

data class AppReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
)

data class AppReleaseInfo(
    val tagName: String,
    val version: AppVersion,
    val title: String,
    val notes: String,
    val htmlUrl: String,
    val assets: List<AppReleaseAsset>,
    val checksumsUrl: String? = null,
)

enum class AppEdition {
    FULL,
    LITE,
}

object AppReleaseAssetSelector {
    private val CHECKSUM_LINE = Regex("""^([0-9a-fA-F]{64})\s+\*?(.+)$""")

    fun expectedApkName(version: AppVersion, runtimeAbi: String, edition: AppEdition): String {
        val abiSegment = if (edition == AppEdition.LITE) "universal" else runtimeAbi
        val editionSegment = if (edition == AppEdition.LITE) "lite" else "full"
        return "ALAS-AOS-v${version.normalized}-$abiSegment-$editionSegment.apk"
    }

    fun selectApkAsset(
        release: AppReleaseInfo,
        runtimeAbi: String,
        edition: AppEdition,
        repoUrl: String = AppUpdateConfig.GITHUB_REPO_URL,
    ): AppReleaseAsset? {
        val expected = expectedApkName(release.version, runtimeAbi, edition)
        release.assets.firstOrNull { it.name.equals(expected, ignoreCase = true) }?.let { return it }

        if (release.assets.isNotEmpty()) {
            val apks = release.assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
            val abiLower = runtimeAbi.lowercase()
            return when (edition) {
                AppEdition.LITE -> {
                    apks.firstOrNull {
                        val lower = it.name.lowercase()
                        lower.contains("universal") && lower.contains("lite")
                    } ?: apks.firstOrNull { it.name.lowercase().contains("lite") }
                }

                AppEdition.FULL -> {
                    apks.firstOrNull {
                        val lower = it.name.lowercase()
                        lower.contains(abiLower) && lower.contains("full")
                    } ?: apks.firstOrNull {
                        val lower = it.name.lowercase()
                        lower.contains(abiLower) && !lower.contains("lite")
                    }
                }
            }
        }

        val cleanRepo = repoUrl.trimEnd('/')
        return AppReleaseAsset(
            name = expected,
            downloadUrl = "$cleanRepo/releases/download/${release.tagName}/$expected",
            sizeBytes = -1L,
        )
    }

    fun candidateDownloadUrls(
        directUrl: String,
        useMirror: Boolean,
        mirrors: List<String>,
    ): List<String> {
        if (!directUrl.startsWith("https://github.com/", ignoreCase = true)) {
            return listOf(directUrl)
        }
        val mirrorUrls = mirrors
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { RootfsSource.composeMirrorUrl(it, directUrl) }
        return if (useMirror) {
            (mirrorUrls + directUrl).distinct()
        } else {
            (listOf(directUrl) + mirrorUrls).distinct()
        }
    }

    fun parseSha256Sums(content: String, fileName: String): String? {
        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val match = CHECKSUM_LINE.matchEntire(line) ?: continue
            val hash = match.groupValues[1]
            val target = match.groupValues[2].trim()
            if (target == fileName || target.substringAfterLast('/') == fileName) {
                return hash.lowercase()
            }
        }
        return null
    }
}
