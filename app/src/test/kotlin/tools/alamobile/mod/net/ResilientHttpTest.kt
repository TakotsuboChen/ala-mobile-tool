package tools.alamobile.mod.net

import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class ResilientHttpTest {

    @Test
    fun idempotentRequest_rotatesPoolAndRecoversFromBlackholeTimeout() {
        val server = MockWebServer()
        server.start()
        try {
            val client = ResilientHttp.RotatableClient(
                name = "test-idempotent",
                connectTimeoutMs = 1_000L,
                readTimeoutMs = 300L,
                writeTimeoutMs = 1_000L,
                callTimeoutMs = 600L,
                pingIntervalSeconds = 0L,
                rotateDebounceMs = 0L,
                useSystemProxy = false,
            )
            val before = client.client()
            // 首次连接模拟 TCP 黑洞（不回任何字节触发读超时），第二次在新连接上秒回 200。
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))

            val req = Request.Builder().url(server.url("/v1/health")).get().build()
            val body = client.execute(req, retryOnIoError = true).use { resp ->
                assertEquals(200, resp.code)
                resp.body?.string().orEmpty()
            }
            assertEquals("""{"ok":true}""", body)
            assertEquals(1L, client.rotationCount())
            assertNotSame(before, client.client())
            assertEquals(2, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun nonIdempotentRequest_rotatesPoolWithoutDuplicateRetry() {
        val server = MockWebServer()
        server.start()
        try {
            val client = ResilientHttp.RotatableClient(
                name = "test-write",
                connectTimeoutMs = 1_000L,
                readTimeoutMs = 300L,
                writeTimeoutMs = 1_000L,
                callTimeoutMs = 600L,
                pingIntervalSeconds = 0L,
                rotateDebounceMs = 0L,
                useSystemProxy = false,
            )
            val before = client.client()
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))

            val req = Request.Builder().url(server.url("/v1/laps")).get().build()
            try {
                client.execute(req, retryOnIoError = false).use { }
                fail("expected IOException")
            } catch (_: IOException) {
                // expected
            }
            assertEquals(1L, client.rotationCount())
            assertNotSame(before, client.client())
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun rotatePool_debouncesBurstRotationsUnlessForced() {
        val client = ResilientHttp.RotatableClient(
            name = "test-debounce",
            connectTimeoutMs = 1_000L,
            readTimeoutMs = 1_000L,
            writeTimeoutMs = 1_000L,
            pingIntervalSeconds = 0L,
            rotateDebounceMs = 5_000L,
            useSystemProxy = false,
        )
        assertTrue(client.rotatePool("first"))
        assertFalse(client.rotatePool("burst"))
        assertEquals(1L, client.rotationCount())
        assertTrue(client.rotatePool("net_switch", force = true))
        assertEquals(2L, client.rotationCount())
    }
}
