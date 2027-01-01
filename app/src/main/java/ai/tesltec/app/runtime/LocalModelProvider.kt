package ai.tesltec.app.runtime

import ai.tesltec.core.model.ModelMessage
import ai.tesltec.core.model.ModelProvider
import java.io.Closeable
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

interface LocalInferenceEngine : Closeable {
    fun load(path: String, contextSize: Int, threads: Int)
    fun generate(prompt: String, maxTokens: Int): String
    fun countTokens(prompt: String): Int
    fun resetCancellation()
    fun cancel()
}

/** Local-only llama.cpp provider. No credentials or network requests are used. */
class LocalModelProvider(
    private val modelFile: File,
    private val engine: LocalInferenceEngine = NativeLlamaEngine(),
    private val maxOutputTokens: Int = DEFAULT_MAX_OUTPUT_TOKENS
) : ModelProvider, Closeable {
    override val id = "local-llama-qwen3-0.6b"
    @Volatile private var loaded = false

    val inputTokenBudget: Int get() = CONTEXT_SIZE - maxOutputTokens - CONTEXT_SAFETY_TOKENS
    val tokenizerIdentity: String get() = "llama.cpp-native:" + id

    init { require(maxOutputTokens in 1..DEFAULT_MAX_OUTPUT_TOKENS) }

    private suspend fun ensureLoaded() = withContext(Dispatchers.IO) {
        if (!loaded) synchronized(engine) {
            if (!loaded) {
                check(modelFile.isFile && modelFile.length() > 0) { "فایل مدل محلی موجود نیست." }
                engine.load(modelFile.absolutePath, CONTEXT_SIZE, THREADS)
                loaded = true
            }
        }
    }

    suspend fun countInputTokens(messages: List<ModelMessage>): Int = withContext(Dispatchers.IO) {
        ensureLoaded()
        val builder = LocalPromptBuilder(engine::countTokens, inputTokenBudget)
        builder.measureTokens(messages)
    }

    @OptIn(InternalCoroutinesApi::class)
    override suspend fun complete(messages: List<ModelMessage>): ModelMessage {
        require(messages.isNotEmpty())
        ensureLoaded()
        // Keep the blocking JNI call in the caller's structured coroutine.
        // The IO context's Job is cancelled with the caller; its on-cancelling
        // handler signals llama.cpp directly, without a detached worker Job.
        return withContext(Dispatchers.IO) {
            // Prompt budgeting tokenizes repeatedly through JNI, so it must stay off the UI thread.
            val prompt = LocalPromptBuilder(
                countTokens = engine::countTokens,
                maxInputTokens = inputTokenBudget
            ).build(messages)
            engine.resetCancellation()
            val generationJob = currentCoroutineContext()[Job]
            val cancellationHandle = generationJob?.invokeOnCompletion(
                onCancelling = true,
                invokeImmediately = true
            ) { cause ->
                if (cause != null) engine.cancel()
            }

            try {
                currentCoroutineContext().ensureActive()
                val result = engine.generate(prompt, maxOutputTokens).replace(THINK_BLOCK, "")
                require(result.isNotBlank()) { "مدل محلی پاسخ خالی تولید کرد." }
                ModelMessage("assistant", result)
            } catch (cancelled: CancellationException) {
                engine.cancel()
                throw cancelled
            } finally {
                cancellationHandle?.dispose()
            }
        }
    }

    override fun close() { engine.close(); loaded = false }

    private companion object {
        const val CONTEXT_SIZE = 2048
        const val DEFAULT_MAX_OUTPUT_TOKENS = 512
        const val CONTEXT_SAFETY_TOKENS = 32
        // ggml threads busy-wait for each other: never run more of them than there are cores.
        val THREADS = minOf(4, Runtime.getRuntime().availableProcessors()).coerceAtLeast(1)
        val THINK_BLOCK = Regex("^\\s*<think>[\\s\\S]*?</think>\\s*")
    }
}
