package ai.tesltec.core.model

/** Provider-neutral model interface; provider credentials must never be hardcoded in the APK. */
interface ModelProvider {
    val id: String
    suspend fun complete(messages: List<ModelMessage>): ModelMessage

    /**
     * Emits text deltas as they arrive. Implementations that do not support streaming may
     * use this safe compatibility fallback; callers still receive a single final chunk.
     */
    suspend fun stream(messages: List<ModelMessage>, onChunk: suspend (String) -> Unit): ModelMessage {
        val result = complete(messages)
        if (result.content.isNotEmpty()) onChunk(result.content)
        return result
    }
}

data class ModelMessage(val role: String, val content: String)
