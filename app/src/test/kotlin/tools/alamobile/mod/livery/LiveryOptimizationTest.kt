package tools.alamobile.mod.livery

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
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
        LiveryClient.binaryRetryBackoffMsForTest = null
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

    @Test
    fun formatMb2_andSponsorDecimalCalculation_matchServerRounding() {
        assertEquals("0.00MB", LiveryConstants.formatMb2(0L))
        assertEquals("1.00MB", LiveryConstants.formatMb2(1024L * 1024L))
        assertEquals("1.50MB", LiveryConstants.formatMb2(1536L * 1024L))
        assertEquals("200.00MB", LiveryConstants.formatMb2(200L * 1024L * 1024L))

        assertEquals(555, LiveryQuotaInfo.parseYuanToCents("5.55"))
        assertEquals(100, LiveryQuotaInfo.parseYuanToCents("1"))
        assertEquals(10, LiveryQuotaInfo.parseYuanToCents("0.1"))
        assertEquals(10_000_000, LiveryQuotaInfo.parseYuanToCents("100000.00"))
        assertNull(LiveryQuotaInfo.parseYuanToCents("0"))
        assertNull(LiveryQuotaInfo.parseYuanToCents("0.00"))
        assertNull(LiveryQuotaInfo.parseYuanToCents("-5"))
        assertNull(LiveryQuotaInfo.parseYuanToCents("1.234"))
        assertNull(LiveryQuotaInfo.parseYuanToCents("100000.01"))
        assertNull(LiveryQuotaInfo.parseYuanToCents("abc"))

        val expected555 = (555L * 20L * 1024L * 1024L + 50L) / 100L
        assertEquals(expected555, LiveryQuotaInfo.calcSponsorBonusBytes(555, 20L))
        assertEquals(0L, LiveryQuotaInfo.calcSponsorBonusBytes(0, 20L))
    }

    @Test
    fun pngProcessor_quickInspectBytes_validatesSizeAndSignature() {
        val tiny = LiveryPngProcessor.quickInspectBytes(byteArrayOf(1, 2, 3))
        assertTrue(tiny.error != null)
        assertNull(tiny.fastPassThroughBytes)

        val notPng = ByteArray(64) { 0x42 }
        val nonPngRes = LiveryPngProcessor.quickInspectBytes(notPng)
        assertTrue(nonPngRes.error?.contains("PNG") == true)
    }

    @Test
    fun v4QuotaWithdrawAndFeedbackEndpoints_parseAndSendExpectedJson() {
        val server = MockWebServer()
        server.start()
        try {
            LiveryClient.baseUrlOverrideForTest = "http://127.0.0.1:${server.port}"
            LiveryClient.authTokenOverrideForTest = "v4-jwt"

            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"quota":{"year_month":"2026-12","unlimited":false,"base_quota_mb":200,"contrib_bonus_mb":20,"sponsor_bonus_mb_per_yuan":20,"base_bytes":209715200,"contrib_count":2,"contrib_bonus_bytes":41943040,"sponsor_total_cents":555,"sponsor_bonus_bytes":116391936,"limit_bytes":368050176,"used_bytes":1048576,"remaining_bytes":367001600}}""",
                ),
            )
            val qRes = LiveryClient.fetchQuota()
            assertTrue(qRes is LiveryClient.Result.Ok)
            val q = (qRes as LiveryClient.Result.Ok).data
            assertEquals("2026-12", q.yearMonth)
            assertEquals(555L, q.sponsorTotalCents)
            assertEquals(116391936L, q.sponsorBonusBytes)

            server.enqueue(
                MockResponse().setResponseCode(200).setBody("""{"withdrawn":true,"draft_submission_id":"draft-123"}"""),
            )
            val wdRes = LiveryClient.authorWithdrawPack("pack-1", saveToDraft = true)
            assertTrue(wdRes is LiveryClient.Result.Ok)
            assertEquals("draft-123", (wdRes as LiveryClient.Result.Ok).data)
            val reqQ = server.takeRequest()
            assertEquals("/v1/liveries/quota", reqQ.path)
            val reqWd = server.takeRequest()
            assertEquals("/v1/liveries/packs/pack-1/withdraw", reqWd.path)
            assertTrue(reqWd.body.readUtf8().contains(""""save_to_draft":true"""))

            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"claimed":true}"""))
            val clmRes = LiveryClient.claimModFeedback("fb-9")
            assertTrue(clmRes is LiveryClient.Result.Ok)
            assertEquals("/v1/liveries/mod/feedbacks/fb-9/claim", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun sortModQueues_pinsClaimedByMeFirstThenPendingThenOthersByCreatedAt() {
        fun mkSub(id: String, status: String, claimedByMe: Boolean, createdAt: String) = ModSubmissionInfo(
            id = id,
            submitterUsername = "u",
            actionType = "create_pack",
            targetPackId = null,
            status = status,
            category = "fictional",
            packKind = "pack",
            era = 1,
            seasonYear = null,
            gpName = "",
            title = id,
            itemCount = 1,
            slots = emptyList(),
            claimedUsername = if (status == "claimed" && !claimedByMe) "other" else "",
            claimedByMe = claimedByMe,
            claimExpiresAt = null,
            createdAt = createdAt,
        )

        val rawSubs = listOf(
            mkSub("p2", "pending", claimedByMe = false, "2026-12-06 10:02"),
            mkSub("o1", "claimed", claimedByMe = false, "2026-12-06 09:50"),
            mkSub("p1", "pending", claimedByMe = false, "2026-12-06 10:00"),
            mkSub("me", "claimed", claimedByMe = true, "2026-12-06 10:05"),
        )
        assertEquals(listOf("me", "p1", "p2", "o1"), sortModQueueForDisplay(rawSubs).map { it.id })

        fun mkFb(id: String, status: String, claimedByMe: Boolean, createdAt: String) = ModFeedbackInfo(
            id = id,
            packId = "p",
            packTitle = "t",
            claimedByMe = claimedByMe,
            reporterId = "r",
            reporterUsername = "r",
            content = "c",
            status = status,
            handleNote = "",
            handledUsername = "",
            penaltyKind = "none",
            penaltyDays = 0,
            createdAt = createdAt,
            updatedAt = createdAt,
            handledAt = null,
        )

        val rawFbs = listOf(
            mkFb("fp2", "pending", claimedByMe = false, "2026-12-06 11:02"),
            mkFb("fo1", "claimed", claimedByMe = false, "2026-12-06 10:50"),
            mkFb("fp1", "pending", claimedByMe = false, "2026-12-06 11:00"),
            mkFb("fme", "claimed", claimedByMe = true, "2026-12-06 11:05"),
        )
        assertEquals(listOf("fme", "fp1", "fp2", "fo1"), sortModFeedbacksForDisplay(rawFbs).map { it.id })

        // Releasing fme puts it back between fp1 and fp2 by createdAt
        val released = rawFbs.map {
            if (it.id == "fme") it.copy(status = "pending", claimedByMe = false) else it
        }
        assertEquals(listOf("fp1", "fp2", "fme", "fo1"), sortModFeedbacksForDisplay(released).map { it.id })
    }

    @Test
    fun liveryV5_magicBytesLocksAndUpdateNotesContract() {
        val jpgHeader = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val webpHeader = "RIFF0000WEBP".toByteArray()
        assertTrue(LiveryPngProcessor.isJpegBytes(jpgHeader))
        assertFalse(LiveryPngProcessor.isPngBytes(jpgHeader))
        assertTrue(LiveryPngProcessor.isPngBytes(pngHeader))
        assertFalse(LiveryPngProcessor.isJpegBytes(pngHeader))
        assertFalse(LiveryPngProcessor.isJpegBytes(webpHeader))
        assertFalse(LiveryPngProcessor.isPngBytes(webpHeader))

        val server = MockWebServer()
        server.start()
        try {
            LiveryClient.baseUrlOverrideForTest = server.url("/").toString().trimEnd('/')
            LiveryClient.authTokenOverrideForTest = "test-jwt"

            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"locked":true,"lock_key":"fictional:apex blue","expires_at_ms":1900000000000}""",
                ),
            )
            val lockRes = LiveryClient.acquireEditLock(
                sessionId = "sess-1",
                category = "fictional",
                title = "Apex Blue",
                forNewUpload = true,
            )
            assertTrue(lockRes is LiveryClient.Result.Ok)
            val lockData = (lockRes as LiveryClient.Result.Ok).data
            assertTrue(lockData.locked)
            assertEquals("fictional:apex blue", lockData.lockKey)
            val acqReq = server.takeRequest()
            assertEquals("/v1/liveries/locks/acquire", acqReq.path)
            assertTrue(acqReq.body.readUtf8().contains(""""session_id":"sess-1""""))

            server.enqueue(
                MockResponse().setResponseCode(409).setBody("""{"error":"当前正由「Tester」编辑中","code":"active_edit_lock"}"""),
            )
            val conflictRes = LiveryClient.acquireEditLock(
                sessionId = "sess-2",
                category = "fictional",
                title = "Apex Blue",
                forNewUpload = true,
            )
            assertTrue(conflictRes is LiveryClient.Result.Err)
            assertEquals(409, (conflictRes as LiveryClient.Result.Err).code)
            assertEquals("/v1/liveries/locks/acquire", server.takeRequest().path)

            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"exists":false,"opposite_era_exists":true,"expected_title":"2026 常规涂装（空力）","occupied_slots":[],"is_locked":true,"lock_message":"有人编辑中"}""",
                ),
            )
            val matchRes = LiveryClient.matchRealPack("real_regular", 2026, 1, null, sessionId = "sess-2")
            assertTrue(matchRes is LiveryClient.Result.Ok)
            val mr = (matchRes as LiveryClient.Result.Ok).data
            assertTrue(mr.isLocked)
            assertTrue(mr.oppositeEraExists)
            assertEquals("2026 常规涂装（空力）", mr.expectedTitle)
            assertEquals("有人编辑中", mr.lockMessage)
            assertTrue(server.takeRequest().path!!.contains("session_id=sess-2"))

            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"released":true}"""))
            val relRes = LiveryClient.releaseEditLock("sess-1")
            assertTrue(relRes is LiveryClient.Result.Ok)
            assertEquals("/v1/liveries/locks/release", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun downloadBinary_retriesOnMidStreamBodyAbortAnd5xxThenRecovers() {
        val server = MockWebServer()
        server.start()
        try {
            LiveryClient.baseUrlOverrideForTest = "http://127.0.0.1:${server.port}"
            LiveryClient.authTokenOverrideForTest = "trial-jwt"
            LiveryClient.binaryRetryBackoffMsForTest = longArrayOf(0L, 0L)

            val fullPayload = ByteArray(128 * 1024) { idx -> (idx % 251).toByte() }
            // Attempt 1: server drops TCP mid-body (simulates "Software caused connection abort").
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(Buffer().write(fullPayload))
                    .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
            )
            // Attempt 2: transient 502.
            server.enqueue(MockResponse().setResponseCode(502))
            // Attempt 3: succeeds with complete payload.
            server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(fullPayload)))

            val got = LiveryClient.downloadBinary("/v1/liveries/mod/submissions/sub1/trial-blob/1:17:suit", withAuth = true)
            assertArrayEquals(fullPayload, got)
            assertEquals(3, server.requestCount)

            // 404 must fail fast without wasteful retries.
            server.enqueue(MockResponse().setResponseCode(404))
            val missing = LiveryClient.downloadBinary("/v1/liveries/mod/submissions/sub1/trial-blob/1:99:suit", withAuth = true)
            assertNull(missing)
            assertEquals(4, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun shouldPruneOrphanTrialBlobs_preservesCacheWhileClaimActiveOrDownloading() {
        // Only prune when no active trial override, no active remote claim, and no download in flight.
        assertTrue(LiveryStore.shouldPruneOrphanTrialBlobs(hasActiveTrialInfo = false, hasActiveClaim = false, downloadInFlight = false))
        // Must preserve partial blobs for resume while moderator still holds claim or is actively downloading.
        assertFalse(LiveryStore.shouldPruneOrphanTrialBlobs(hasActiveTrialInfo = false, hasActiveClaim = true, downloadInFlight = false))
        assertFalse(LiveryStore.shouldPruneOrphanTrialBlobs(hasActiveTrialInfo = false, hasActiveClaim = false, downloadInFlight = true))
        assertFalse(LiveryStore.shouldPruneOrphanTrialBlobs(hasActiveTrialInfo = false, hasActiveClaim = true, downloadInFlight = true))
        assertFalse(LiveryStore.shouldPruneOrphanTrialBlobs(hasActiveTrialInfo = true, hasActiveClaim = false, downloadInFlight = false))
        assertFalse(LiveryStore.shouldPruneOrphanTrialBlobs(hasActiveTrialInfo = true, hasActiveClaim = true, downloadInFlight = false))
    }
}
