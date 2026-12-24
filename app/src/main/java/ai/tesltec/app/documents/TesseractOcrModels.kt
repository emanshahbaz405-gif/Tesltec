package ai.tesltec.app.documents

import android.content.Context
import java.io.File
import java.security.MessageDigest

/** Installs bundled, version-pinned Tesseract language data into app-private storage. */
object TesseractOcrModels {
    private data class Model(val name: String, val size: Long, val sha256: String)

    private val models = listOf(
        Model("eng.traineddata", 4_113_088L, "7d4322bd2a7749724879683fc3912cb542f19906c83bcc1a52132556427170b2"),
        Model("fas.traineddata", 431_500L, "db1c0a91208aff00d3cf1ed2c1d23f76419afd5f024688b4f71adc3f2ce4a505")
    )

    @Synchronized
    fun ensureInstalled(context: Context): File {
        val base = File(context.filesDir, "tesseract")
        val data = File(base, "tessdata")
        check(data.mkdirs() || data.isDirectory) { "ساخت پوشه مدل‌های OCR ممکن نشد." }

        models.forEach { model ->
            val target = File(data, model.name)
            if (!isValid(target, model)) {
                val temporary = File(data, "${model.name}.tmp")
                context.assets.open("tessdata/${model.name}").use { input ->
                    temporary.outputStream().use { output -> input.copyTo(output) }
                }
                check(isValid(temporary, model)) { "صحت مدل OCR ${model.name} تأیید نشد." }
                if (target.exists()) check(target.delete()) { "جایگزینی مدل OCR نامعتبر ممکن نشد." }
                check(temporary.renameTo(target)) { "نصب مدل OCR ${model.name} ناموفق بود." }
            }
        }
        return base
    }

    private fun isValid(file: File, model: Model): Boolean {
        if (!file.isFile || file.length() != model.size) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        return actual == model.sha256
    }
}
