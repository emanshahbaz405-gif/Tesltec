package ai.tesltec.core.model

/** Provider-neutral model interface; provider credentials must never be hardcoded in the APK. */
interface ModelProvider {
    val id: String
    suspend fun complete(messages: List<ModelMessage>): ModelMessage
}

data class ModelMessage(val role: String, val content: String)
