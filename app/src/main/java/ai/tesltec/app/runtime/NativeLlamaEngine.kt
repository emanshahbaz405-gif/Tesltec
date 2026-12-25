package ai.tesltec.app.runtime

import java.io.Closeable

internal class NativeLlamaEngine : LocalInferenceEngine {
    private var handle: Long = 0L

    @Synchronized
    override fun load(path: String, contextSize: Int, threads: Int) {
        check(handle == 0L)
        handle = nativeLoad(path, contextSize, threads)
        check(handle != 0L) { "بارگذاری موتور محلی ناموفق بود." }
    }

    override fun countTokens(prompt: String): Int {
        val current = synchronized(this) { handle }
        check(current != 0L) { "موتور محلی بارگذاری نشده است." }
        return nativeCountTokens(current, prompt).also {
            check(it >= 0) { "شمارش توکن ورودی ناموفق بود." }
        }
    }

    override fun generate(prompt: String, maxTokens: Int): String {
        val current = synchronized(this) { handle }
        check(current != 0L) { "موتور محلی بارگذاری نشده است." }
        return nativeGenerate(current, prompt, maxTokens)
            ?: throw IllegalStateException("تولید متن محلی متوقف شد یا ناموفق بود.")
    }

    override fun resetCancellation() { synchronized(this) { handle }.takeIf { it != 0L }?.let(::nativeResetCancel) }

    override fun cancel() { synchronized(this) { handle }.takeIf { it != 0L }?.let(::nativeCancel) }

    @Synchronized
    override fun close() {
        if (handle != 0L) { nativeClose(handle); handle = 0L }
    }

    private external fun nativeLoad(path: String, contextSize: Int, threads: Int): Long
    private external fun nativeGenerate(handle: Long, prompt: String, maxTokens: Int): String?
    private external fun nativeCountTokens(handle: Long, prompt: String): Int
    private external fun nativeResetCancel(handle: Long)
    private external fun nativeCancel(handle: Long)
    private external fun nativeClose(handle: Long)

    companion object { init { System.loadLibrary("tesltec_llama_jni") } }
}
