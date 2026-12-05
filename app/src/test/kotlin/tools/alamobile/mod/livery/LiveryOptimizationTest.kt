package tools.alamobile.mod.livery

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import okio.GzipSink
import okio.buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class LiveryOptimizationTest {

    @After
    fun tearDown() {
        LiveryClient.baseUrlOverrideForTest = null
        LiveryClient.authTokenOverrideForTest = null
        LiveryClient.cdnStallCheckAfterMsForTest = null
        LiveryClient.cdnMinSpeedBpsForTest = null
        LiveryClient.invalidateMarketCache()
    }

    @Test
    fun shouldAttachPaddockAuth_onlyAllowsSameHostOrRelativePath() {
        val base = "https://paddock.takotsubo.cloud"
        assertTrue(LiveryClient.shouldAttachPaddockAuth("/v1/liveries/blobs/1/1", base))
        assertTrue(LiveryClient.shouldAttachPaddockAuth("https://paddock.takotsubo.cloud/v1/liveries/blobs/1/1", base))
        assertTrue(LiveryClient.shouldAttachPaddockAuth("https://PADDOCK.TAKOTSUBO.CLOUD/v1/test", base))

        assertFalse(LiveryClient.shouldAttachPaddockAuth("https://livery.takotsubo.cloud/liveries/blobs/1.aliv", base))
        assertFalse(LiveryClient.shouldAttachPaddockAuth("https://livery-bak.takotsubo.cloud/a.aliv?auth_key=x", base))
        assertFalse(LiveryClient.shouldAttachPaddockAuth("", base))
        assertFalse(LiveryClient.shouldAttachPaddockAuth("not-a-valid-url", base))
    }

    @Test
    fun selectPreferredBlobUrls_prefersCdnUrlAndDeduplicates() {
        assertEquals(
            listOf("https://cdn.example/a.aliv?auth_key=1", "/v1/liveries/blobs/id1/1"),
            LiveryClient.selectPreferredBlobUrls(" https://cdn.example/a.aliv?auth_key=1 ", " /v1/liveries/blobs/id1/1 "),
        )
        assertEquals(
            listOf("/v1/liveries/blobs/id1/1"),
            LiveryClient.selectPreferredBlobUrls("", "/v1/liveries/blobs/id1/1"),
        )
        assertEquals(
            listOf("https://cdn.example/a.aliv"),
            LiveryClient.selectPreferredBlobUrls("https://cdn.example/a.aliv", "https://cdn.example/a.aliv"),
        )
        assertTrue(LiveryClient.selectPreferredBlobUrls(" ", "").isEmpty())
    }

    @Test
    fun parseMarketPageJson_handlesNullSentinelAndEras() {
        val fullItem = JSONObject()
            .put("id", "pack-1")
            .put("category", "real_special")
            .put("pack_kind", "pack")
            .put("is_original", true)
            .put("era", 1)
            .put("season_year", 2026)
            .put("gp_id", 22)
            .put("gp_name", "拉斯维加斯大奖赛")
            .put("title", "测试涂装")
            .put("cover_url", "https://livery.takotsubo.cloud/liveries/previews/p1.jpg")
            .put("bundle_version", 3L)
            .put("download_count", 42L)
            .put("owner_user_id", "u1")
            .put("owner_username", "Takotsubo")
            .put("updated_at", "2026-12-06 02:00")
            .put("item_count", 4)
            .put("has_livery", true)
            .put("has_suit", true)
            .put("has_helmet", false)
            .put("eras", JSONArray().put(0).put(1))

        val nullableItem = JSONObject()
            .put("id", "pack-2")
            .put("category", "fictional")
            .put("pack_kind", "single")
            .put("is_original", false)
            .put("era", JSONObject.NULL)
            .put("season_year", JSONObject.NULL)
            .put("gp_id", JSONObject.NULL)
            .put("gp_name", JSONObject.NULL)
            .put("title", "无年代单品")

        val page = LiveryClient.parseMarketPageJson(
            JSONObject()
                .put("total", 2)
                .put("items", JSONArray().put(fullItem).put(nullableItem)),
        )

        assertEquals(2, page.total)
        assertEquals(2, page.items.size)

        val p1 = page.items[0]
        assertEquals(1, p1.era)
        assertEquals(2026, p1.seasonYear)
        assertEquals(22, p1.gpId)
        assertEquals("拉斯维加斯大奖赛", p1.gpName)
        assertEquals(listOf(0, 1), p1.eras)
        assertTrue(p1.hasLivery && p1.hasSuit && !p1.hasHelmet)

        val p2 = page.items[1]
        assertNull(p2.era)
        assertNull(p2.seasonYear)
        assertNull(p2.gpId)
        assertEquals("", p2.gpName)
        assertTrue(p2.eras.isEmpty())
    }

    @Test
    fun chooseBestRowFilter_selectsOptimalFilterPerRowPattern() {
        val bpp = 4
        val width = 8
        val rowLen = width * bpp

        // 1. Identical to previous row -> Filter 2 (Up) produces all-zero residuals.
        val prevSame = ByteArray(rowLen) { (it * 13 + 5).toByte() }
        val outUp = ByteArray(1 + rowLen)
        val lenUp = LiveryPngProcessor.chooseBestRowFilter(prevSame.copyOf(), prevSame, bpp, outUp)
        assertEquals(1 + rowLen, lenUp)
        assertEquals(2.toByte(), outUp[0])
        assertArrayEquals(ByteArray(rowLen), outUp.copyOfRange(1, lenUp))

        // 2. Repeating RGBA pixel -> Filter 1 (Sub) yields zeros after first pixel, while prev differs widely.
        val currRepeat = ByteArray(rowLen) { idx ->
            when (idx % 4) {
                0 -> 20
                1 -> 40
                2 -> 60
                else -> 255
            }.toByte()
        }
        val prevNoisy = ByteArray(rowLen) { (120 - it * 7).toByte() }
        val outSub = ByteArray(1 + rowLen)
        val lenSub = LiveryPngProcessor.chooseBestRowFilter(currRepeat, prevNoisy, bpp, outSub)
        assertEquals(1 + rowLen, lenSub)
        assertEquals(1.toByte(), outSub[0])
        for (i in bpp until rowLen) {
            assertEquals(0.toByte(), outSub[1 + i])
        }

        // 3. Alternating small +/-2 pixels vs distant prev -> Filter 0 (None, SAD=64) beats Sub (SAD=120) and Up.
        val currTiny = ByteArray(rowLen) { idx -> if ((idx / bpp) % 2 == 0) 2 else (-2).toByte() }
        val prevFar = ByteArray(rowLen) { 120.toByte() }
        val outNone = ByteArray(1 + rowLen)
        LiveryPngProcessor.chooseBestRowFilter(currTiny, prevFar, bpp, outNone)
        assertEquals(0.toByte(), outNone[0])
        assertArrayEquals(currTiny, outNone.copyOfRange(1, 1 + rowLen))
    }

    @Test
    fun downloadBlobWithFallback_stripsAuthOnExternalCdnAndFallsBackWithAuth() {
        val cdnServer = MockWebServer()
        val paddockServer = MockWebServer()
        cdnServer.start()
        paddockServer.start()
        try {
            LiveryClient.baseUrlOverrideForTest = "http://127.0.0.1:${paddockServer.port}"
            LiveryClient.authTokenOverrideForTest = "secret-jwt-token"

            // Case 1: CDN URL uses "localhost" (distinct host from "127.0.0.1"), succeeds without Authorization header.
            val cdnUrl = "http://localhost:${cdnServer.port}/liveries/blobs/slot.aliv?auth_key=123"
            val cdnPayload = "ALIV1-FROM-CDN".toByteArray(StandardCharsets.UTF_8)
            cdnServer.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(cdnPayload)))

            val gotCdn = LiveryClient.downloadBlobWithFallback(cdnUrl, "/v1/liveries/blobs/item1/1")
            assertArrayEquals(cdnPayload, gotCdn)
            val cdnReq1 = cdnServer.takeRequest()
            assertNull(cdnReq1.getHeader("Authorization"))
            assertEquals(0, paddockServer.requestCount)

            // Case 2: CDN returns 503 -> falls back to backend blob_url?proxy=1 WITH Authorization Bearer header.
            cdnServer.enqueue(MockResponse().setResponseCode(503))
            val originPayload = "ALIV1-FROM-ORIGIN".toByteArray(StandardCharsets.UTF_8)
            paddockServer.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(originPayload)))

            val gotOrigin = LiveryClient.downloadBlobWithFallback(cdnUrl, "/v1/liveries/blobs/item1/1")
            assertArrayEquals(originPayload, gotOrigin)
            cdnServer.takeRequest()
            val originReq = paddockServer.takeRequest()
            assertEquals("/v1/liveries/blobs/item1/1?proxy=1", originReq.path)
            assertEquals("Bearer secret-jwt-token", originReq.getHeader("Authorization"))

            // Case 3: CDN trickles slowly below throughput floor -> stall guard cancels and switches to ?proxy=1!
            LiveryClient.cdnStallCheckAfterMsForTest = 120L
            LiveryClient.cdnMinSpeedBpsForTest = 500_000L
            val slowBody = Buffer().write(ByteArray(256 * 1024) { 0x41 })
            cdnServer.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(slowBody)
                    .throttleBody(1024, 60, java.util.concurrent.TimeUnit.MILLISECONDS),
            )
            paddockServer.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(originPayload)))
            assertEquals("/v1/b?k=1&proxy=1", LiveryClient.appendProxyBypassQuery("/v1/b?k=1"))
            assertEquals("/v1/b?k=1&proxy=1", LiveryClient.appendProxyBypassQuery("/v1/b?k=1&proxy=1"))

            val gotAfterStall = LiveryClient.downloadBlobWithFallback(cdnUrl, "/v1/liveries/blobs/item1/1")
            assertArrayEquals(originPayload, gotAfterStall)
            cdnServer.takeRequest()
            val fallbackReq2 = paddockServer.takeRequest()
            assertEquals("/v1/liveries/blobs/item1/1?proxy=1", fallbackReq2.path)
            assertEquals("Bearer secret-jwt-token", fallbackReq2.getHeader("Authorization"))
        } finally {
            cdnServer.shutdown()
            paddockServer.shutdown()
        }
    }

    @Test
    fun fetchMarket_transparentlyDecompressesGzipJsonAndSendsBearer() {
        val paddockServer = MockWebServer()
        paddockServer.start()
        try {
            LiveryClient.baseUrlOverrideForTest = "http://127.0.0.1:${paddockServer.port}"
            LiveryClient.authTokenOverrideForTest = "market-jwt-token"
            LiveryClient.invalidateMarketCache()

            val jsonBody = """{"total":1,"items":[{"id":"p1","category":"fictional","pack_kind":"single","is_original":true,"era":1,"title":"Gzip Pack","cover_url":"https://livery.takotsubo.cloud/liveries/previews/p1.jpg","item_count":1,"has_livery":true,"eras":[1]}]}"""
            val gzipped = Buffer()
            GzipSink(gzipped).buffer().use { sink ->
                sink.writeUtf8(jsonBody)
            }
            paddockServer.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Encoding", "gzip")
                    .setHeader("Content-Type", "application/json; charset=utf-8")
                    .setBody(gzipped),
            )

            val res = LiveryClient.fetchMarket(
                query = "",
                sort = "downloads",
                type = "all",
                era = "all",
                offset = 0,
                limit = 20,
                forceRefresh = true,
                context = null,
            )
            assertTrue("expected Result.Ok, got $res", res is LiveryClient.Result.Ok)
            val page = (res as LiveryClient.Result.Ok).data
            assertEquals(1, page.total)
            assertEquals("Gzip Pack", page.items.single().title)
            val req = paddockServer.takeRequest()
            assertEquals("Bearer market-jwt-token", req.getHeader("Authorization"))
        } finally {
            paddockServer.shutdown()
        }
    }

    @Test
    fun downloadPreviewWithFallback_routesExternalCdnErrorsAndStallsToOriginProxy() {
        val cdnServer = MockWebServer()
        val paddockServer = MockWebServer()
        cdnServer.start()
        paddockServer.start()
        try {
            val base = "http://127.0.0.1:${paddockServer.port}"
            LiveryClient.baseUrlOverrideForTest = base
            val cdnPreviewUrl = "http://localhost:${cdnServer.port}/liveries/previews/pack_1.jpg"
            assertEquals(
                "$base/api/public/liveries/previews/liveries/previews/pack_1.jpg?proxy=1",
                LiveryClient.resolvePreviewFallbackUrl(cdnPreviewUrl, base),
            )
            assertNull(LiveryClient.resolvePreviewFallbackUrl("$base/api/public/liveries/previews/liveries/previews/pack_1.jpg", base))

            // Case 1: CDN 502 -> falls back to /api/public/liveries/previews/...?proxy=1
            cdnServer.enqueue(MockResponse().setResponseCode(502))
            val jpgBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
            paddockServer.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(jpgBytes)))

            val got = LiveryClient.downloadPreviewWithFallback(cdnPreviewUrl, requiresAuth = false)
            assertArrayEquals(jpgBytes, got)
            cdnServer.takeRequest()
            val fbReq = paddockServer.takeRequest()
            assertEquals("/api/public/liveries/previews/liveries/previews/pack_1.jpg?proxy=1", fbReq.path)
            assertNull(fbReq.getHeader("Authorization"))
        } finally {
            cdnServer.shutdown()
            paddockServer.shutdown()
        }
    }
}
