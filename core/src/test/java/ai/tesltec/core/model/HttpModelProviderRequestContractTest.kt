package ai.tesltec.core.model

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test

class HttpModelProviderRequestContractTest {
    private lateinit var server: MockWebServer
    private lateinit var client: okhttp3.OkHttpClient

    @Before fun setUp() {
        server = MockWebServer()
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        server.useHttps(serverTls.sslSocketFactory(), false)
        server.start()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        client = okhttp3.OkHttpClient.Builder()
            .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
            .build()
    }

    @After fun tearDown() { server.shutdown() }

    @Test fun openAiCompleteRequestUsesExpectedHeadersAndPayload() = runBlockingTest {
        server.enqueue(jsonResponse("""{"choices":[{"message":{"content":"ok"}}]}"""))
        provider(ProviderKind.OPENAI).complete(messages())
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1/chat/completions", request.path)
        assertEquals("Bearer test-secret", request.getHeader("Authorization"))
        assertEquals("application/json", request.getHeader("Accept"))
        val body = JSONObject(request.body.readUtf8())
        assertEquals("unit-model", body.getString("model"))
        assertEquals(false, body.getBoolean("stream"))
        assertEquals("user", body.getJSONArray("messages").getJSONObject(0).getString("role"))
    }

    @Test fun anthropicCompleteRequestUsesExpectedHeadersAndPayload() = runBlockingTest {
        server.enqueue(jsonResponse("""{"content":[{"type":"text","text":"ok"}]}"""))
        provider(ProviderKind.ANTHROPIC).complete(listOf(ModelMessage("system", "system rules"), ModelMessage("user", "hello")))
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1/messages", request.path)
        assertEquals("test-secret", request.getHeader("x-api-key"))
        assertEquals("2023-06-01", request.getHeader("anthropic-version"))
        val body = JSONObject(request.body.readUtf8())
        assertEquals("unit-model", body.getString("model"))
        assertEquals(4096, body.getInt("max_tokens"))
        assertEquals("system rules", body.getString("system"))
        assertEquals("user", body.getJSONArray("messages").getJSONObject(0).getString("role"))
    }

    @Test fun geminiCompleteRequestUsesExpectedPathHeaderAndPayload() = runBlockingTest {
        server.enqueue(jsonResponse("""{"candidates":[{"content":{"parts":[{"text":"ok"}]}}]}"""))
        provider(ProviderKind.GEMINI).complete(listOf(ModelMessage("system", "system rules"), ModelMessage("user", "hello")))
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1beta/models/unit-model:generateContent", request.path)
        assertEquals("test-secret", request.getHeader("x-goog-api-key"))
        val body = JSONObject(request.body.readUtf8())
        assertEquals("user", body.getJSONArray("contents").getJSONObject(0).getString("role"))
        assertEquals("system rules", body.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text"))
    }

    @Test fun openAiCompatibleCompleteRequestUsesCustomEndpointAndOpenAiContract() = runBlockingTest {
        server.enqueue(jsonResponse("""{"choices":[{"message":{"content":"ok"}}]}"""))
        provider(ProviderKind.OPENAI_COMPATIBLE).complete(messages())
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/custom/v1/chat/completions", request.path)
        assertEquals("Bearer test-secret", request.getHeader("Authorization"))
        val body = JSONObject(request.body.readUtf8())
        assertEquals("unit-model", body.getString("model"))
        assertEquals(false, body.getBoolean("stream"))
    }

    @Test fun allFourProvidersSendStreamingAcceptAndProviderSpecificAuth() = runBlockingTest {
        val cases = listOf(
            Triple(ProviderKind.OPENAI, "data: {\"choices\":[{\"delta\":{\"content\":\"a\"}}]}\n\ndata: [DONE]\n\n", "Authorization"),
            Triple(ProviderKind.ANTHROPIC, "event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"delta\":{\"text\":\"a\"}}\n\nevent: message_stop\ndata: {}\n\n", "x-api-key"),
            Triple(ProviderKind.GEMINI, "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"a\"}]}}]}\n\n", "x-goog-api-key"),
            Triple(ProviderKind.OPENAI_COMPATIBLE, "data: {\"choices\":[{\"delta\":{\"content\":\"a\"}}]}\n\ndata: [DONE]\n\n", "Authorization")
        )
        for ((kind, sse, authHeader) in cases) {
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(sse))
            val chunks = mutableListOf<String>()
            val result = provider(kind, streaming = true).stream(messages()) { chunks += it }
            assertEquals("a", result.content)
            assertEquals(listOf("a"), chunks)
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("text/event-stream", request.getHeader("Accept"))
            assertNotNull(request.getHeader(authHeader))
            if (kind == ProviderKind.GEMINI) {
                assertEquals("/v1beta/models/unit-model:streamGenerateContent?alt=sse", request.path)
            } else {
                val expectedPath = when (kind) {
                    ProviderKind.ANTHROPIC -> "/v1/messages"
                    ProviderKind.OPENAI_COMPATIBLE -> "/custom/v1/chat/completions"
                    else -> "/v1/chat/completions"
                }
                assertEquals(expectedPath, request.path)
                assertEquals(true, JSONObject(request.body.readUtf8()).getBoolean("stream"))
            }
        }
    }

    private fun provider(kind: ProviderKind, streaming: Boolean = false) = HttpModelProvider(
        ProviderConfig(
            id = kind.name.lowercase(),
            kind = kind,
            model = "unit-model",
            endpoint = when (kind) {
                ProviderKind.OPENAI -> "https://localhost:${server.port}/v1/chat/completions"
                ProviderKind.ANTHROPIC -> "https://localhost:${server.port}/v1/messages"
                ProviderKind.GEMINI -> if (streaming) "https://localhost:${server.port}/v1beta/models/unit-model:streamGenerateContent?alt=sse" else "https://localhost:${server.port}/v1beta/models/unit-model:generateContent"
                ProviderKind.OPENAI_COMPATIBLE -> "https://localhost:${server.port}/custom/v1/chat/completions"
            }
        ),
        ApiKeySource { "test-secret" },
        client
    )

    private fun messages() = listOf(ModelMessage("user", "hello"))
    private fun jsonResponse(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
    private suspend fun runBlockingTest(block: suspend () -> Unit) = kotlinx.coroutines.runBlocking { block() }
}
