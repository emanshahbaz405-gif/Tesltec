package ai.tesltec.core.connectors

import ai.tesltec.core.model.ApiKeySource
import java.net.URI
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

fun interface McpApprovalGate {
    /** Must return true only after a visible, per-call user approval. */
    fun approve(serverId: String, toolName: String, arguments: JSONObject): Boolean
}

/** MCP Streamable HTTP client with bounded JSON and SSE response handling. */
class McpHttpClient(
    private val serverId: String,
    private val endpoint: String,
    private val credentials: ApiKeySource,
    private val approvalGate: McpApprovalGate,
    initialSessionId: String? = null,
    private val onSessionIdChanged: (String?) -> Unit = {},
    private val client: OkHttpClient = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).callTimeout(45, TimeUnit.SECONDS).retryOnConnectionFailure(false).build()
) {
    private var sessionId: String? = initialSessionId
    private var requestId = 0
    private var protocolVersion = "2025-03-26"

    init {
        require(serverId.matches(Regex("[A-Za-z0-9_.-]{1,64}")))
        val uri = URI(endpoint)
        require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null && uri.fragment == null && uri.rawQuery == null) {
            "سرور MCP باید نشانی HTTPS معتبر داشته باشد."
        }
    }

    @Synchronized
    fun initialize(): JSONObject {
        val response = call("initialize", JSONObject()
            .put("protocolVersion", "2025-03-26")
            .put("capabilities", JSONObject())
            .put("clientInfo", JSONObject().put("name", "Tesltec Android").put("version", "0.1.0")))
        protocolVersion = response.optJSONObject("result")?.optString("protocolVersion")
            ?.takeIf(String::isNotBlank) ?: "2025-03-26"
        sendInitializedNotification()
        return response
    }

    @Synchronized
    fun listTools(): JSONArray = call("tools/list", JSONObject()).optJSONObject("result")
        ?.optJSONArray("tools") ?: JSONArray()

    @Synchronized
    fun callTool(toolName: String, arguments: JSONObject): JSONObject {
        require(toolName.matches(Regex("[A-Za-z0-9_.-]{1,128}")))
        require(arguments.toString().length <= MAX_ARGUMENT_CHARS)
        check(approvalGate.approve(serverId, toolName, JSONObject(arguments.toString()))) {
            "اجرای ابزار MCP بدون تأیید کاربر مجاز نیست."
        }
        return call("tools/call", JSONObject().put("name", toolName).put("arguments", arguments))
    }

    private fun sendInitializedNotification() {
        val payload = JSONObject()
            .put("jsonrpc", "2.0")
            .put("method", "notifications/initialized")
        val builder = Request.Builder().url(endpoint)
            .header("Accept", "application/json, text/event-stream")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
        sessionId?.let { builder.header("Mcp-Session-Id", it) }
        builder.header("MCP-Protocol-Version", protocolVersion)
        val token = credentials.getApiKey("mcp.$serverId")
        if (!token.isNullOrBlank()) builder.header("Authorization", "Bearer $token")
        client.newCall(builder.build()).execute().use { response ->
            updateSession(response.header("Mcp-Session-Id"))
            require(response.isSuccessful) { "اعلان شروع نشست MCP ناموفق بود." }
            // Streamable HTTP servers may acknowledge a notification with HTTP 202 and no body.
            if (response.code != 202 && response.body != null) {
                val type = response.header("Content-Type").orEmpty()
                if (type.contains("application/json", true) || type.contains("text/event-stream", true)) {
                    readBoundedBody(response.body?.byteStream(), MAX_RESPONSE_CHARS)
                }
            }
        }
    }

    private fun call(method: String, params: JSONObject): JSONObject {
        val token = credentials.getApiKey("mcp.$serverId")
        val payload = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", ++requestId)
            .put("method", method)
            .put("params", params)
        val builder = Request.Builder()
            .url(endpoint)
            .header("Accept", "application/json, text/event-stream")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
        if (!token.isNullOrBlank()) builder.header("Authorization", "Bearer $token")
        sessionId?.let { builder.header("Mcp-Session-Id", it) }
        if (method != "initialize") builder.header("MCP-Protocol-Version", protocolVersion)
        client.newCall(builder.build()).execute().use { response ->
            updateSession(response.header("Mcp-Session-Id"))
            if (!response.isSuccessful) error("درخواست MCP ناموفق بود (HTTP ${response.code}).")
            val contentType = response.header("Content-Type").orEmpty()
            val raw = readBoundedBody(response.body?.byteStream(), MAX_RESPONSE_CHARS)
            val json = when {
                contentType.contains("application/json", true) -> JSONObject(raw)
                contentType.contains("text/event-stream", true) -> parseSseResponse(raw, payload.getInt("id"))
                else -> error("نوع پاسخ سرور MCP پشتیبانی نمی‌شود.")
            }
            require(json.optString("jsonrpc") == "2.0") { "نسخه JSON-RPC پاسخ MCP معتبر نیست." }
            require(json.optInt("id", Int.MIN_VALUE) == payload.getInt("id")) {
                "شناسه پاسخ JSON-RPC با درخواست MCP مطابقت ندارد."
            }
            if (json.has("error")) error("سرور MCP خطای JSON-RPC برگرداند.")
            return json
        }
    }

    private fun updateSession(receivedSession: String?) {
        if (receivedSession != null && receivedSession != sessionId) {
            sessionId = receivedSession
            onSessionIdChanged(receivedSession)
        }
    }

    /** Extracts the JSON-RPC response from a Streamable HTTP SSE message stream. */
    private fun parseSseResponse(raw: String, expectedId: Int): JSONObject {
        val data = StringBuilder()
        fun parseEvent(): JSONObject? {
            val payload = data.toString().trim()
            data.setLength(0)
            if (payload.isBlank() || payload == "[DONE]") return null
            val candidate = runCatching { JSONObject(payload) }.getOrNull() ?: return null
            return if (candidate.optInt("id", Int.MIN_VALUE) == expectedId) candidate else null
        }
        raw.lineSequence().forEach { line ->
            when {
                line.isEmpty() -> parseEvent()?.let { return it }
                line.startsWith(":") -> Unit
                line.startsWith("data:") -> {
                    if (data.isNotEmpty()) data.append('\n')
                    data.append(line.substringAfter(":").trimStart())
                }
            }
        }
        parseEvent()?.let { return it }
        error("پاسخ متناظر JSON-RPC در جریان SSE دریافت نشد.")
    }

    private fun readBoundedBody(input: java.io.InputStream?, maxBytes: Int): String {
        if (input == null) return ""
        return input.use { stream ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                total += count
                require(total <= maxBytes) { "پاسخ MCP بیش از حد مجاز است." }
                output.write(buffer, 0, count)
            }
            output.toString(Charsets.UTF_8.name())
        }
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private const val MAX_ARGUMENT_CHARS = 64 * 1024
        private const val MAX_RESPONSE_CHARS = 2 * 1024 * 1024
    }
}
