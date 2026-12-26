package ai.tesltec.core.model

import java.net.URI
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

data class ModelCatalogItem(
    val id: String,
    val displayName: String = id
)

/** Fetches models visible to the configured API key; it never invents fallback model IDs. */
class ModelCatalogDiscovery(
    private val apiKeys: ApiKeySource,
    private val client: OkHttpClient = defaultClient()
) {
    suspend fun discover(
        kind: ProviderKind,
        providerId: String,
        endpoint: String? = null
    ): List<ModelCatalogItem> = withContext(Dispatchers.IO) {
        require(providerId.matches(Regex("[A-Za-z0-9_.-]{1,64}"))) { "شناسه ارائه‌دهنده نامعتبر است." }
        val apiKey = apiKeys.getApiKey(providerId)?.takeIf(String::isNotBlank)
            ?: error("ابتدا کلید API این ارائه‌دهنده را در تنظیمات ذخیره کن.")
        require(apiKey.length <= 4096) { "کلید API نامعتبر است." }

        val url = catalogUrl(kind, endpoint)
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Accept", "application/json")
            .header("User-Agent", "Tesltec-Android")
            .apply {
                when (kind) {
                    ProviderKind.OPENAI, ProviderKind.OPENAI_COMPATIBLE ->
                        header("Authorization", "Bearer $apiKey")
                    ProviderKind.ANTHROPIC ->
                        header("x-api-key", apiKey).header("anthropic-version", "2023-06-01")
                    ProviderKind.GEMINI -> header("x-goog-api-key", apiKey)
                }
            }
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val reason = when (response.code) {
                    401 -> "کلید API رد شد (401)."
                    403 -> "این حساب اجازهٔ مشاهدهٔ فهرست مدل‌ها را ندارد (403)."
                    404 -> "نشانی فهرست مدل‌ها پیدا نشد (404)؛ Endpoint را بررسی کن."
                    429 -> "محدودیت درخواست ارائه‌دهنده فعال است (429). کمی بعد دوباره تلاش کن."
                    else -> "دریافت فهرست مدل‌ها ناموفق بود (HTTP ${response.code})."
                }
                error(reason)
            }
            val body = response.body?.string().orEmpty()
            require(body.length <= MAX_CATALOG_CHARS) { "پاسخ فهرست مدل‌ها بیش از حد مجاز است." }
            parseModels(kind, JSONObject(body))
        }
    }

    private fun catalogUrl(kind: ProviderKind, endpoint: String?): HttpUrl {
        val raw = endpoint?.takeIf(String::isNotBlank) ?: when (kind) {
            ProviderKind.OPENAI -> "https://api.openai.com/v1/chat/completions"
            ProviderKind.ANTHROPIC -> "https://api.anthropic.com/v1/messages"
            ProviderKind.GEMINI -> "https://generativelanguage.googleapis.com/v1beta/models"
            ProviderKind.OPENAI_COMPATIBLE -> error("برای ارائه‌دهندهٔ سازگار، ابتدا Endpoint را در تنظیمات ثبت کن.")
        }
        require(raw.length <= 2048 && raw.none(Char::isWhitespace)) { "Endpoint نامعتبر است." }
        val uri = URI(raw)
        require(uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() &&
            uri.userInfo == null && uri.fragment == null && uri.rawQuery == null &&
            (uri.port == -1 || uri.port in 1..65535)) { "فقط Endpoint معتبر HTTPS پذیرفته می‌شود." }

        val path = uri.rawPath.orEmpty().trimEnd('/')
        val catalogPath = when {
            kind == ProviderKind.GEMINI && path.endsWith("/models") -> path
            path.endsWith("/chat/completions") -> path.removeSuffix("/chat/completions") + "/models"
            path.endsWith("/messages") && kind == ProviderKind.ANTHROPIC -> path.removeSuffix("/messages") + "/models"
            path.endsWith("/models") -> path
            path.isBlank() -> "/v1/models"
            else -> "$path/models"
        }
        return okhttp3.HttpUrl.Builder()
            .scheme("https")
            .host(uri.host)
            .apply { if (uri.port != -1) port(uri.port) }
            .encodedPath(catalogPath)
            .build()
    }

    private fun parseModels(kind: ProviderKind, json: JSONObject): List<ModelCatalogItem> {
        val array = when (kind) {
            ProviderKind.GEMINI -> json.optJSONArray("models")
            ProviderKind.OPENAI, ProviderKind.OPENAI_COMPATIBLE, ProviderKind.ANTHROPIC -> json.optJSONArray("data")
        } ?: error("ساختار فهرست مدل‌ها از ارائه‌دهنده قابل شناسایی نیست.")

        val models = buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val rawId = when (kind) {
                    ProviderKind.GEMINI -> item.optString("name")
                    else -> item.optString("id")
                }.takeIf(String::isNotBlank) ?: continue
                val id = rawId.removePrefix("models/")
                if (!id.matches(Regex("[A-Za-z0-9._:/-]{1,160}"))) continue
                if (kind == ProviderKind.GEMINI) {
                    val methods = item.optJSONArray("supportedGenerationMethods")
                    if (methods != null && !methods.containsString("generateContent")) continue
                }
                val display = item.optString("display_name")
                    .takeIf(String::isNotBlank)
                    ?: item.optString("displayName").takeIf(String::isNotBlank)
                    ?: id
                add(ModelCatalogItem(id, display))
            }
        }
        return models.distinctBy { it.id }.sortedBy { it.id.lowercase() }
    }

    private fun JSONArray.containsString(value: String): Boolean =
        (0 until length()).any { optString(it) == value }

    companion object {
        private const val MAX_CATALOG_CHARS = 2 * 1024 * 1024
        private fun defaultClient() = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(40, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }
}
