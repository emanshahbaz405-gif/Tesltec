package ai.tesltec.app.runtime

import ai.tesltec.core.model.ModelMessage
import ai.tesltec.core.model.ModelProvider
import java.io.Closeable
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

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

        val callerJob = currentCoroutineContext()[Job]
        val generation = AtomicReference<Job?>(null)
        val cancellationRequested = AtomicBoolean(false)
        fun cancelGeneration() {
            if (cancellationRequested.compareAndSet(false, true)) {
                // JNI cancellation is deliberately lock-free and must happen before
                // cancelling the detached worker, which may be inside a blocking call.
                engine.cancel()
            }
            generation.get()?.cancel()
        }

        try {
            return suspendCancellableCoroutine { continuation ->
                // Observe cancellation on the caller Job itself. This is the owner of
                // the request; the detached IO worker cannot be used as its signal.
                val cancellationHandle = callerJob?.invokeOnCompletion(
                    onCancelling = true,
                    invokeImmediately = true
                ) { cause ->
                    if (cause != null) cancelGeneration()
                }
                continuation.invokeOnCancellation { cancelGeneration() }

                val worker = CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val result = engine.generate(prompt, 512)
                        require(result.isNotBlank()) { "مدل محلی پاسخ خالی تولید کرد." }
                        if (continuation.isActive) {
                            continuation.resume(ModelMessage("assistant", result))
                        }
                    } catch (failure: Throwable) {
                        if (continuation.isActive) {
                            continuation.resumeWithException(failure)
                        }
                    } finally {
                        cancellationHandle?.dispose()
                    }
                }
                generation.set(worker)

                // Handle cancellation that raced with worker publication.
                if (!continuation.isActive || cancellationRequested.get()) {
                    cancelGeneration()
                    worker.cancel()
                }
            }
        } catch (cancelled: CancellationException) {
            cancelGeneration()
            throw cancelled
        }
    }

    override fun close() { engine.close(); loaded = false }
}
