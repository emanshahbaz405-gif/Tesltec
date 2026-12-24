package ai.tesltec.app.tools

import ai.tesltec.app.memory.EncryptedProjectMemoryStore
import ai.tesltec.core.memory.MemoryRecord
import ai.tesltec.core.security.RiskLevel
import ai.tesltec.tools.TesltecTool
import ai.tesltec.tools.ToolDescriptor
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Project-bound read-only lookup; model arguments cannot select another project. */
class ProjectMemoryListTool(
    private val store: EncryptedProjectMemoryStore,
    private val activeProjectId: () -> String,
    private val activeAssistantId: () -> String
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
        require(projectId == activeProjectId()) { "دسترسی ابزار به پروژهٔ دیگری مجاز نیست." }
        return withContext(Dispatchers.IO) {
            store.listForAssistant(projectId, activeAssistantId(), 20)
                .filter { it.sensitivity != "sensitive" }
                .joinToString("\n") { "[${it.category}] ${it.content.take(1500)}" }
                .ifBlank { "برای این دستیار در پروژهٔ فعال یادداشتی ذخیره نشده است." }
                .take(12_000)
        }
    }
}

/** Local write is project-bound and registry approval remains mandatory. */
class ProjectMemorySaveTool(
    private val store: EncryptedProjectMemoryStore,
    private val activeProjectId: () -> String,
    private val activeAssistantId: () -> String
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
        require(projectId == activeProjectId()) { "ذخیره در پروژه‌ای غیر از پروژهٔ فعال مجاز نیست." }
        require(content.isNotBlank() && content.length <= 4_000) { "متن یادداشت باید بین ۱ تا ۴۰۰۰ نویسه باشد." }
        val assistant = activeAssistantId()
        val id = "tool_${UUID.randomUUID().toString().replace("-", "")}"
        withContext(Dispatchers.IO) {
            store.save(MemoryRecord(
                id = id,
                projectId = projectId,
                category = "user_note",
                content = content,
                sensitivity = "private",
                priority = 2,
                createdAt = System.currentTimeMillis(),
                assistantId = assistant.takeIf { it != "general" }
            ))
        }
        return "یادداشت با شناسه $id در حافظهٔ دستیار $assistant از پروژهٔ فعال ذخیره شد."
    }
}
