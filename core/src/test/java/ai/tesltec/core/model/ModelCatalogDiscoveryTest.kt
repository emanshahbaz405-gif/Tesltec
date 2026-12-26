package ai.tesltec.core.model

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ModelCatalogDiscoveryTest {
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

    @Test fun openAiCatalogUsesBearerAndReturnsOnlyServerModels() = runBlockingTest {
        server.enqueue(json("""{"data":[{"id":"gpt-z"},{"id":"gpt-a"}]}"""))
        val result = discovery().discover(ProviderKind.OPENAI, "openai", "https://localhost:${server.port}/v1/chat/completions")
        assertEquals(listOf("gpt-a", "gpt-z"), result.map { it.id })
        val request = server.takeRequest()
        assertEquals("/v1/models", request.path)
        assertEquals("Bearer test-secret", request.getHeader("Authorization"))
    }

    @Test fun anthropicCatalogUsesRequiredHeadersAndDisplayNames() = runBlockingTest {
        server.enqueue(json("""{"data":[{"id":"claude-x","display_name":"Claude X"}]}"""))
        val result = discovery().discover(
            ProviderKind.ANTHROPIC, "anthropic",
            "https://localhost:${server.port}/v1/messages"
        )
        assertEquals("Claude X", result.single().displayName)
        val request = server.takeRequest()
        assertEquals("/v1/models", request.path)
        assertEquals("test-secret", request.getHeader("x-api-key"))
        assertEquals("2023-06-01", request.getHeader("anthropic-version"))
    }

    @Test fun geminiCatalogFiltersModelsWithoutGenerateContent() = runBlockingTest {
        server.enqueue(json("""{"models":[
            {"name":"models/gemini-a","displayName":"Gemini A","supportedGenerationMethods":["generateContent"]},
            {"name":"models/embed-only","supportedGenerationMethods":["embedContent"]}
        ]}"""))
        val result = discovery().discover(
            ProviderKind.GEMINI, "gemini",
            "https://localhost:${server.port}/v1beta/models"
        )
        assertEquals(listOf("gemini-a"), result.map { it.id })
        val request = server.takeRequest()
        assertEquals("/v1beta/models", request.path)
        assertEquals("test-secret", request.getHeader("x-goog-api-key"))
        assertTrue(request.getHeader("Authorization").isNullOrEmpty())
    }

    @Test fun compatibleEndpointDerivesModelsPath() = runBlockingTest {
        server.enqueue(json("""{"data":[{"id":"vendor/model:v2"}]}"""))
        val result = discovery().discover(
            ProviderKind.OPENAI_COMPATIBLE, "custom",
            "https://localhost:${server.port}/custom/v1/chat/completions"
        )
        assertEquals("vendor/model:v2", result.single().id)
        assertEquals("/custom/v1/models", server.takeRequest().path)
    }

    @Test fun missingKeyDoesNotMakeNetworkRequest() = runBlockingTest {
        val failure = runCatching {
            ModelCatalogDiscovery(ApiKeySource { null }, client)
                .discover(ProviderKind.OPENAI, "openai")
        }.exceptionOrNull()
        assertTrue(failure?.message.orEmpty().contains("کلید API"))
        assertEquals(0, server.requestCount)
    }

    @Test fun unauthorizedResponseIsReportedWithoutReadingServerBody() = runBlockingTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("sensitive provider response"))
        val failure = runCatching {
            discovery().discover(ProviderKind.OPENAI, "openai", "https://localhost:${server.port}/v1/chat/completions")
        }.exceptionOrNull()
        assertTrue(failure?.message.orEmpty().contains("401"))
        assertEquals(1, server.requestCount)
    }

    private fun discovery() = ModelCatalogDiscovery(ApiKeySource { "test-secret" }, client)
    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
    private fun runBlockingTest(block: suspend () -> Unit) = kotlinx.coroutines.runBlocking { block() }
}
