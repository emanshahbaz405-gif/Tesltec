package ai.tesltec.core.memory

data class MemoryRecord(
    val id: String,
    val projectId: String?,
    val category: String,
    val content: String,
    val sensitivity: String = "private",
)
