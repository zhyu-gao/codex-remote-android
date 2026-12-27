package com.codex.remote

import com.codex.remote.update.ApkMirrors
import com.codex.remote.update.VersionCompare
import com.codex.remote.update.findExpectedShaStatic
import com.codex.remote.update.parseReleaseJsonStatic
import org.junit.Assert.*
import org.junit.Test

class VersionCompareTest {

    @Test
    fun `numeric semver comparison handles multi-digit segments`() {
        assertTrue(VersionCompare.isNewerVersion("v1.0.2", "1.0.1"))
        assertTrue(VersionCompare.isNewerVersion("v1.0.10", "1.0.9"))
        assertTrue(VersionCompare.isNewerVersion("v1.1.0", "1.0.9"))
        assertTrue(VersionCompare.isNewerVersion("v2.0.0", "1.9.9"))
        assertTrue(VersionCompare.isNewerVersion("v1.0.2-beta.1", "1.0.1"))

        assertFalse(VersionCompare.isNewerVersion("v1.0.2", "1.0.2"))
        assertFalse(VersionCompare.isNewerVersion("1.0.2", "v1.0.2"))
        assertFalse(VersionCompare.isNewerVersion("v1.0.1", "1.0.2"))
        assertFalse(VersionCompare.isNewerVersion("v1.0", "1.0.0"))
    }

    @Test
    fun `release json parser extracts apk, sha url and notes`() {
        val json = """
            {
              "tag_name": "v1.0.2",
              "name": "Codex Remote Android v1.0.2",
              "body": "fix: approval dialog",
              "html_url": "https://github.com/zhyu-gao/codex-remote-android/releases/tag/v1.0.2",
              "assets": [
                { "name": "SHA256SUMS.txt", "browser_download_url": "https://example.com/SHA256SUMS.txt", "size": 88 },
                { "name": "CodexRemote-1.0.2.apk", "browser_download_url": "https://example.com/app.apk", "size": 7365000 }
              ]
            }
        """.trimIndent()
        val info = parseReleaseJsonStatic(json)
        assertEquals("1.0.2", info.versionName)
        assertEquals("v1.0.2", info.tagName)
        assertEquals("CodexRemote-1.0.2.apk", info.apkName)
        assertEquals("https://example.com/app.apk", info.apkUrl)
        assertEquals(7365000L, info.apkSize)
        assertEquals("https://example.com/SHA256SUMS.txt", info.sha256Url)
        assertEquals("fix: approval dialog", info.notes)
    }

    @Test(expected = IllegalStateException::class)
    fun `release json without apk asset throws clear error`() {
        parseReleaseJsonStatic("""{"tag_name":"v9.9.9","assets":[]}""")
    }

    @Test
    fun `findExpectedSha matches filename line with asterisk or spaces`() {
        val sha = "d904ea4c352f44879f83cc799e735be73ac0ba5481a5434c7c190345c6ee353a"
        val text = "$sha  CodexRemote-1.0.2.apk\n${"a".repeat(64)}  other.apk\n"
        assertEquals(sha, findExpectedShaStatic(text, "CodexRemote-1.0.2.apk"))
        val star = "$sha *CodexRemote-1.0.2.apk\n"
        assertEquals(sha, findExpectedShaStatic(star, "CodexRemote-1.0.2.apk"))
        assertNull(findExpectedShaStatic(text, "missing.apk"))
    }

    @Test
    fun `mirror download plans respect mode and include fallbacks in auto mode`() {
        val url = "https://github.com/zhyu-gao/codex-remote-android/releases/download/v1.0.3/CodexRemote-1.0.3.apk"
        val auto = ApkMirrors.downloadPlan(ApkMirrors.MODE_AUTO, url, "CodexRemote-1.0.3.apk")
        assertEquals(4, auto.size)
        assertTrue(auto[0].second.startsWith("https://gh-proxy.com/https://github.com/"))
        assertTrue(auto.any { it.second.startsWith("https://115.159.41.122:8001/apk-dist/") })
        assertEquals(url, auto.last().second)

        val dom = ApkMirrors.downloadPlan(ApkMirrors.MODE_DOMESTIC, url, "CodexRemote-1.0.3.apk")
        assertEquals(1, dom.size)
        assertEquals("https://115.159.41.122:8001/apk-dist/CodexRemote-1.0.3.apk", dom[0].second)

        val dir = ApkMirrors.downloadPlan(ApkMirrors.MODE_DIRECT, url, "CodexRemote-1.0.3.apk")
        assertEquals(1, dir.size)
        assertEquals(url, dir[0].second)

        val sha = ApkMirrors.shaUrlCandidates(url, null)
        assertTrue(sha.first().startsWith("https://115.159.41.122:8001/apk-dist/"))
    }
}
