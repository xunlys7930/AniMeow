package com.animeow.app.data.agent.llm

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.time.TimeSource
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LlmSseTimeoutTest {
    @Test
    fun `SSE keepalive does not satisfy first reply deadline`() = runBlocking {
        val (result, elapsed) = exchange(LlmSseClient(firstPacketTimeoutMs = 300L), ": keepalive\n\n")
        assertTrue("First-packet timeout must cancel the blocked read, took ${elapsed}ms", elapsed < 1_000)
        assertEquals("FIRST_PACKET_TIMEOUT", (result as LlmStreamOutcome.Failure).error.technicalDetail)
    }

    @Test
    fun `read stalls after first event are reported as stream idle timeout`() = runBlocking {
        val frame = """{"choices":[{"index":0,"delta":{"content":"前半句"}}]}"""
        val (result, elapsed) = exchange(LlmSseClient(readTimeoutMs = 250, firstPacketTimeoutMs = 2_000L), "data: $frame\n\n")
        assertTrue("Stream idle timeout took ${elapsed}ms", elapsed < 1_000)
        assertEquals("STREAM_IDLE_TIMEOUT", (result as LlmStreamOutcome.Failure).error.technicalDetail)
    }

    private suspend fun exchange(client: LlmSseClient, body: String): Pair<LlmStreamOutcome, Long> =
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val worker = thread(isDaemon = true) {
                try {
                    server.accept().use { socket ->
                        val request = socket.getInputStream().bufferedReader()
                        var contentLength = 0
                        while (true) {
                            val line = request.readLine()?.takeIf(String::isNotEmpty) ?: break
                            if (line.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLength = line.substringAfter(':').trim().toInt()
                            }
                        }
                        repeat(contentLength) { request.read() }
                        val response = socket.getOutputStream()
                        response.write(("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n" +
                            "Connection: close\r\n\r\n" + body).toByteArray())
                        response.flush()
                        Thread.sleep(1_300L)
                    }
                } catch (_: IOException) {
                    // Timeout closes the exchange before the scripted stream finishes.
                }
            }

            try {
                val started = TimeSource.Monotonic.markNow()
                val result = client.streamChatCompletion(
                    endpoint = "http://127.0.0.1:${server.localPort}",
                    apiKey = "sk-test-key",
                    model = "test",
                    messages = JSONArray(),
                    tools = null,
                    temperature = 0.2f,
                    onDelta = { _, _ -> },
                )
                result to started.elapsedNow().inWholeMilliseconds
            } finally {
                server.close()
                worker.join(2_000L)
            }
        }
}
