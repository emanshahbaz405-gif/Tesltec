package ai.tesltec.core.memory

data class MemoryRecord(
    val id: String,
    val projectId: String?,
    val category: String,
    val content: String,
    val sensitivity: String = "private",
    val priority: Int = 2,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val expiresAt: Long? = null,
    /** Null means shared with all assistants inside this project. */
    val assistantId: String? = null,
)
