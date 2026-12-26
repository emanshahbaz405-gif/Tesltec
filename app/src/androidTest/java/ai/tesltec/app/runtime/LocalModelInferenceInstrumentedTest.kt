package ai.tesltec.app.runtime

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ai.tesltec.core.model.ModelMessage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises the real JNI/llama.cpp inference path.
 *
 * CI emulators do not contain the user's private, downloaded GGUF model, so this test is
 * assumption-skipped there. On the physical ARM64 device it runs only when the pinned,
 * SHA-256-verified model is already installed in the target app's private files directory.
 */
@RunWith(AndroidJUnit4::class)
class LocalModelInferenceInstrumentedTest {
    @Test
    fun installedModelGeneratesEnglishAndPersianAnswers() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repository = LocalModelRepository(context.filesDir)
        assumeTrue(
            "Local GGUF is not installed; run this acceptance test on a device with the verified model.",
            repository.isModelInstalled()
        )

        val provider = LocalModelProvider(repository.modelFile)
        try {
            val english = provider.complete(
                listOf(
                    ModelMessage("system", "Follow the user instruction exactly and answer concisely."),
                    ModelMessage("user", "Reply with exactly this token: TESLTEC_INFERENCE_OK")
                )
            ).content
            assertTrue("English inference returned an empty or unexpected response: $english",
                english.contains("TESLTEC_INFERENCE_OK", ignoreCase = true))

            val persian = provider.complete(
                listOf(
                    ModelMessage("system", "به فارسی پاسخ کوتاه و دقیق بده."),
                    ModelMessage("user", "فقط عدد حاصل جمع ۲ و ۲ را بنویس.")
                )
            ).content
            assertTrue("Persian inference did not return the expected result: $persian",
                Regex("(?<![0-9])4(?![0-9])|۴").containsMatchIn(persian))

            val longSystem = List(220) { "این بخش برای بررسی پردازش ورودی بلند در موتور زبانی محلی است." }.joinToString(" ")
            val longPromptAnswer = provider.complete(
                listOf(
                    ModelMessage("system", longSystem),
                    ModelMessage("user", "فقط عدد حاصل جمع ۲ و ۲ را بنویس.")
                )
            ).content
            assertTrue("Long-prompt inference failed: $longPromptAnswer",
                Regex("(?<![0-9])4(?![0-9])|۴").containsMatchIn(longPromptAnswer))
        } finally {
            provider.close()
        }
    }
}
