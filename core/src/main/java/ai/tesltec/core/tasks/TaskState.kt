package ai.tesltec.core.tasks

enum class TaskStatus { QUEUED, RUNNING, WAITING_FOR_APPROVAL, COMPLETED, FAILED, CANCELLED }

data class TesltecTask(
    val id: String,
    val title: String,
    val status: TaskStatus = TaskStatus.QUEUED,
)
