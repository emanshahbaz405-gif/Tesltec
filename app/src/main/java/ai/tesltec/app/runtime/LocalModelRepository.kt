package ai.tesltec.app.runtime

import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Pinned model downloader. Only a complete, hash-verified file becomes visible. */
class LocalModelRepository(
    private val filesDir: File,
    private val modelUrl: String = MODEL_URL,
    private val expectedSha256: String = MODEL_SHA256,
    private val expectedBytes: Long = EXPECTED_BYTES,
    private val minBytes: Long = MIN_BYTES,
    private val maxBytes: Long = MAX_BYTES,
    private val openConnection: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }
) {
    private val directory get() = File(filesDir, "local-models")
    val modelFile get() = File(directory, MODEL_FILE)
    private val previousFile get() = File(directory, "$MODEL_FILE.previous")
    @Volatile private var verifiedSignature: Pair<Long, Long>? = null

    fun isModelInstalled(): Boolean {
        recoverInterruptedReplacement()
        if (!modelFile.isFile) { verifiedSignature = null; return false }
        val signature = modelFile.length() to modelFile.lastModified()
        if (signature == verifiedSignature) return true
        val valid = verifyFile(modelFile, expectedSha256, minBytes, maxBytes)
        verifiedSignature = if (valid) signature else null
        return valid
    }

    internal fun verifyFile(file: File, expectedHash: String, minBytes: Long, maxBytes: Long): Boolean =
        file.isFile && file.length() in minBytes..maxBytes &&
            runCatching { digest(file) == expectedHash }.getOrDefault(false)

    fun deleteModel(): Boolean {
        verifiedSignature = null
        val currentDeleted = !modelFile.exists() || modelFile.delete()
        val previousDeleted = !previousFile.exists() || previousFile.delete()
        return currentDeleted && previousDeleted
    }

    /** Recover a process death between moving the old model aside and publishing the new one. */
    private fun recoverInterruptedReplacement() {
        if (!previousFile.exists()) return
        val currentValid = verifyFile(modelFile, expectedSha256, minBytes, maxBytes)
        val previousValid = verifyFile(previousFile, expectedSha256, minBytes, maxBytes)
        when {
            currentValid -> previousFile.delete()
            previousValid -> {
                if (modelFile.exists()) modelFile.delete()
                check(previousFile.renameTo(modelFile)) { "بازیابی مدل قبلی پس از توقف فرایند ناموفق بود." }
            }
            else -> {
                modelFile.delete()
                previousFile.delete()
            }
        }
        verifiedSignature = null
    }

    suspend fun download(onProgress: (Long, Long) -> Unit = { _, _ -> }) = withContext(Dispatchers.IO) {
        check(directory.exists() || directory.mkdirs()) { "ساخت پوشهٔ مدل ناموفق بود." }
        recoverInterruptedReplacement()
        val part = File(directory, "$MODEL_FILE.part")
        val connection = openConnection(URL(modelUrl))
        connection.connectTimeout = 30_000
        connection.readTimeout = 90_000
        connection.setRequestProperty("User-Agent", "Tesltec-Android")
        try {
            connection.connect()
            check(connection.responseCode in 200..299) { "دریافت مدل ناموفق بود (HTTP ${connection.responseCode})." }
            val total = connection.contentLengthLong.takeIf { it > 0 } ?: expectedBytes
            val hash = MessageDigest.getInstance("SHA-256")
            var received = 0L
            var lastReported = 0L
            connection.inputStream.use { input ->
                FileOutputStream(part).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        received += n
                        check(received <= maxBytes) { "حجم مدل از حد مجاز بیشتر است." }
                        hash.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                        if (received - lastReported >= 4L * 1024 * 1024 || received >= total) {
                            onProgress(received, total)
                            lastReported = received
                        }
                    }
                    output.fd.sync()
                }
            }
            val actual = hash.digest().joinToString("") { "%02x".format(it) }
            check(actual == expectedSha256) { "SHA-256 مدل با مقدار معتبر مطابقت ندارد." }
            check(received in minBytes..maxBytes) { "اندازهٔ فایل مدل معتبر نیست." }
            // Keep the installed model until the replacement has passed both hash and size checks.
            if (previousFile.exists()) check(previousFile.delete()) { "پاک‌سازی نسخهٔ موقت قبلی ناموفق بود." }
            if (modelFile.exists() && verifyFile(modelFile, expectedSha256, minBytes, maxBytes)) {
                check(modelFile.renameTo(previousFile)) { "نگهداری مدل قبلی پیش از جایگزینی ناموفق بود." }
            } else if (modelFile.exists()) {
                check(modelFile.delete()) { "حذف مدل نامعتبر قبلی ناموفق بود." }
            }
            try {
                check(part.renameTo(modelFile)) { "ثبت مدل دانلودشده ناموفق بود." }
                check(verifyFile(modelFile, expectedSha256, minBytes, maxBytes)) { "اعتبارسنجی مدل پس از ثبت ناموفق بود." }
                check(!previousFile.exists() || previousFile.delete()) { "پاک‌سازی نسخهٔ قبلی مدل ناموفق بود." }
                verifiedSignature = modelFile.length() to modelFile.lastModified()
            } catch (publishFailure: Throwable) {
                modelFile.delete()
                if (previousFile.exists()) previousFile.renameTo(modelFile)
                verifiedSignature = null
                throw publishFailure
            }
        } catch (failure: Throwable) {
            part.delete()
            if (!modelFile.exists() && previousFile.exists()) previousFile.renameTo(modelFile)
            verifiedSignature = null
            throw failure
        } finally { connection.disconnect() }
        check(isModelInstalled()) { "اعتبارسنجی نهایی مدل ناموفق بود." }
    }

    private fun digest(file: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; hash.update(buffer, 0, n) }
        }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val MODEL_FILE = "Qwen3-0.6B-Q4_0.gguf"
        const val MODEL_SHA256 = "da2572f16c06133561ce56accaa822216f2391ef4d37fba427801cd6736417d4"
        const val EXPECTED_BYTES = 429_000_000L
        const val MIN_BYTES = 400_000_000L
        const val MAX_BYTES = 600_000_000L
        const val MODEL_URL = "https://huggingface.co/ggml-org/Qwen3-0.6B-GGUF/resolve/main/Qwen3-0.6B-Q4_0.gguf"
    }
}
