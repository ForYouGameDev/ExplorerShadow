package com.shadow.githubuploader

import com.shadow.githubuploader.github.DeviceCode
import com.shadow.githubuploader.github.DeviceFlow
import com.shadow.githubuploader.github.DeviceFlowException
import com.shadow.githubuploader.github.GitHubApi
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class DeviceFlowTest {
    private fun api(server: MockWebServer) = GitHubApi(
        OkHttpClient(), { "t" }, apiBase = server.url("/").toString().trimEnd('/'),
        oauthBase = server.url("/").toString().trimEnd('/'), requireHttps = false, sleeper = { sleeps += it },
    )

    private val sleeps = mutableListOf<Long>()
    private val code = DeviceCode("dc", "ABCD-1234", "https://github.com/login/device", 900, 5)
    private fun json(b: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(b)

    @Test fun pendingThenSlowDownThenSuccess() = runBlocking {
        val s = MockWebServer().apply {
            enqueue(json("""{"error":"authorization_pending"}"""))
            enqueue(json("""{"error":"slow_down","interval":10}"""))
            enqueue(json("""{"access_token":"tok","token_type":"bearer"}"""))
            start()
        }
        val token = DeviceFlow(api(s), { sleeps += it }).awaitToken("cid", code)
        assertEquals("tok", token)
        assertEquals(listOf(5000L, 5000L, 10000L), sleeps)
        s.shutdown()
    }

    @Test fun deniedAndExpired() = runBlocking {
        for ((err, reason) in listOf("access_denied" to DeviceFlowException.Reason.DENIED, "expired_token" to DeviceFlowException.Reason.EXPIRED)) {
            val s = MockWebServer().apply { enqueue(json("""{"error":"$err"}""")); start() }
            try {
                DeviceFlow(api(s), { }).awaitToken("cid", code); fail()
            } catch (e: DeviceFlowException) { assertEquals(reason, e.reason) }
            s.shutdown()
        }
    }
}
