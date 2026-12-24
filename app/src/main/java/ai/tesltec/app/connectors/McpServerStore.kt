package ai.tesltec.app.connectors

import android.content.Context
import ai.tesltec.app.security.AndroidApiKeyVault
import org.json.JSONArray
import org.json.JSONObject

data class McpServerRecord(
    val id: String,
    val name: String,
    val endpoint: String,
    val enabled: Boolean = true
)

/** Project-independent MCP endpoint metadata; credentials and session IDs remain encrypted in Android Keystore vault. */
class McpServerStore(context: Context, private val vault: AndroidApiKeyVault) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun list(): List<McpServerRecord> {
        val raw = preferences.getString(KEY_SERVERS, "[]") ?: "[]"
        val array = JSONArray(raw)
        return (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            McpServerRecord(
                id = item.getString("id"),
                name = item.getString("name"),
                endpoint = item.getString("endpoint"),
                enabled = item.optBoolean("enabled", true)
            )
        }
    }

    @Synchronized
    fun save(record: McpServerRecord, bearerToken: String? = null) {
        validate(record)
        val current = list().filterNot { it.id == record.id }.toMutableList()
        current += record
        require(current.size <= MAX_SERVERS) { "تعداد سرورهای MCP از حد مجاز بیشتر است." }
        val json = JSONArray().apply {
            current.sortedBy { it.id }.forEach { server ->
                put(JSONObject().put("id", server.id).put("name", server.name)
                    .put("endpoint", server.endpoint).put("enabled", server.enabled))
            }
        }
        require(bearerToken == null || bearerToken.length <= MAX_TOKEN_LENGTH)
        val previousToken = if (bearerToken != null) vault.getApiKey(tokenKey(record.id)) else null
        if (bearerToken != null) vault.put(tokenKey(record.id), bearerToken)
        try {
            check(preferences.edit().putString(KEY_SERVERS, json.toString()).commit()) {
                "ذخیره تنظیمات سرور MCP ناموفق بود."
            }
        } catch (error: Exception) {
            // Roll back the credential update if endpoint metadata could not be committed.
            if (bearerToken != null) {
                if (previousToken == null) vault.remove(tokenKey(record.id))
                else vault.put(tokenKey(record.id), previousToken)
            }
            throw error
        }
    }

    @Synchronized
    fun remove(serverId: String) {
        validateId(serverId)
        val updated = JSONArray().apply {
            list().filterNot { it.id == serverId }.forEach { server ->
                put(JSONObject().put("id", server.id).put("name", server.name)
                    .put("endpoint", server.endpoint).put("enabled", server.enabled))
            }
        }
        check(preferences.edit().putString(KEY_SERVERS, updated.toString()).commit())
        vault.remove(tokenKey(serverId))
        vault.remove(sessionKey(serverId))
    }

    fun token(serverId: String): String? = vault.getApiKey(tokenKey(serverId))
    fun sessionId(serverId: String): String? = vault.getApiKey(sessionKey(serverId))
    fun saveSessionId(serverId: String, sessionId: String?) {
        validateId(serverId)
        if (sessionId.isNullOrBlank()) vault.remove(sessionKey(serverId))
        else {
            require(sessionId.length <= MAX_SESSION_LENGTH)
            vault.put(sessionKey(serverId), sessionId)
        }
    }

    private fun validate(record: McpServerRecord) {
        validateId(record.id)
        require(record.name.isNotBlank() && record.name.length <= 80)
        val uri = java.net.URI(record.endpoint)
        require(uri.scheme == "https" && !uri.host.isNullOrBlank() &&
            uri.userInfo == null && uri.fragment == null && uri.rawQuery == null) {
            "نشانی سرور MCP باید HTTPS معتبر و بدون اطلاعات ورود باشد."
        }
    }

    private fun validateId(id: String) {
        require(id.matches(Regex("[A-Za-z0-9_.-]{1,48}")))
    }

    // Must match McpHttpClient's credential lookup key exactly.
    private fun tokenKey(id: String) = "mcp.$id"
    private fun sessionKey(id: String) = "mcp.session.$id"

    companion object {
        private const val PREFS = "tesltec_mcp_servers"
        private const val KEY_SERVERS = "servers"
        private const val MAX_SERVERS = 20
        private const val MAX_TOKEN_LENGTH = 4096
        private const val MAX_SESSION_LENGTH = 1024
    }
}
