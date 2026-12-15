package com.animeow.app.data.remote

import com.animeow.app.data.preferences.BangumiApiMode
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BangumiMyCollectionsDirectTest {
    private fun startStubServer(
        onRequest: (requestLine: String, headers: Map<String, String>) -> Pair<Int, String>,
    ): Pair<ServerSocket, Thread> {
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val worker = thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                socket.use { client ->
                    val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
                    val requestLine = reader.readLine() ?: return@use
                    val headers = linkedMapOf<String, String>()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        val idx = line.indexOf(':')
                        if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                    }
                    val (status, body) = onRequest(requestLine, headers)
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    val reason = if (status == 200) "OK" else "Bad Gateway"
                    val responseHead = "HTTP/1.1 $status $reason\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                    client.getOutputStream().apply {
                        write(responseHead.toByteArray(Charsets.UTF_8))
                        write(bytes)
                        flush()
                    }
                }
            }
        }
        return server to worker
    }

    @Test
    fun fetchMyAnimeCollectionsUsesNormalizedUsernameAndDoesNotFallbackToPublicMirror() {
        val requests = CopyOnWriteArrayList<Pair<String, String?>>()
        val (server, _) = startStubServer { requestLine, headers ->
            val target = requestLine.split(' ').getOrNull(1).orEmpty()
            requests += target to headers["authorization"]
            200 to """{"total":1,"limit":50,"offset":0,"data":[{"subject_id":42,"type":3,"ep_status":2,"rate":8,"subject":{"id":42,"name":"Test","name_cn":"测试","type":2}}]}"""
        }
        try {
            val baseUrl = "http://127.0.0.1:${server.localPort}"
            val service = BangumiService(
                client = JsonHttpClient(connectTimeoutMs = 2_000, readTimeoutMs = 2_000),
                modeOverride = BangumiApiMode.AUTO,
                officialBaseUrl = baseUrl,
            )
            val result = runBlocking {
                service.fetchMyAnimeCollections(accessToken = "tok-1", username = "@custom user")
            }
            assertEquals(1, result.items.size)
            assertEquals(1, requests.size)
            val (pathAndQuery, auth) = requests.single()
            assertTrue(pathAndQuery.startsWith("/v0/users/custom%20user/collections?"))
            assertFalse(pathAndQuery.contains("/v0/users/-/"))
            assertEquals("Bearer tok-1", auth)

            // 默认公开镜像配置下，官方 502 不应回退到默认公开代理（否则会剥离 Authorization 丢掉私密收藏）
            val (failingServer, _) = startStubServer { _, _ -> 502 to """{"error":"bad gateway"}""" }
            try {
                val failingService = BangumiService(
                    client = JsonHttpClient(connectTimeoutMs = 2_000, readTimeoutMs = 2_000),
                    modeOverride = BangumiApiMode.PROXY_FIRST,
                    officialBaseUrl = "http://127.0.0.1:${failingServer.localPort}",
                )
                val failure = runCatching {
                    runBlocking { failingService.fetchMyAnimeCollections(accessToken = "tok-1", username = "custom") }
                }.exceptionOrNull()
                assertTrue(failure is RemoteHttpException)
                assertEquals(502, (failure as RemoteHttpException).statusCode)
            } finally {
                failingServer.close()
            }
        } finally {
            server.close()
        }
    }
}
