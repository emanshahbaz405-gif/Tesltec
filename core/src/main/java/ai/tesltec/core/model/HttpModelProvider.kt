package ai.tesltec.core.model

import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

enum class ProviderKind { OPENAI, ANTHROPIC, GEMINI, OPENAI_COMPATIBLE }

data class ProviderConfig(
    val id: String,
    val kind: ProviderKind,
    val model: String,
    val endpoint: String? = null,
    val enabled: Boolean = true,
)

fun interface ApiKeySource {
    /** Resolve a secret at request time. Implementations must not log or persist the returned value. */
    fun getApiKey(providerId: String): String?
}

/** HTTP adapters for OpenAI, Anthropic, Gemini and OpenAI-compatible SSE endpoints. */
class HttpModelProvider(
    private val config: ProviderConfig,
    private val apiKeys: ApiKeySource,
    private val client: OkHttpClient = defaultClient(),
) : ModelProvider {
    override val id: String = config.id

    override suspend fun complete(messages: List<ModelMessage>): ModelMessage =
        withContext(Dispatchers.IO) {
            val request = buildRequest(messages, streaming = false)
            client.newCall(request).execute().use { response ->
                val text = readBoundedBody(response)
                if (!response.isSuccessful) httpError(response.code)
                val json = JSONObject(text)
                ModelMessage("assistant", extractText(config.kind, json))
            }
        }

    @OptIn(InternalCoroutinesApi::class)
    override suspend fun stream(
        messages: List<ModelMessage>,
        onChunk: suspend (String) -> Unit,
    ): ModelMessage = withContext(Dispatchers.IO) {
        val request = buildRequest(messages, streaming = true)
        val call = client.newCall(request)
        val job = currentCoroutineContext()[kotlinx.coroutines.Job]
        val cancellation = job?.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause ->
            if (cause is kotlinx.coroutines.CancellationException) call.cancel()
        }
        val collected = StringBuilder()
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    // Read no provider error body: it may contain private request details.
                    httpError(response.code)
                }
                val body = response.body ?: error("پاسخ جریانی خالی است.")
                val contentType = body.contentType()?.toString().orEmpty()
                require(contentType.contains("text/event-stream", ignoreCase = true)) {
                    "نوع پاسخ ارائه‌دهنده برای Streaming معتبر نیست."
                }
                val source = body.byteStream()
                BufferedReader(InputStreamReader(source, Charsets.UTF_8)).use { reader ->
                    var eventName: String? = null
                    var data = StringBuilder()
                    var totalBytes = 0
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val line = reader.readLine() ?: break
                        totalBytes += line.toByteArray(Charsets.UTF_8).size + 1
                        require(totalBytes <= MAX_RESPONSE_BYTES) { "پاسخ مدل بیش از حد مجاز است." }
                        if (line.isEmpty()) {
                            val payload = data.toString().trim()
                            if (eventName == "error") {
                                throw IllegalStateException("ارائه‌دهنده در جریان پاسخ خطا اعلام کرد.")
                            }
                            if (payload.isNotEmpty() && payload != "[DONE]") {
                                val delta = extractDelta(config.kind, eventName, payload)
                                if (delta.isNotEmpty()) {
                                    collected.append(delta)
                                    onChunk(delta)
                                }
                            }
                            if (payload == "[DONE]" || eventName == "message_stop") break
                            eventName = null
                            data = StringBuilder()
                        } else if (line.startsWith("event:")) {
                            eventName = line.substringAfter(':').trim()
                        } else if (line.startsWith("data:")) {
                            if (data.isNotEmpty()) data.append('\n')
                            data.append(line.substringAfter(':').trimStart())
                        }
                    }
                    // Some servers close the stream without the final blank separator.
                    val trailing = data.toString().trim()
                    if (trailing.isNotEmpty() && trailing != "[DONE]") {
                        val delta = extractDelta(config.kind, eventName, trailing)
                        if (delta.isNotEmpty()) {
                            collected.append(delta)
                            onChunk(delta)
                        }
                    }
                }
            }
        } catch (failure: IOException) {
            // OkHttp reports Call.cancel() as IOException while execute()/readLine() unwinds.
            // If cancellation initiated this I/O failure, preserve structured coroutine
            // cancellation instead of propagating a transport exception to the parent scope.
            if (!currentCoroutineContext().isActive) {
                throw CancellationException("Streaming request was cancelled").also {
                    it.initCause(failure)
                }
            }
            throw failure
        } finally {
            cancellation?.dispose()
        }
        require(collected.isNotEmpty()) { "جریان مدل بدون متن پایان یافت." }
        ModelMessage("assistant", collected.toString())
    }

    private fun buildRequest(messages: List<ModelMessage>, streaming: Boolean): Request {
        validateInput(messages)
        val apiKey = apiKeys.getApiKey(config.id)?.takeIf(String::isNotBlank)
            ?: error("کلید API برای این ارائه‌دهنده تنظیم نشده است.")
        require(apiKey.length <= 4096) { "کلید API نامعتبر است." }

        val endpoint = resolveEndpoint(streaming)
        val payload = when (config.kind) {
            ProviderKind.OPENAI, ProviderKind.OPENAI_COMPATIBLE -> openAiPayload(messages, streaming)
            ProviderKind.ANTHROPIC -> anthropicPayload(messages, streaming)
            ProviderKind.GEMINI -> geminiPayload(messages)
        }
        val builder = Request.Builder()
            .url(endpoint)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", if (streaming) "text/event-stream" else "application/json")
            .header("User-Agent", "Tesltec-Android")

        when (config.kind) {
            ProviderKind.OPENAI, ProviderKind.OPENAI_COMPATIBLE -> builder.header("Authorization", "Bearer $apiKey")
            ProviderKind.ANTHROPIC -> builder.header("x-api-key", apiKey).header("anthropic-version", "2023-06-01")
            ProviderKind.GEMINI -> builder.header("x-goog-api-key", apiKey)
        }
        return builder.build()
    }

    private fun validateInput(messages: List<ModelMessage>) {
        require(config.enabled) { "ارائه‌دهنده غیرفعال است." }
        require(config.id.matches(Regex("[A-Za-z0-9_.-]{1,64}"))) { "شناسه ارائه‌دهنده نامعتبر است." }
        require(config.model.matches(Regex("[A-Za-z0-9._:/-]{1,160}"))) { "مدل انتخاب‌شده معتبر نیست." }
        require(messages.isNotEmpty()) { "پیام گفتگو خالی است." }
        require(messages.sumOf { it.content.length } <= MAX_PROMPT_CHARS) { "متن گفتگو بیش از حد مجاز است." }
    }

    private fun resolveEndpoint(streaming: Boolean): String {
        val raw = config.endpoint ?: when (config.kind) {
            ProviderKind.OPENAI -> "https://api.openai.com/v1/chat/completions"
            ProviderKind.ANTHROPIC -> "https://api.anthropic.com/v1/messages"
            ProviderKind.GEMINI -> {
                val method = if (streaming) "streamGenerateContent?alt=sse" else "generateContent"
                "https://generativelanguage.googleapis.com/v1beta/models/${config.model}:$method"
            }
            ProviderKind.OPENAI_COMPATIBLE -> error("برای ارائه‌دهنده سازگار، نشانی HTTPS لازم است.")
        }
        require(raw.length <= 2048 && raw.none(Char::isWhitespace)) { "نشانی ارائه‌دهنده بیش از حد طولانی یا دارای فاصله است." }
        val uri = runCatching { URI(raw) }.getOrElse {
            throw IllegalArgumentException("ساختار نشانی ارائه‌دهنده معتبر نیست.")
        }
        require(uri.scheme.equals("https", ignoreCase = true)) { "فقط نشانی HTTPS پذیرفته می‌شود." }
        require(!uri.host.isNullOrBlank() && uri.userInfo == null && uri.fragment == null &&
            (uri.port == -1 || uri.port in 1..65535)) {
            "نشانی ارائه‌دهنده معتبر نیست."
        }
        require(uri.rawQuery == null || (config.kind == ProviderKind.GEMINI && streaming && uri.rawQuery == "alt=sse")) {
            "پارامترهای query در نشانی ارائه‌دهنده پذیرفته نمی‌شوند."
        }
        return raw
    }

    private fun openAiPayload(messages: List<ModelMessage>, streaming: Boolean) = JSONObject()
        .put("model", config.model)
        .put("stream", streaming)
        .put("messages", JSONArray().apply {
            messages.forEach { put(JSONObject().put("role", normalizeRole(it.role)).put("content", it.content)) }
        })

    private fun anthropicPayload(messages: List<ModelMessage>, streaming: Boolean): JSONObject {
        val system = messages.filter { it.role == "system" }.joinToString("\n") { it.content }
        val body = JSONObject().put("model", config.model).put("max_tokens", 4096).put("stream", streaming)
            .put("messages", JSONArray().apply {
                messages.filter { it.role != "system" }.forEach {
                    put(JSONObject().put("role", if (it.role == "assistant") "assistant" else "user").put("content", it.content))
                }
            })
        if (system.isNotBlank()) body.put("system", system)
        return body
    }

    private fun geminiPayload(messages: List<ModelMessage>): JSONObject {
        val system = messages.filter { it.role == "system" }.joinToString("\n") { it.content }
        val body = JSONObject().put("contents", JSONArray().apply {
            messages.filter { it.role != "system" }.forEach {
                put(JSONObject().put("role", if (it.role == "assistant") "model" else "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", it.content))))
            }
        })
        if (system.isNotBlank()) body.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
        return body
    }

    private fun extractDelta(kind: ProviderKind, event: String?, raw: String): String {
        val json = runCatching { JSONObject(raw) }.getOrElse {
            throw IllegalStateException("رویداد دریافتی از ارائه‌دهنده JSON معتبر نیست.")
        }
        if (json.has("error")) {
            throw IllegalStateException("ارائه‌دهنده در جریان پاسخ خطا برگرداند.")
        }
        return when (kind) {
            ProviderKind.OPENAI, ProviderKind.OPENAI_COMPATIBLE ->
                json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")?.optString("content").orEmpty()
                    .takeUnless { it == "null" }.orEmpty()
            ProviderKind.ANTHROPIC -> if (event == "content_block_delta" || json.optString("type") == "content_block_delta") {
                json.optJSONObject("delta")?.optString("text").orEmpty().takeUnless { it == "null" }.orEmpty()
            } else ""
            ProviderKind.GEMINI ->
                json.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                    ?.let { parts -> (0 until parts.length()).mapNotNull { parts.optJSONObject(it)?.optString("text")?.takeIf(String::isNotBlank) }.joinToString("") }.orEmpty()
        }
    }

    private fun readBoundedBody(response: Response): String {
        val body = response.body ?: error("پاسخ خالی از ارائه‌دهنده دریافت شد.")
        val output = java.io.ByteArrayOutputStream()
        body.byteStream().use { input ->
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= MAX_RESPONSE_BYTES) { "پاسخ مدل بیش از حد مجاز است." }
                output.write(buffer, 0, count)
            }
        }
        return output.toString(Charsets.UTF_8.name())
    }

    private fun httpError(status: Int): Nothing =
        error("درخواست مدل ناموفق بود (HTTP $status). متن پاسخ برای جلوگیری از افشای اطلاعات ثبت نمی‌شود.")

    private fun normalizeRole(role: String): String =
        if (role == "assistant" || role == "system" || role == "user") role else "user"

    private fun extractText(kind: ProviderKind, json: JSONObject): String {
        val text = when (kind) {
            ProviderKind.OPENAI, ProviderKind.OPENAI_COMPATIBLE ->
                json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content")
            ProviderKind.ANTHROPIC ->
                json.optJSONArray("content")?.let { parts ->
                    (0 until parts.length()).mapNotNull { parts.optJSONObject(it)?.takeIf { p -> p.optString("type") == "text" }?.optString("text") }.joinToString("\n")
                }
            ProviderKind.GEMINI ->
                json.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                    ?.let { parts -> (0 until parts.length()).mapNotNull { parts.optJSONObject(it)?.optString("text") }.joinToString("\n") }
        }
        return text?.takeIf(String::isNotBlank) ?: error("پاسخ مدل فاقد متن قابل استفاده است.")
    }

    companion object {
        private const val MAX_PROMPT_CHARS = 200_000
        private const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private fun defaultClient() = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(120, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }
}
