package com.harugon.trode.timeline

import com.harugon.trode.time.FakeClock
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId

/** android.util.Log を使うので Robolectric で動かす */
@RunWith(RobolectricTestRunner::class)
class OverpassClientTest {

    private val clock = FakeClock(1_000_000L, ZoneId.of("Asia/Tokyo"))
    private val main = OverpassEndpoint("https://main.example/api/interpreter", "本家")
    private val backup = OverpassEndpoint("https://backup.example/api/interpreter", "予備")

    /** サーバーごとに決めた応答を返し、送った先を記録する */
    private class FakeServers(val responses: Map<String, () -> OverpassResponse>) {
        val sent = mutableListOf<String>()
        suspend fun send(endpoint: OverpassEndpoint, body: String): OverpassResponse {
            sent += endpoint.url
            return responses.getValue(endpoint.url)()
        }
    }

    private fun client(servers: FakeServers) = OverpassClient(clock, listOf(main, backup), transport = servers::send)

    @Test
    fun `本家が使えれば本家だけに送る`() = runBlocking {
        val servers = FakeServers(mapOf(main.url to { OverpassResponse.Ok("{}") }, backup.url to { OverpassResponse.Ok("{}") }))

        assertEquals(OverpassResult.Success("{}"), client(servers).post("q"))
        assertEquals(listOf(main.url), servers.sent)
    }

    @Test
    fun `本家が502なら予備へ送り直し、本家はしばらく休む`() = runBlocking {
        val servers = FakeServers(
            mapOf(main.url to { OverpassResponse.Unavailable("HTTP 502") }, backup.url to { OverpassResponse.Ok("ok") })
        )
        val client = client(servers)

        assertEquals(OverpassResult.Success("ok"), client.post("q"))
        assertEquals(listOf(main.url, backup.url), servers.sent)

        // 休んでいる間は、本家を飛ばして予備へ送る
        clock.advance(OverpassClient.MIN_INTERVAL_MS)
        client.post("q")
        assertEquals(listOf(main.url, backup.url, backup.url), servers.sent)
        assertFalse(client.isBusy())

        // 休みが明ければ、また本家から送る
        clock.advance(OverpassClient.BUSY_COOLDOWN_MS)
        client.post("q")
        assertEquals(main.url, servers.sent[3])
    }

    @Test
    fun `どのサーバーも使えなければ混雑として休み、休んでいる間は送らない`() = runBlocking {
        val servers = FakeServers(
            mapOf(main.url to { OverpassResponse.Unavailable("HTTP 504") }, backup.url to { OverpassResponse.Unavailable("HTTP 503") })
        )
        val client = client(servers)

        assertEquals(OverpassResult.Busy, client.post("q"))
        assertTrue(client.isBusy())
        assertEquals(OverpassResult.Busy, client.post("q"))
        assertEquals("休んでいる間は送らない", 2, servers.sent.size)
    }

    @Test
    fun `本家の応答を待つ間に送らなくてよくなったら、予備へは送らない`() = runBlocking {
        var wanted = true
        val servers = FakeServers(
            mapOf(
                main.url to { wanted = false; OverpassResponse.Unavailable("接続に失敗: timeout") },
                backup.url to { OverpassResponse.Ok("ok") }
            )
        )

        assertEquals(null, client(servers).post("q") { wanted })
        assertEquals(listOf(main.url), servers.sent)
    }

    @Test
    fun `問い合わせが受け付けられないときは、予備へ送り直さない`() = runBlocking {
        val servers = FakeServers(
            mapOf(main.url to { OverpassResponse.Rejected("HTTP 400") }, backup.url to { OverpassResponse.Ok("ok") })
        )

        assertEquals(OverpassResult.Failed, client(servers).post("q"))
        assertEquals(listOf(main.url), servers.sent)
    }

    @Test
    fun `200 でも時間切れ・メモリ不足を告げる応答は、一時的に使えないとみなす`() {
        val timedOut = """{"elements": [], "remark": "runtime error: Query timed out in \"query\" at line 3 after 26 seconds."}"""
        val memory = """{"elements": [], "remark": "runtime error: Query run out of memory using about 64 MB of RAM."}"""
        val fine = """{"elements": [{"type": "node", "id": 1}]}"""

        assertTrue(OverpassClient.classifyBody(timedOut) is OverpassResponse.Unavailable)
        assertTrue(OverpassClient.classifyBody(memory) is OverpassResponse.Unavailable)
        assertEquals(OverpassResponse.Ok(fine), OverpassClient.classifyBody(fine))
    }

    @Test
    fun `配信した設定で止めている間は送らない`() = runBlocking {
        val flags = com.harugon.trode.analytics.RemoteFlags()
        var calls = 0
        val client = OverpassClient(clock, listOf(main), flags) { _, _ -> calls++; OverpassResponse.Ok("{}") }
        flags.update { false }
        assertEquals(OverpassResult.Busy, client.post("q"))
        assertEquals(0, calls)
        flags.reset()
        assertEquals(OverpassResult.Success("{}"), client.post("q"))
    }
}
