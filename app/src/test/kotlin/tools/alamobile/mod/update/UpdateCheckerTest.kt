package tools.alamobile.mod.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {

    @Test
    fun `parseVersionCode parses stable, alpha, beta and fix tags`() {
        assertEquals(107300, UpdateChecker.parseVersionCode("v1.0.7"))
        assertEquals(107300, UpdateChecker.parseVersionCode("1.0.7"))
        assertEquals(107301, UpdateChecker.parseVersionCode("v1.0.7-Fix-1"))
        assertEquals(107301, UpdateChecker.parseVersionCode("1.0.7 Fix 1"))
        assertEquals(107302, UpdateChecker.parseVersionCode("v1.0.7-Fix2"))
        assertEquals(100250, UpdateChecker.parseVersionCode("v1.0.0-Beta5"))
        assertEquals(100250, UpdateChecker.parseVersionCode("1.0.0 Beta 5"))
        assertEquals(107221, UpdateChecker.parseVersionCode("v1.0.7-Beta-2-Fix-1"))
        assertEquals(159130, UpdateChecker.parseVersionCode("v1.5.9-Alpha3"))
        assertEquals(159134, UpdateChecker.parseVersionCode("v1.5.9-Alpha-3-Fix-4"))
        assertEquals(107301, UpdateChecker.parseVersionCode("107301"))
    }

    @Test
    fun `parseVersionCode rejects invalid or out of range inputs`() {
        assertNull(UpdateChecker.parseVersionCode(""))
        assertNull(UpdateChecker.parseVersionCode("latest"))
        assertNull(UpdateChecker.parseVersionCode("v1.0.7-Fix-10"))
        assertNull(UpdateChecker.parseVersionCode("v1.0.7-Beta-12"))
        assertNull(UpdateChecker.parseVersionCode("v1.0.10"))
    }

    @Test
    fun `parseRelease parses Fix tag and falls back to body Version Code`() {
        val fixRelease = GitHubRelease(
            tagName = "v1.0.7-Fix-1",
            name = "1.0.7 Fix 1",
            body = "Version Code: 107301",
            assets = listOf(
                GitHubAsset(
                    name = "Ala Mobile Tool 1.0.7 Fix 1.apk",
                    browserDownloadUrl = "https://example.com/a.apk",
                    size = 1024L,
                )
            )
        )
        val parsed = UpdateChecker.parseRelease(fixRelease)
        assertEquals(107301, parsed?.latestVersionCode)
        assertEquals("1.0.7 Fix 1", parsed?.latestVersionName)
        assertEquals("v1.0.7-Fix-1", parsed?.tagName)

        val bodyFallbackRelease = GitHubRelease(
            tagName = "hotfix-custom-tag",
            name = "Custom Hotfix",
            body = "## Release\nVersion Code: 108302\n",
            assets = emptyList()
        )
        val fallbackParsed = UpdateChecker.parseRelease(bodyFallbackRelease)
        assertEquals(108302, fallbackParsed?.latestVersionCode)
    }

    @Test
    fun `formatVersionCode is inverse of parseVersionCode`() {
        assertEquals("1.0.7", UpdateChecker.formatVersionCode(107300))
        assertEquals("1.0.7 Fix 1", UpdateChecker.formatVersionCode(107301))
        assertEquals("1.0.7 Beta 2", UpdateChecker.formatVersionCode(107220))
        assertEquals("1.0.7 Beta 2 Fix 1", UpdateChecker.formatVersionCode(107221))
        assertEquals("1.5.9 Alpha 3", UpdateChecker.formatVersionCode(159130))
        assertNull(UpdateChecker.formatVersionCode(0))
        assertNull(UpdateChecker.formatVersionCode(107310))
    }

    @Test
    fun `ForceUpdateGate toast texts explicitly mention QQ 群文件 and Fix version`() {
        val outdatedGame = ForceUpdateGate.buildToastText(
            gameMismatch = true,
            gameMismatchKind = ForceUpdateGate.GameMismatchKind.GAME_OUTDATED,
            npatchMismatch = false,
            moduleOutdated = false,
            notLoggedIn = false,
            loginDetectedAfterGate = false,
            installedGameVersion = "8.1.0",
            expectedGameVersion = "8.1.0 Fix 7",
            expectedFixReminder = "（注意看清 Fix 7 后缀）",
            currentModuleVersion = "1.0.7 Fix 1",
            latestModuleVersion = null,
        )
        assertEquals(
            "当前游戏版本 8.1.0 过旧，功能失效，请到 QQ 群文件下载 Ala Mobile Pro 8.1.0 Fix 7（注意看清 Fix 7 后缀）！",
            outdatedGame
        )

        val moduleOutdated = ForceUpdateGate.buildToastText(
            gameMismatch = false,
            gameMismatchKind = ForceUpdateGate.GameMismatchKind.NONE,
            npatchMismatch = false,
            moduleOutdated = true,
            notLoggedIn = false,
            loginDetectedAfterGate = false,
            installedGameVersion = "8.1.0 Fix 7",
            expectedGameVersion = "8.1.0 Fix 7",
            expectedFixReminder = "（注意看清 Fix 7 后缀）",
            currentModuleVersion = "1.0.7",
            latestModuleVersion = "1.0.7 Fix 1",
        )
        assertEquals(
            "模块已更新，当前 Ala Mobile Tool 1.0.7 功能失效，请到 Ala Mobile Tool、GitHub 或 QQ 群文件下载 Ala Mobile Tool 1.0.7 Fix 1（注意看清 Fix 版本号）！",
            moduleOutdated
        )
    }
}
