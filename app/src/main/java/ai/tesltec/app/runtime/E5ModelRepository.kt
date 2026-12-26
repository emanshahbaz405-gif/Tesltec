package ai.tesltec.app.runtime

import java.io.File
import java.security.MessageDigest

/** Keeps the embedding encoder artifact separate from the generative Qwen model. */
class E5ModelRepository(private val filesDir: File) {
    private val directory get() = File(filesDir, "embedding-models")
    val modelFile: File get() = File(directory, MODEL_FILE)
    @Volatile private var verifiedSignature: Pair<Long, Long>? = null

    fun isModelInstalled(): Boolean {
        if (!modelFile.isFile) {
            verifiedSignature = null
            return false
        }
        val signature = modelFile.length() to modelFile.lastModified()
        if (signature == verifiedSignature) return true
        val valid = verifyFile(modelFile)
        verifiedSignature = if (valid) signature else null
        return valid
    }

    fun verifyFile(file: File): Boolean {
        if (!file.isFile || file.length() !in MIN_BYTES..MAX_BYTES) return false
        return runCatching { sha256(file) == MODEL_SHA256 }.getOrDefault(false)
    }

    fun invalidateVerification() { verifiedSignature = null }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val MODEL_FILE = "multilingual-e5-small-q8_0.gguf"
        const val MODEL_SHA256 = "4b6d9c87ad05f4a73763f5c18bab74ea2e51573737675ccb58e607f55281de3d"
        const val DIMENSIONS = 384
        const val CONTEXT_SIZE = 512
        const val MIN_BYTES = 100L * 1024L * 1024L
        const val MAX_BYTES = 150L * 1024L * 1024L
    }
}
