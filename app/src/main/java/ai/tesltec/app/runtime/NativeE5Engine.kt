package ai.tesltec.app.runtime

import java.io.Closeable

/** Owns a dedicated llama.cpp encoder handle; it never reuses the Qwen generation handle. */
internal class NativeE5Engine : Closeable {
    private var handle: Long = 0L

    @Synchronized
    fun load(path: String, contextSize: Int = E5ModelRepository.CONTEXT_SIZE, threads: Int = 4) {
        check(handle == 0L) { "E5 engine is already loaded." }
        handle = nativeLoad(path, contextSize, threads)
        check(handle != 0L) { "بارگذاری موتور مستقل E5 ناموفق بود." }
    }

    @Synchronized
    fun embed(text: String): FloatArray {
        check(handle != 0L) { "موتور E5 بارگذاری نشده است." }
        return nativeEmbed(handle, text)
            ?: throw IllegalStateException("موتور E5 برداری تولید نکرد.")
    }

    @Synchronized
    override fun close() {
        if (handle != 0L) {
            nativeClose(handle)
            handle = 0L
        }
    }

    private external fun nativeLoad(path: String, contextSize: Int, threads: Int): Long
    private external fun nativeEmbed(handle: Long, text: String): FloatArray?
    private external fun nativeClose(handle: Long)

    companion object {
        init { System.loadLibrary("tesltec_llama_jni") }
    }
}
