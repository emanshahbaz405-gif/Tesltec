package ai.tesltec.core.model

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HttpModelProviderStreamingTest {
    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient

    @Before fun setUp() {
        server = MockWebServer()
        // Force HTTP/1.1 so MockWebServer's mid-body disconnect policy is deterministic.
        server.protocols = listOf(Protocol.HTTP_1_1)
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        server.useHttps(serverTls.sslSocketFactory(), false)
        server.start()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        client = OkHttpClient.Builder()
            .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
            .build()
    }

    @After fun tearDown() { server.shutdown() }

    @Test fun openAiAndCompatibleEmitSseDeltas() = runBlocking {
        server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream")
            .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"Hello \"}}]}\n\n" +
                "data: {\"choices\":[{\"delta\":{\"content\":\"world\"}}]}\n\n" +
                "data: [DONE]\n\n"))
        val chunks = mutableListOf<String>()
        val result = provider(ProviderKind.OPENAI).stream(listOf(ModelMessage("user", "Hi"))) { chunks += it }
        assertEquals("Hello world", result.content)
        assertEquals(listOf("Hello ", "world"), chunks)
        assertTrue(server.takeRequest().body.readUtf8().contains("\"stream\":true"))

        server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream")
            .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"Compat\"}}]}\n\ndata: [DONE]\n\n"))
        val compatible = provider(ProviderKind.OPENAI_COMPATIBLE).stream(listOf(ModelMessage("user", "Hi"))) { }
        assertEquals("Compat", compatible.content)
    }

    @Test fun anthropicEmitsOnlyContentBlockText() = runBlocking {
        server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream")
            .setBody("event: message_start\ndata: {\"type\":\"message_start\"}\n\n" +
                "event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\"A\"}}\n\n" +
                "event: message_stop\ndata: {\"type\":\"message_stop\"}\n\n"))
        val result = provider(ProviderKind.ANTHROPIC).stream(listOf(ModelMessage("user", "Hi"))) { }
        assertEquals("A", result.content)
        assertTrue(server.takeRequest().body.readUtf8().contains("\"stream\":true"))
    }

    @Test fun geminiEmitsCandidateTextDeltas() = runBlocking {
        server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream")
            .setBody("data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Gem\"}]}}]}\n\n" +
                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"ini\"}]}}]}\n\n"))
        val result = provider(ProviderKind.GEMINI).stream(listOf(ModelMessage("user", "Hi"))) { }
        assertEquals("Gemini", result.content)
        assertTrue(server.takeRequest().path!!.contains("alt=sse"))
    }

    @Test fun cancellingRequestCancelsUnderlyingHttpCallPromptly() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val request = launch(Dispatchers.IO) { provider(ProviderKind.OPENAI).stream(listOf(ModelMessage("user", "Hi"))) { } }
        assertTrue("Request must reach server", server.takeRequest(2, TimeUnit.SECONDS) != null)
        request.cancel()
        withTimeout(2_000) { request.join() }
        assertTrue(request.isCancelled)
        assertEquals(1, server.requestCount)
    }

    @Test fun readTimeoutFailsIndependentlyOfConnectTimeout() = runBlocking {
        val shortClient = client.newBuilder().readTimeout(100, TimeUnit.MILLISECONDS).build()
        server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream")
            .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"late\"}}]}\n\n")
            .setBodyDelay(600, TimeUnit.MILLISECONDS))
        val failure = runCatching { provider(ProviderKind.OPENAI, shortClient).stream(listOf(ModelMessage("user", "Hi"))) { } }.exceptionOrNull()
        assertTrue(failure is java.net.SocketTimeoutException)
    }

    @Test fun disconnectedResponseBodyFailsAfterPartialText() = runBlocking {
        val first = "data: {\"choices\":[{\"delta\":{\"content\":\"part\"}}]}\n\n"
        val body = first + "data: \"" + "x".repeat(600) + "\"\n\n"
        server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream")
            .setChunkedBody(body, first.toByteArray(Charsets.UTF_8).size).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        var emitted = ""
        val failure = runCatching { provider(ProviderKind.OPENAI).stream(listOf(ModelMessage("user", "Hi"))) { emitted += it } }.exceptionOrNull()
        assertTrue(failure != null)
        assertEquals("part", emitted)
    }

    @Test fun providerErrorEventFailsWithoutReturningPartialAnswer() = runBlocking {
        server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream")
            .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"partial\"}}]}\n\n" +
                "event: error\ndata: {\"error\":{\"message\":\"private detail\"}}\n\n"))
        var emitted = ""
        val failure = runCatching {
            provider(ProviderKind.OPENAI).stream(listOf(ModelMessage("user", "Hi"))) { emitted += it }
        }.exceptionOrNull()
        assertTrue(failure != null)
        assertEquals("partial", emitted)
    }

    @Test fun nonEventStreamResponseIsRejected() = runBlocking {
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
            .setBody("{\"error\":{\"message\":\"not a stream\"}}"))
        val failure = runCatching {
            provider(ProviderKind.OPENAI).stream(listOf(ModelMessage("user", "Hi"))) { }
        }.exceptionOrNull()
        assertTrue(failure != null)
    }

    private fun provider(kind: ProviderKind, httpClient: OkHttpClient = client) = HttpModelProvider(
        ProviderConfig(
            id = kind.name.lowercase(),
            kind = kind,
            model = "test-model",
            endpoint = "https://localhost:${server.port}/v1/test".let {
                if (kind == ProviderKind.GEMINI) "https://localhost:${server.port}/v1beta/models/test-model:streamGenerateContent?alt=sse" else it
            }
        ),
        ApiKeySource { "test-secret" },
        httpClient
    )
}
