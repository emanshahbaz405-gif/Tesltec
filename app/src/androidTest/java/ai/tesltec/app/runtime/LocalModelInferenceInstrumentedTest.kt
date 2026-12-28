package ai.tesltec.app.runtime

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ai.tesltec.core.model.ModelMessage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises the real JNI/llama.cpp inference path with short, bounded responses.
 *
 * Requires the pinned, SHA-256-verified GGUF model in the target app's private files directory.
 * CI provisions the exact model before running this test; absence is a hard failure.
 */
@RunWith(AndroidJUnit4::class)
class LocalModelInferenceInstrumentedTest {
    @Test
    fun installedModelGeneratesEnglishAndPersianAnswers() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repository = LocalModelRepository(context.filesDir)
        assertTrue(
            "CI/device acceptance requires the pinned, SHA-256-verified Qwen model in app-private storage.",
            repository.isModelInstalled()
        )

        // CI emulator is CPU-constrained. Keep this smoke test to the two required
        // language assertions and cap generation; long-context stress belongs in
        // a separate physical-device/performance test.
        val provider = LocalModelProvider(repository.modelFile, maxOutputTokens = 48)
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
        } finally {
            provider.close()
        }
    }
}
