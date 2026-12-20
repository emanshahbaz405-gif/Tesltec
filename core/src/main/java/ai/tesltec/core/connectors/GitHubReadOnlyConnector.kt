package ai.tesltec.core.connectors

import ai.tesltec.core.model.ApiKeySource
import java.net.URI
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/** Read-only GitHub connector. It never writes issues, files, branches or repositories. */
class GitHubReadOnlyConnector(
    private val credentials: ApiKeySource,
    private val client: OkHttpClient = OkHttpClient()
) {
    fun currentUser(): JSONObject = getJson("https://api.github.com/user")
    fun repository(owner: String, name: String): JSONObject {
        require(owner.matches(Regex("[A-Za-z0-9_.-]{1,100}")))
        require(name.matches(Regex("[A-Za-z0-9_.-]{1,100}")))
        return getJson("https://api.github.com/repos/$owner/$name")
    }

    private fun getJson(url: String): JSONObject {
        val token = credentials.getApiKey("github")?.takeIf(String::isNotBlank)
            ?: error("توکن GitHub در تنظیمات ذخیره نشده است.")
        val uri = URI(url)
        require(uri.scheme == "https" && uri.host == "api.github.com")
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            require(body.length <= MAX_RESPONSE_CHARS) { "پاسخ GitHub بیش از حد مجاز است." }
            if (!response.isSuccessful) error("درخواست GitHub ناموفق بود (HTTP ${response.code}).")
            return JSONObject(body)
        }
    }

    companion object { private const val MAX_RESPONSE_CHARS = 2 * 1024 * 1024 }
}
