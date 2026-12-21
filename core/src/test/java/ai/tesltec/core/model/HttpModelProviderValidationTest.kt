package ai.tesltec.core.model

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test

class HttpModelProviderValidationTest {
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

    @Test fun acceptsValidHttpsEndpointAndModel() = runBlockingTest {
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
            .setBody("""{"choices":[{"message":{"content":"ok"}}]}"""))
        val result = provider("https://localhost:${server.port}/v1/chat/completions", "vendor/model:v2")
            .complete(listOf(ModelMessage("user", "hello")))
        assertEquals("ok", result.content)
        assertEquals(1, server.requestCount)
    }

    @Test fun rejectsHttpEndpointBeforeNetworkRequest() = runBlockingTest { rejectsEndpoint("http://localhost:${server.port}/v1/chat/completions") }
    @Test fun rejectsEndpointWithUserInfo() = runBlockingTest { rejectsEndpoint("https://user:pass@localhost:${server.port}/v1/chat/completions") }
    @Test fun rejectsEndpointWithFragment() = runBlockingTest { rejectsEndpoint("https://localhost:${server.port}/v1/chat/completions#fragment") }
    @Test fun rejectsUnexpectedEndpointQuery() = runBlockingTest { rejectsEndpoint("https://localhost:${server.port}/v1/chat/completions?debug=true") }
    @Test fun rejectsEndpointContainingWhitespace() = runBlockingTest { rejectsEndpoint("https://localhost:${server.port}/v1/chat completions") }

    @Test fun rejectsInvalidModelValuesBeforeNetworkRequest() = runBlockingTest {
        for (invalidModel in listOf("", "model with spaces", "model?query", "x".repeat(161))) {
            val failure = runCatching {
                provider("https://localhost:${server.port}/v1/chat/completions", invalidModel)
                    .complete(listOf(ModelMessage("user", "hello")))
            }.exceptionOrNull()
            assertNotNull("Expected invalid model to be rejected: '$invalidModel'", failure)
        }
        assertEquals(0, server.requestCount)
    }

    @Test fun rejectsEmptyMessagesBeforeNetworkRequest() = runBlockingTest {
        val failure = runCatching {
            provider("https://localhost:${server.port}/v1/chat/completions").complete(emptyList())
        }.exceptionOrNull()
        assertNotNull(failure)
        assertEquals(0, server.requestCount)
    }

    private suspend fun rejectsEndpoint(endpoint: String) {
        val failure = runCatching {
            provider(endpoint).complete(listOf(ModelMessage("user", "hello")))
        }.exceptionOrNull()
        assertNotNull("Expected endpoint to be rejected: $endpoint", failure)
        assertEquals(0, server.requestCount)
    }

    private fun provider(endpoint: String, model: String = "unit-model") = HttpModelProvider(
        ProviderConfig("validation", ProviderKind.OPENAI, model, endpoint),
        ApiKeySource { "test-secret" },
        client
    )

    private fun runBlockingTest(block: suspend () -> Unit) = kotlinx.coroutines.runBlocking { block() }
}
