package ai.tesltec.app.runtime

import ai.tesltec.core.model.ModelMessage
import ai.tesltec.core.model.ModelProvider
import java.io.Closeable
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

interface LocalInferenceEngine : Closeable {
    fun load(path: String, contextSize: Int, threads: Int)
    fun generate(prompt: String, maxTokens: Int): String
    fun resetCancellation()
    fun cancel()
}

/** Local-only llama.cpp provider. No credentials or network requests are used. */
class LocalModelProvider(
    private val modelFile: File,
    private val engine: LocalInferenceEngine = NativeLlamaEngine()
) : ModelProvider, Closeable {
    override val id = "local-llama-qwen3-0.6b"
    @Volatile private var loaded = false

    private suspend fun ensureLoaded() = withContext(Dispatchers.IO) {
        if (!loaded) synchronized(engine) {
            if (!loaded) {
                check(modelFile.isFile && modelFile.length() > 0) { "فایل مدل محلی موجود نیست." }
                engine.load(modelFile.absolutePath, 2048, 4)
                loaded = true
            }
        }
    }

    @OptIn(InternalCoroutinesApi::class)
    override suspend fun complete(messages: List<ModelMessage>): ModelMessage {
        require(messages.isNotEmpty())
        val prompt = buildString {
            messages.forEach { message ->
                val role = if (message.role == "system" || message.role == "assistant") message.role else "user"
                append("<|im_start|>").append(role).append('\n')
                    .append(message.content).append("<|im_end|>\n")
            }
            append("<|im_start|>assistant\n")
        }
        require(prompt.length <= 120_000) { "متن ورودی برای مدل محلی بیش از حد مجاز است." }
        ensureLoaded()
        engine.resetCancellation()
        val job = currentCoroutineContext()[Job]
        val cancellation = job?.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause ->
            if (cause is CancellationException) engine.cancel()
        }
        return try {
            val result = withContext(Dispatchers.IO) { engine.generate(prompt, 512) }
            currentCoroutineContext().ensureActive()
            require(result.isNotBlank()) { "مدل محلی پاسخ خالی تولید کرد." }
            ModelMessage("assistant", result)
        } finally { cancellation?.dispose() }
    }

    override fun close() { engine.close(); loaded = false }
}
