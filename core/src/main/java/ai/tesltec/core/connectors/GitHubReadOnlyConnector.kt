package ai.tesltec.core.connectors

import ai.tesltec.core.model.ApiKeySource
import java.net.URI
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/** Read-only GitHub connector. It never writes issues, files, branches or repositories. */
class GitHubReadOnlyConnector(
    private val credentials: ApiKeySource,
    private val client: OkHttpClient = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).callTimeout(45, TimeUnit.SECONDS).retryOnConnectionFailure(false).build()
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
            val body = readBoundedBody(response.body?.byteStream(), MAX_RESPONSE_CHARS)
            if (!response.isSuccessful) error("درخواست GitHub ناموفق بود (HTTP ${response.code}).")
            return JSONObject(body)
        }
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
                require(total <= maxBytes) { "پاسخ GitHub بیش از حد مجاز است." }
                output.write(buffer, 0, count)
            }
            output.toString(Charsets.UTF_8.name())
        }
    }

    companion object { private const val MAX_RESPONSE_CHARS = 2 * 1024 * 1024 }
}
