package ai.tesltec.core.connectors

import ai.tesltec.core.model.ApiKeySource
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class McpHttpClientTest {
    @Test
    fun initializeAndListToolsAcceptsStreamableHttpSseAndPersistsSession() {
        val server = MockWebServer()
        val certificate = HeldCertificate.Builder()
            .addSubjectAlternativeName("localhost")
            .build()
        val handshake = HandshakeCertificates.Builder()
            .heldCertificate(certificate)
            .addTrustedCertificate(certificate.certificate)
            .build()
        server.useHttps(handshake.sslSocketFactory(), false)
        server.start()
        try {
            server.enqueue(MockResponse()
                .setHeader("Content-Type", "application/json")
                .setHeader("Mcp-Session-Id", "session-123")
                .setBody("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-03-26","capabilities":{}}}"""))
            server.enqueue(MockResponse().setResponseCode(202))
            server.enqueue(MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody("event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"tools\":[{\"name\":\"lookup\",\"annotations\":{\"readOnlyHint\":true}}]}}\n\n"))
            server.enqueue(MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody("""{"jsonrpc":"2.0","id":3,"result":{"content":[{"type":"text","text":"ok"}]}}"""))

            var persistedSession: String? = null
            val client = McpHttpClient(
                serverId = "test-server",
                endpoint = server.url("/mcp").toString(),
                credentials = ApiKeySource { null },
                approvalGate = McpApprovalGate { _, _, _ -> true },
                onSessionIdChanged = { persistedSession = it },
                client = OkHttpClient.Builder()
                    .sslSocketFactory(handshake.sslSocketFactory(), handshake.trustManager)
                    .hostnameVerifier { _, _ -> true }
                    .callTimeout(5, TimeUnit.SECONDS)
                    .build()
            )

            client.initialize()
            assertEquals("session-123", persistedSession)
            val tools = client.listTools()
            assertEquals("lookup", tools.getJSONObject(0).getString("name"))
            assertTrue(tools.getJSONObject(0).getJSONObject("annotations").getBoolean("readOnlyHint"))
            val toolResult = client.callTool("lookup", JSONObject().put("query", "test"))
            assertEquals(3, toolResult.getInt("id"))

            val initializeRequest = server.takeRequest()
            assertEquals("POST", initializeRequest.method)
            assertTrue(initializeRequest.getHeader("Accept")!!.contains("text/event-stream"))
            val initializedNotification = server.takeRequest()
            assertEquals("notifications/initialized", JSONObject(initializedNotification.body.readUtf8()).getString("method"))
            val listRequest = server.takeRequest()
            assertEquals("session-123", listRequest.getHeader("Mcp-Session-Id"))
            assertTrue(listRequest.getHeader("Accept")!!.contains("text/event-stream"))
            assertEquals("2025-03-26", listRequest.getHeader("MCP-Protocol-Version"))
            val toolRequest = server.takeRequest()
            assertEquals("tools/call", JSONObject(toolRequest.body.readUtf8()).getString("method"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun toolCallRequiresApprovalGate() {
        val server = MockWebServer()
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val handshake = HandshakeCertificates.Builder()
            .heldCertificate(certificate)
            .addTrustedCertificate(certificate.certificate)
            .build()
        server.useHttps(handshake.sslSocketFactory(), false)
        server.start()
        try {
            val client = McpHttpClient(
                serverId = "test-server",
                endpoint = server.url("/mcp").toString(),
                credentials = ApiKeySource { null },
                approvalGate = McpApprovalGate { _, _, _ -> false },
                client = OkHttpClient.Builder()
                    .sslSocketFactory(handshake.sslSocketFactory(), handshake.trustManager)
                    .hostnameVerifier { _, _ -> true }
                    .build()
            )
            val failure = runCatching { client.callTool("write", JSONObject()) }.exceptionOrNull()
            assertTrue(failure?.message.orEmpty().contains("تأیید کاربر"))
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }
}
