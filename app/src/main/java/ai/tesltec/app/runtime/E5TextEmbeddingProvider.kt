package ai.tesltec.app.runtime

import ai.tesltec.core.knowledge.TextEmbeddingProvider
import java.io.Closeable

/**
 * Multilingual E5 provider. The ranker supplies the required query:/passage: prefixes.
 * Model loading is lazy and SHA-256-gated; all native resources are independently owned.
 */
class E5TextEmbeddingProvider internal constructor(
    private val repository: E5ModelRepository,
    private val engine: NativeE5Engine = NativeE5Engine()
) : TextEmbeddingProvider, Closeable {
    @Volatile private var loaded = false

    @Synchronized
    private fun ensureLoaded() {
        if (loaded) return
        check(repository.isModelInstalled()) {
            "مدل برداری E5 نصب نشده یا SHA-256 آن معتبر نیست."
        }
        engine.load(repository.modelFile.absolutePath)
        loaded = true
    }

    @Synchronized
    override fun embed(texts: List<String>): List<FloatArray> {
        require(texts.isNotEmpty()) { "فهرست متن‌های E5 خالی است." }
        ensureLoaded()
        return texts.map { text ->
            require(text.startsWith("query: ") || text.startsWith("passage: ")) {
                "متن E5 باید پیشوند query: یا passage: داشته باشد."
            }
            val vector = engine.embed(text)
            require(vector.size == E5ModelRepository.DIMENSIONS) {
                "ابعاد بردار E5 باید دقیقاً ۳۸۴ باشد."
            }
            var normSquared = 0.0
            vector.forEach { value ->
                require(value.isFinite()) { "بردار E5 شامل مقدار NaN یا بی‌نهایت است." }
                normSquared += value.toDouble() * value
            }
            require(normSquared in 0.999..1.001) {
                "بردار E5 پس از نرمال‌سازی L2 دارای نُرم نامعتبر است: $normSquared"
            }
            vector
        }
    }

    @Synchronized
    override fun close() {
        engine.close()
        loaded = false
    }
}
