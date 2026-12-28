package ai.tesltec.app.connectors

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import ai.tesltec.app.security.AndroidApiKeyVault
import ai.tesltec.core.connectors.McpApprovalGate
import ai.tesltec.core.connectors.McpHttpClient
import ai.tesltec.core.security.RiskLevel
import ai.tesltec.tools.TesltecTool
import ai.tesltec.tools.ToolDescriptor
import ai.tesltec.tools.ToolRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

@Composable
fun McpServerManager(
    context: Context,
    vault: AndroidApiKeyVault,
    registry: ToolRegistry,
    onStatus: (String) -> Unit
) {
    val store = remember { McpServerStore(context, vault) }
    val servers = remember { mutableStateListOf<McpServerRecord>().apply { addAll(runCatching { store.list() }.getOrDefault(emptyList())) } }
    val serverId = remember { mutableStateOf("") }
    val serverName = remember { mutableStateOf("") }
    val endpoint = remember { mutableStateOf("") }
    val token = remember { mutableStateOf("") }
    val discovered = remember { mutableStateListOf<String>() }
    val connecting = remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val clients = remember { mutableMapOf<String, McpHttpClient>() }
    
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("اتصال سرورهای MCP")
        OutlinedTextField(value = serverName.value, onValueChange = { serverName.value = it.take(80) },
            modifier = Modifier.fillMaxWidth(), label = { Text("نام سرور") }, singleLine = true)
        OutlinedTextField(value = serverId.value, onValueChange = { serverId.value = it.filter { c -> c.isLetterOrDigit() || c in "_.-" }.take(48) },
            modifier = Modifier.fillMaxWidth(), label = { Text("شناسه یکتا (انگلیسی)") }, singleLine = true)
        OutlinedTextField(value = endpoint.value, onValueChange = { endpoint.value = it.take(2048) },
            modifier = Modifier.fillMaxWidth(), label = { Text("نشانی HTTPS سرور MCP") }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
        OutlinedTextField(value = token.value, onValueChange = { token.value = it.take(4096) },
            modifier = Modifier.fillMaxWidth(), label = { Text("توکن Bearer (اختیاری)") },
            visualTransformation = PasswordVisualTransformation(), singleLine = true)
        Button(onClick = {
            runCatching {
                val id = serverId.value.trim()
                require(id.isNotBlank()) { "شناسه سرور را وارد کن." }
                store.save(McpServerRecord(id, serverName.value.trim(), endpoint.value.trim()), token.value.trim().takeIf { it.isNotBlank() })
                registry.list().filter { it.id.startsWith("mcp_${id}_") }
                    .forEach { registry.unregister(it.id) }
                clients.remove(id)
                servers.clear()
                servers.addAll(store.list())
                token.value = ""
                onStatus("سرور MCP ذخیره شد؛ توکن در Android Keystore رمزگذاری شد.")
            }.onFailure { onStatus(it.message ?: "ذخیره سرور MCP ناموفق بود.") }
        }, modifier = Modifier.fillMaxWidth()) { Text("ذخیره سرور") }

        servers.forEach { server ->
            Card(colors = CardDefaults.cardColors()) {
                Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${server.name} · ${server.id}")
                    Text(server.endpoint)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = !connecting.value, onClick = {
                            connecting.value = true
                            onStatus("در حال اتصال و کشف ابزارهای ${server.name}…")
                            scope.launch {
                                try {
                                    val client = clients[server.id] ?: McpHttpClient(
                                        serverId = server.id,
                                        endpoint = server.endpoint,
                                        credentials = vault,
                                        // ToolRegistry has already obtained explicit per-call user approval before execute().
                                        approvalGate = McpApprovalGate { _, _, _ -> true },
                                        initialSessionId = store.sessionId(server.id),
                                        onSessionIdChanged = { session -> store.saveSessionId(server.id, session) }
                                    ).also { clients[server.id] = it }
                                    val tools = withContext(Dispatchers.IO) {
                                        client.initialize()
                                        client.listTools()
                                    }
                                    val names = mutableListOf<String>()
                                    val discoveredIds = mutableSetOf<String>()
                                    for (index in 0 until tools.length()) {
                                        val item = tools.optJSONObject(index) ?: continue
                                        val name = item.optString("name").takeIf { it.isNotBlank() && it.length <= 128 } ?: continue
                                        val safeName = name.replace(Regex("[^A-Za-z0-9_.-]"), "_").take(40)
                                        val digest = MessageDigest.getInstance("SHA-256")
                                            .digest(name.toByteArray(Charsets.UTF_8))
                                            .take(6).joinToString("") { "%02x".format(it.toInt() and 0xff) }
                                        val registryId = "mcp_${server.id}_${safeName}_$digest"
                                        val annotations = item.optJSONObject("annotations")
                                        val readOnly = annotations?.optBoolean("readOnlyHint", false) == true
                                        val descriptor = ToolDescriptor(
                                            id = registryId,
                                            title = "${server.name}: ${name}".take(120),
                                            risk = if (readOnly) RiskLevel.READ_ONLY else RiskLevel.REVERSIBLE_WRITE,
                                            // readOnlyHint is supplied by the remote server and is not a security boundary.
                                            requiresUserApproval = true,
                                            description = item.optString("description").take(1000).ifBlank { null },
                                            inputSchemaJson = item.optJSONObject("inputSchema")?.toString()?.take(6000) ?: "{}"
                                        )
                                        discoveredIds += registryId
                                        registry.registerOrReplace(DiscoveredMcpTool(descriptor, name, client))
                                        val description = item.optString("description").take(240)
                                        names += "${name} · " + (if (readOnly) "فقط‌خواندنی (اعلام سرور) · نیازمند تأیید" else "نیازمند تأیید") +
                                            if (description.isNotBlank()) " · $description" else ""
                                    }
                                    registry.list()
                                        .filter { it.id.startsWith("mcp_${server.id}_") && it.id !in discoveredIds }
                                        .forEach { registry.unregister(it.id) }
                                    discovered.clear()
                                    discovered.addAll(names)
                                    onStatus("اتصال برقرار شد؛ ${names.size} ابزار کشف و به Registry افزوده شد.")
                                } catch (error: Exception) {
                                    onStatus(error.message?.take(400) ?: "اتصال یا کشف ابزارهای MCP ناموفق بود.")
                                } finally {
                                    connecting.value = false
                                }
                            }
                        }) { Text("اتصال و کشف ابزارها") }
                        Button(onClick = {
                            runCatching {
                                registry.list().filter { it.id.startsWith("mcp_${server.id}_") }
                                    .forEach { registry.unregister(it.id) }
                                store.remove(server.id)
                                servers.remove(server)
                                clients.remove(server.id)
                            }
                                .onSuccess { onStatus("سرور و اطلاعات محرمانه آن حذف شد.") }
                                .onFailure { onStatus(it.message ?: "حذف سرور ناموفق بود.") }
                        }) { Text("حذف") }
                    }
                }
            }
        }
        if (discovered.isNotEmpty()) {
            Text("ابزارهای کشف‌شده")
            discovered.forEach { Text("• $it") }
        }
    }
}

private class DiscoveredMcpTool(
    override val descriptor: ToolDescriptor,
    private val remoteName: String,
    private val client: McpHttpClient
) : TesltecTool {
    override suspend fun execute(arguments: Map<String, String>): String {
        require(arguments.keys == setOf("arguments_json")) { "ورودی ابزار MCP باید در arguments_json ارسال شود." }
        val raw = arguments.getValue("arguments_json")
        require(raw.length <= 64 * 1024) { "ورودی ابزار MCP بیش از حد مجاز است." }
        val parsed = JSONObject(raw)
        return withContext(Dispatchers.IO) {
            client.callTool(remoteName, parsed).toString()
        }
    }
}
