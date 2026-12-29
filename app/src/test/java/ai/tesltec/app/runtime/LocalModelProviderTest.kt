package ai.tesltec.app.runtime

import ai.tesltec.core.model.ModelMessage
import java.io.Closeable
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalModelProviderTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun loadsModelOnceAndReturnsAssistantMessage() = runBlocking {
        val model = File(temporary.root, "fixture.gguf").apply { writeText("fixture") }
        val engine = FakeEngine()
        val provider = LocalModelProvider(model, engine, maxOutputTokens = 32)
        val first = provider.complete(listOf(ModelMessage("user", "سلام")))
        val second = provider.complete(listOf(ModelMessage("user", "hello")))
        assertEquals("assistant", first.role)
        assertEquals("local response", first.content)
        assertEquals("local response", second.content)
        assertEquals(1, engine.loadCount.get())
        assertEquals(2, engine.generateCount.get())
        assertTrue("Qwen generation limit must stay bounded for CI devices", engine.maxTokens <= 32)
        assertEquals(minOf(4, Runtime.getRuntime().availableProcessors()), engine.loadThreads)
    }

    @Test fun stripsLeadingThinkBlock() = runBlocking {
        val model = File(temporary.root, "fixture.gguf").apply { writeText("fixture") }
        val engine = FakeEngine(response = "<think>\n\n</think>\n\nپاسخ")
        val answer = LocalModelProvider(model, engine).complete(listOf(ModelMessage("user", "سلام")))
        assertEquals("پاسخ", answer.content)
    }

    @Test fun coroutineCancellationReachesNativeEngine() = runBlocking {
        val model = File(temporary.root, "fixture.gguf").apply { writeText("fixture") }
        val engine = FakeEngine(blockGeneration = true)
        val provider = LocalModelProvider(model, engine)
        val job = launch(Dispatchers.Default) { provider.complete(listOf(ModelMessage("user", "cancel me"))) }
        assertTrue("Native generation did not start", engine.generationStarted.await(5, TimeUnit.SECONDS))
        job.cancelAndJoin()
        assertTrue("Caller cancellation did not reach engine.cancel()", engine.cancelCalled.await(5, TimeUnit.SECONDS))
        assertTrue("Engine cancellation flag was not set", engine.cancelled)
    }

    private class FakeEngine(
        private val blockGeneration: Boolean = false,
        private val response: String = "local response"
    ) : LocalInferenceEngine {
        val loadCount = AtomicInteger()
        val generateCount = AtomicInteger()
        @Volatile var loadThreads = 0
            private set
        @Volatile var maxTokens = Int.MAX_VALUE
            private set
        val generationStarted = CountDownLatch(1)
        private val releaseGeneration = CountDownLatch(1)
        val cancelCalled = CountDownLatch(1)
        @Volatile var cancelled = false
            private set

        override fun load(path: String, contextSize: Int, threads: Int) {
            loadCount.incrementAndGet()
            loadThreads = threads
        }
        override fun countTokens(prompt: String): Int = (prompt.length + 3) / 4
        override fun generate(prompt: String, maxTokens: Int): String {
            generateCount.incrementAndGet()
            this.maxTokens = minOf(this.maxTokens, maxTokens)
            generationStarted.countDown()
            if (blockGeneration) releaseGeneration.await(10, TimeUnit.SECONDS)
            return response
        }
        override fun resetCancellation() { cancelled = false }
        override fun cancel() { cancelled = true; cancelCalled.countDown(); releaseGeneration.countDown() }
        override fun close() { releaseGeneration.countDown() }
    }
}
