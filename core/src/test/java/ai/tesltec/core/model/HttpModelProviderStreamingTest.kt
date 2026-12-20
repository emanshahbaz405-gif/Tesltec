package ai.tesltec.core.model

import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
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
        server.start()
        val trustAll = object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
        }
        val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(trustAll), SecureRandom()) }
        client = OkHttpClient.Builder().sslSocketFactory(ssl.socketFactory, trustAll)
            .hostnameVerifier { _, _ -> true }.build()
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

    private fun provider(kind: ProviderKind) = HttpModelProvider(
        ProviderConfig(
            id = kind.name.lowercase(),
            kind = kind,
            model = "test-model",
            endpoint = "https://localhost:${server.port}/v1/test".let {
                if (kind == ProviderKind.GEMINI) "https://localhost:${server.port}/v1beta/models/test-model:streamGenerateContent?alt=sse" else it
            }
        ),
        ApiKeySource { "test-secret" },
        client
    )
}
