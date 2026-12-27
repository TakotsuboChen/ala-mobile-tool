package tools.alamobile.mod.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateDownloaderTest {

    @Test
    fun `buildCandidateSources expands github url and keeps non-github url direct`() {
        val ghUrl = "https://github.com/TakotsuboChen/ala-mobile-tool/releases/download/v1.0.7-Fix-2/app.apk"
        val candidates = UpdateDownloader.buildCandidateSources(ghUrl)
        assertEquals(UpdateDownloader.DOWNLOAD_SOURCES.size, candidates.size)
        assertTrue(candidates.any { it.label == "github.com" && it.url == ghUrl })
        assertTrue(candidates.any { it.label == "gh-proxy.com" && it.url == "https://gh-proxy.com/$ghUrl" })
        assertTrue(candidates.any { it.label == "edgeone.gh-proxy.com" && it.url == "https://edgeone.gh-proxy.com/$ghUrl" })

        val customUrl = "https://cdn.example.com/releases/app.apk"
        val directOnly = UpdateDownloader.buildCandidateSources(customUrl)
        assertEquals(1, directOnly.size)
        assertEquals("cdn.example.com", directOnly[0].label)
        assertEquals(customUrl, directOnly[0].url)
    }

    @Test
    fun `isZipApkMagic accepts PK zip header and rejects html or truncated bytes`() {
        assertTrue(UpdateDownloader.isZipApkMagic(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14)))
        assertFalse(UpdateDownloader.isZipApkMagic("<!DOCTYPE html>".toByteArray()))
        assertFalse(UpdateDownloader.isZipApkMagic(byteArrayOf(0x50, 0x4B, 0x03)))
        assertFalse(UpdateDownloader.isZipApkMagic(ByteArray(0)))
        assertFalse(UpdateDownloader.isZipApkMagic(byteArrayOf(0x50, 0x4B, 0x03, 0x04), length = 3))
    }

    @Test
    fun `rankCandidates sorts valid sources by speed desc and keeps failed sources as fallback`() {
        val c1 = UpdateDownloader.DownloadCandidate("mirror-a", "https://a.test/app.apk")
        val c2 = UpdateDownloader.DownloadCandidate("mirror-b", "https://b.test/app.apk")
        val c3 = UpdateDownloader.DownloadCandidate("mirror-c", "https://c.test/app.apk")
        val c4 = UpdateDownloader.DownloadCandidate("github.com", "https://github.com/app.apk")
        val candidates = listOf(c1, c2, c3, c4)

        val probes = listOf(
            UpdateDownloader.ProbeResult(c1, valid = false, speedBps = 0L, bytesRead = 0L, elapsedMs = 400L, reason = "bad_magic"),
            UpdateDownloader.ProbeResult(c2, valid = true, speedBps = 500_000L, bytesRead = 262_144L, elapsedMs = 524L, reason = "ok"),
            UpdateDownloader.ProbeResult(c3, valid = true, speedBps = 1_500_000L, bytesRead = 262_144L, elapsedMs = 175L, reason = "ok"),
            // c4 提前收口未返回
        )

        val ranked = UpdateDownloader.rankCandidates(candidates, probes)
        assertEquals(listOf(c3, c2, c1, c4), ranked)

        // 全部失败时保持原候选顺序作为兜底
        val allFailed = listOf(
            UpdateDownloader.ProbeResult(c1, valid = false, speedBps = 0L, bytesRead = 0L, elapsedMs = 400L, reason = "HTTP 403"),
            UpdateDownloader.ProbeResult(c2, valid = false, speedBps = 0L, bytesRead = 0L, elapsedMs = 1000L, reason = "timeout"),
        )
        assertEquals(candidates, UpdateDownloader.rankCandidates(candidates, allFailed))
    }

    @Test
    fun `LowSpeedMonitor ignores warmup, resets on fast window, and triggers after sustained slow speed`() {
        val monitor = UpdateDownloader.LowSpeedMonitor(
            startMs = 0L,
            warmupMs = 2_000L,
            sampleWindowMs = 1_000L,
            thresholdBps = 30L * 1024L,
            maxLowDurationMs = 5_000L,
        )

        // 预热期 0..2s 内即使 0 字节也不触发
        assertFalse(monitor.onSample(1_000L, 0L))
        assertFalse(monitor.onSample(1_999L, 0L))

        // 2s..5s 连续低速（每 1s 仅 10KB < 30KB/s）
        assertFalse(monitor.onSample(3_000L, 10_240L))
        assertFalse(monitor.onSample(4_000L, 20_480L))
        assertFalse(monitor.onSample(5_000L, 30_720L))

        // 第 6s 恢复高速（+100KB），低速累计应清零
        assertFalse(monitor.onSample(6_000L, 133_120L))

        // 重新开始连续 5s 低速（每 1s 仅 5KB）
        var bytes = 133_120L
        for (sec in 7..10) {
            bytes += 5_120L
            assertFalse("sec=$sec should not switch yet", monitor.onSample(sec * 1_000L, bytes))
        }
        bytes += 5_120L
        assertTrue("5th consecutive slow second must trigger switch", monitor.onSample(11_000L, bytes))
    }

    @Test
    fun `UpdateChecker isRealGitHubNotFound distinguishes GitHub JSON 404 from proxy HTML 404`() {
        assertTrue(
            UpdateChecker.isRealGitHubNotFound(
                contentType = "application/json; charset=utf-8",
                body = """{"message":"Not Found"}"""
            )
        )
        assertTrue(
            UpdateChecker.isRealGitHubNotFound(
                contentType = "text/plain",
                body = """  {"message": "Not Found", "documentation_url": "https://docs.github.com"}"""
            )
        )
        assertFalse(
            UpdateChecker.isRealGitHubNotFound(
                contentType = "text/html; charset=utf-8",
                body = "<!DOCTYPE html><html><body>404 Not Found</body></html>"
            )
        )
    }

    @Test
    fun `ForceUpdateGate latest version mailbox json handles valid, null sentinel, and invalid payloads`() {
        val raw = ForceUpdateGate.serializeLatestVersionJson(107302, "1.0.7 Fix 2")
        val parsed = ForceUpdateGate.parseLatestVersionJson(raw)
        assertEquals(107302, parsed?.versionCode)
        assertEquals("1.0.7 Fix 2", parsed?.versionName)

        // JSON null 哨兵不能被 optString 转成字符串 "null"
        val nullName = ForceUpdateGate.parseLatestVersionJson(
            """{"latest_version_code":107302,"latest_version_name":null}"""
        )
        assertEquals(107302, nullName?.versionCode)
        assertNull(nullName?.versionName)

        assertNull(ForceUpdateGate.parseLatestVersionJson("""{"latest_version_code":0}"""))
        assertNull(ForceUpdateGate.parseLatestVersionJson("not-json"))
    }
}
