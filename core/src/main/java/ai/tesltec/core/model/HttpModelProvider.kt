package ai.tesltec.core.model

import java.net.URI
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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

/** One HTTP adapter for OpenAI, Anthropic, Gemini and OpenAI-compatible endpoints. */
class HttpModelProvider(
    private val config: ProviderConfig,
    private val apiKeys: ApiKeySource,
    private val client: OkHttpClient = defaultClient(),
) : ModelProvider {
    override val id: String = config.id

    override suspend fun complete(messages: List<ModelMessage>): ModelMessage = withContext(Dispatchers.IO) {
        require(config.enabled) { "ارائه‌دهنده غیرفعال است." }
        require(config.id.matches(Regex("[A-Za-z0-9_.-]{1,64}"))) { "شناسه ارائه‌دهنده نامعتبر است." }
        require(config.model.matches(Regex("[A-Za-z0-9._:/-]{1,160}"))) { "مدل انتخاب‌شده معتبر نیست." }
        require(messages.isNotEmpty()) { "پیام گفتگو خالی است." }
        require(messages.sumOf { it.content.length } <= MAX_PROMPT_CHARS) { "متن گفتگو بیش از حد مجاز است." }

        val apiKey = apiKeys.getApiKey(config.id)?.takeIf(String::isNotBlank)
            ?: error("کلید API برای این ارائه‌دهنده تنظیم نشده است.")
        require(apiKey.length <= 4096) { "کلید API نامعتبر است." }

        val endpoint = resolveEndpoint()
        val payload = when (config.kind) {
            ProviderKind.OPENAI, ProviderKind.OPENAI_COMPATIBLE -> openAiPayload(messages)
            ProviderKind.ANTHROPIC -> anthropicPayload(messages)
            ProviderKind.GEMINI -> geminiPayload(messages)
        }
        val requestBuilder = Request.Builder()
            .url(endpoint)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
            .header("User-Agent", "Tesltec-Android")

        when (config.kind) {
            ProviderKind.OPENAI, ProviderKind.OPENAI_COMPATIBLE ->
                requestBuilder.header("Authorization", "Bearer $apiKey")
            ProviderKind.ANTHROPIC -> requestBuilder
                .header("x-api-key", apiKey)
                .header("anthropic-version", "2023-06-01")
            ProviderKind.GEMINI -> requestBuilder.header("x-goog-api-key", apiKey)
        }

        client.newCall(requestBuilder.build()).execute().use { response ->
            val body = response.body ?: error("پاسخ خالی از ارائه‌دهنده دریافت شد.")
            val text = body.byteStream().use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_RESPONSE_BYTES) { "پاسخ مدل بیش از حد مجاز است." }
                    output.write(buffer, 0, count)
                }
                output.toString(Charsets.UTF_8.name())
            }
            if (!response.isSuccessful) {
                val status = response.code
                error("درخواست مدل ناموفق بود (HTTP $status). متن پاسخ برای جلوگیری از افشای اطلاعات ثبت نمی‌شود.")
            }
            val json = JSONObject(text)
            ModelMessage("assistant", extractText(config.kind, json))
        }
    }

    private fun resolveEndpoint(): String {
        val raw = config.endpoint ?: when (config.kind) {
            ProviderKind.OPENAI -> "https://api.openai.com/v1/chat/completions"
            ProviderKind.ANTHROPIC -> "https://api.anthropic.com/v1/messages"
            ProviderKind.GEMINI -> "https://generativelanguage.googleapis.com/v1beta/models/${config.model}:generateContent"
            ProviderKind.OPENAI_COMPATIBLE -> error("برای ارائه‌دهنده سازگار، نشانی HTTPS لازم است.")
        }
        val uri = URI(raw)
        require(uri.scheme.equals("https", ignoreCase = true)) { "فقط نشانی HTTPS پذیرفته می‌شود." }
        require(!uri.host.isNullOrBlank() && uri.userInfo == null && uri.fragment == null && uri.rawQuery == null) {
            "نشانی ارائه‌دهنده معتبر نیست."
        }
        return raw
    }

    private fun openAiPayload(messages: List<ModelMessage>) = JSONObject()
        .put("model", config.model)
        .put("messages", JSONArray().apply {
            messages.forEach { put(JSONObject().put("role", normalizeRole(it.role)).put("content", it.content)) }
        })

    private fun anthropicPayload(messages: List<ModelMessage>): JSONObject {
        val system = messages.filter { it.role == "system" }.joinToString("\n") { it.content }
        val body = JSONObject()
            .put("model", config.model)
            .put("max_tokens", 4096)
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
                put(JSONObject()
                    .put("role", if (it.role == "assistant") "model" else "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", it.content))))
            }
        })
        if (system.isNotBlank()) body.put("systemInstruction", JSONObject()
            .put("parts", JSONArray().put(JSONObject().put("text", system))))
        return body
    }

    private fun normalizeRole(role: String): String =
        if (role == "assistant" || role == "system" || role == "user") role else "user"

    private fun extractText(kind: ProviderKind, json: JSONObject): String {
        val text = when (kind) {
            ProviderKind.OPENAI, ProviderKind.OPENAI_COMPATIBLE ->
                json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content")
            ProviderKind.ANTHROPIC ->
                json.optJSONArray("content")?.let { parts ->
                    (0 until parts.length()).mapNotNull { parts.optJSONObject(it)?.takeIf { p -> p.optString("type") == "text" }?.optString("text") }
                        .joinToString("\n")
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
