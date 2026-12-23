package ai.tesltec.app.tools

import ai.tesltec.app.memory.EncryptedProjectMemoryStore
import ai.tesltec.core.memory.MemoryRecord
import ai.tesltec.core.security.RiskLevel
import ai.tesltec.tools.TesltecTool
import ai.tesltec.tools.ToolDescriptor
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Read-only, project-scoped memory lookup exposed through the guarded tool registry. */
class ProjectMemoryListTool(
    private val store: EncryptedProjectMemoryStore
) : TesltecTool {
    override val descriptor = ToolDescriptor(
        id = "project_memory.list",
        title = "خواندن یادداشت‌های پروژه",
        risk = RiskLevel.READ_ONLY,
        requiresUserApproval = false
    )

    override suspend fun execute(arguments: Map<String, String>): String {
        require(arguments.keys == setOf("project_id")) { "پارامترهای ابزار معتبر نیستند." }
        val projectId = arguments.getValue("project_id")
        require(projectId.matches(Regex("[A-Za-z0-9_-]{1,80}")))
        return withContext(Dispatchers.IO) {
            store.listProject(projectId, 20)
                .filter { it.sensitivity != "sensitive" }
                .joinToString("\n") { "[${it.category}] ${it.content.take(1500)}" }
                .ifBlank { "برای این پروژه یادداشتی ذخیره نشده است." }
                .take(12_000)
        }
    }
}

/** A real local write operation. Registry approval is mandatory before this executes. */
class ProjectMemorySaveTool(
    private val store: EncryptedProjectMemoryStore
) : TesltecTool {
    override val descriptor = ToolDescriptor(
        id = "project_memory.save_note",
        title = "ذخیره یادداشت در حافظه پروژه",
        risk = RiskLevel.REVERSIBLE_WRITE,
        requiresUserApproval = true
    )

    override suspend fun execute(arguments: Map<String, String>): String {
        require(arguments.keys == setOf("project_id", "content")) { "پارامترهای ابزار معتبر نیستند." }
        val projectId = arguments.getValue("project_id")
        val content = arguments.getValue("content").trim()
        require(projectId.matches(Regex("[A-Za-z0-9_-]{1,80}"))) { "شناسه پروژه نامعتبر است." }
        require(content.isNotBlank() && content.length <= 4_000) { "متن یادداشت باید بین ۱ تا ۴۰۰۰ نویسه باشد." }
        val id = "tool_${UUID.randomUUID().toString().replace("-", "")}"
        withContext(Dispatchers.IO) {
            store.save(
                MemoryRecord(
                id = id,
                projectId = projectId,
                category = "user_note",
                content = content,
                sensitivity = "private",
                priority = 2,
                createdAt = System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis(),
                    expiresAt = null
                )
            )
        }
        return "یادداشت با شناسه $id در حافظه پروژه $projectId ذخیره شد."
    }
}
