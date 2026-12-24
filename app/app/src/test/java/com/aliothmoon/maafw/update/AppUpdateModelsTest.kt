package com.aliothmoon.maafw.update

import com.aliothmoon.maafw.settings.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateModelsTest {

    @Test
    fun `version parsing and semantic comparison`() {
        val v111 = AppVersion.parse("1.1.1")!!
        val v111Tag = AppVersion.parse("v1.1.1")!!
        val v112 = AppVersion.parse("v1.1.2")!!
        val v120 = AppVersion.parse("1.2.0")!!
        val v1100 = AppVersion.parse("1.10.0")!!
        val v112Rc1 = AppVersion.parse("v1.1.2-rc1")!!
        val v112Rc2 = AppVersion.parse("1.1.2-rc2")!!
        val v112Rc10 = AppVersion.parse("1.1.2-rc.10")!!
        val v112Rc2Dot = AppVersion.parse("1.1.2-rc.2")!!
        val vBuildMeta = AppVersion.parse("v1.1.2+build.42")!!

        assertEquals(v111, v111Tag)
        assertEquals(0, v111.compareTo(v111Tag))
        assertTrue(v112 > v111)
        assertTrue(v1100 > v120)
        assertTrue(v112 > v112Rc1)
        assertTrue(v112Rc2 > v112Rc1)
        assertTrue(v112Rc10 > v112Rc2Dot)
        assertEquals(0, v112.compareTo(vBuildMeta))

        assertNull(AppVersion.parse(""))
        assertNull(AppVersion.parse("invalid"))
        assertNull(AppVersion.parse("1"))
        assertNull(AppVersion.parse("v1.-2.3"))
        assertNull(AppVersion.parse("1.a.3"))
    }

    @Test
    fun `asset selection matches exact edition and abi with sensible fallbacks`() {
        val release = AppReleaseInfo(
            tagName = "v1.2.0",
            version = AppVersion.parse("v1.2.0")!!,
            title = "ALAS-AOS v1.2.0",
            notes = "notes",
            htmlUrl = "https://github.com/Dreamry2C/ALAS-AOS/releases/tag/v1.2.0",
            assets = listOf(
                AppReleaseAsset("ALAS-AOS-v1.2.0-arm64-v8a-full.apk", "https://example.com/arm64.apk", 100),
                AppReleaseAsset("ALAS-AOS-v1.2.0-x86_64-full.apk", "https://example.com/x86.apk", 200),
                AppReleaseAsset("ALAS-AOS-v1.2.0-universal-lite.apk", "https://example.com/lite.apk", 50),
            ),
        )

        assertEquals(
            "ALAS-AOS-v1.2.0-arm64-v8a-full.apk",
            AppReleaseAssetSelector.selectApkAsset(release, "arm64-v8a", AppEdition.FULL)?.name,
        )
        assertEquals(
            "ALAS-AOS-v1.2.0-x86_64-full.apk",
            AppReleaseAssetSelector.selectApkAsset(release, "x86_64", AppEdition.FULL)?.name,
        )
        assertEquals(
            "ALAS-AOS-v1.2.0-universal-lite.apk",
            AppReleaseAssetSelector.selectApkAsset(release, "universal", AppEdition.LITE)?.name,
        )
        assertEquals(
            "ALAS-AOS-v1.2.0-universal-lite.apk",
            AppReleaseAssetSelector.selectApkAsset(release, "arm64-v8a", AppEdition.LITE)?.name,
        )

        // Fallback when release name differs slightly
        val fallbackRelease = release.copy(
            assets = listOf(
                AppReleaseAsset("custom-arm64-v8a-release.apk", "https://example.com/arm64-fallback.apk", 100),
                AppReleaseAsset("custom-lite.apk", "https://example.com/lite-fallback.apk", 50),
            ),
        )
        assertEquals(
            "custom-arm64-v8a-release.apk",
            AppReleaseAssetSelector.selectApkAsset(fallbackRelease, "arm64-v8a", AppEdition.FULL)?.name,
        )
        assertEquals(
            "custom-lite.apk",
            AppReleaseAssetSelector.selectApkAsset(fallbackRelease, "universal", AppEdition.LITE)?.name,
        )
        assertNull(AppReleaseAssetSelector.selectApkAsset(fallbackRelease, "x86_64", AppEdition.FULL))

        // Redirect fallback with empty assets synthesizes expected download URL
        val redirectRelease = release.copy(assets = emptyList())
        val synthesized = AppReleaseAssetSelector.selectApkAsset(redirectRelease, "x86_64", AppEdition.FULL)
        assertNotNull(synthesized)
        assertEquals("ALAS-AOS-v1.2.0-x86_64-full.apk", synthesized!!.name)
        assertEquals(
            "https://github.com/Dreamry2C/ALAS-AOS/releases/download/v1.2.0/ALAS-AOS-v1.2.0-x86_64-full.apk",
            synthesized.downloadUrl,
        )
        assertEquals(-1L, synthesized.sizeBytes)
    }

    @Test
    fun `candidate download urls respect mirror preference and checksum parsing`() {
        val direct = "https://github.com/Dreamry2C/ALAS-AOS/releases/download/v1.2.0/app.apk"
        val mirrors = listOf("https://ghfast.top", "https://gh-proxy.com/")

        assertEquals(
            listOf(
                "https://ghfast.top/$direct",
                "https://gh-proxy.com/$direct",
                direct,
            ),
            AppReleaseAssetSelector.candidateDownloadUrls(direct, useMirror = true, mirrors = mirrors),
        )
        assertEquals(
            listOf(
                direct,
                "https://ghfast.top/$direct",
                "https://gh-proxy.com/$direct",
            ),
            AppReleaseAssetSelector.candidateDownloadUrls(direct, useMirror = false, mirrors = mirrors),
        )
        val localUrl = "http://127.0.0.1:18080/download/app.apk"
        assertEquals(
            listOf(localUrl),
            AppReleaseAssetSelector.candidateDownloadUrls(localUrl, useMirror = true, mirrors = mirrors),
        )

        val expectedHash = "a".repeat(64)
        val otherHash = "B".repeat(64)
        val sums = """
            $expectedHash  ALAS-AOS-v1.2.0-universal-lite.apk
            $otherHash *dir/ALAS-AOS-v1.2.0-arm64-v8a-full.apk
        """.trimIndent()
        assertEquals(
            expectedHash,
            AppReleaseAssetSelector.parseSha256Sums(sums, "ALAS-AOS-v1.2.0-universal-lite.apk"),
        )
        assertEquals(
            otherHash.lowercase(),
            AppReleaseAssetSelector.parseSha256Sums(sums, "ALAS-AOS-v1.2.0-arm64-v8a-full.apk"),
        )
        assertNull(AppReleaseAssetSelector.parseSha256Sums(sums, "missing.apk"))
    }

    @Test
    fun `app update prompt is enabled by default`() {
        assertEquals("true", AppSettings().appUpdatePromptEnabled)
        assertEquals("true", AppSettings().runtimeGuardNotification)
    }
}
