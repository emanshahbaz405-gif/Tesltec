package ai.tesltec.app.runtime

import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalModelRepositoryTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun acceptsOnlyMatchingHashAndSize() {
        val file = File(temporary.root, "fixture.gguf")
        file.writeBytes("small deterministic fixture".toByteArray())
        val expected = sha256(file.readBytes())
        val repository = LocalModelRepository(temporary.root)
        assertTrue(repository.verifyFile(file, expected, 1, 100))
        assertFalse(repository.verifyFile(file, "0".repeat(64), 1, 100))
        assertFalse(repository.verifyFile(file, expected, 100, 200))
    }

    @Test fun successfulDownloadPublishesOnlyVerifiedModel() = runBlocking {
        val bytes = "verified model fixture".toByteArray()
        val repo = repository(bytes)
        repo.download()
        assertTrue(repo.isModelInstalled())
        assertArrayEquals(bytes, repo.modelFile.readBytes())
        assertFalse(File(repo.modelFile.parentFile, "${LocalModelRepository.MODEL_FILE}.part").exists())
    }

    @Test fun cancellationDeletesPartialFileAndDoesNotPublishModel() = runBlocking {
        val bytes = ByteArray(4 * 1024 * 1024) { 7 }
        val repo = repository(bytes)
        try {
            repo.download { _, _ -> throw CancellationException("test cancellation") }
            throw AssertionError("Expected cancellation")
        } catch (_: CancellationException) {
            assertFalse(repo.modelFile.exists())
            assertFalse(File(repo.modelFile.parentFile, "${LocalModelRepository.MODEL_FILE}.part").exists())
        }
    }

    @Test fun hashMismatchDeletesPartialFile() = runBlocking {
        val bytes = "tampered fixture".toByteArray()
        val repo = LocalModelRepository(
            temporary.root, "https://unit.test/model", "0".repeat(64), bytes.size.toLong(),
            1, 100, { FakeConnection(it, bytes) }
        )
        try {
            repo.download()
            throw AssertionError("Expected hash mismatch")
        } catch (failure: IllegalStateException) {
            assertFalse(repo.modelFile.exists())
            assertFalse(File(repo.modelFile.parentFile, "${LocalModelRepository.MODEL_FILE}.part").exists())
        }
    }

    @Test fun failedReplacementLeavesPreviouslyVerifiedModelAvailable() = runBlocking {
        val installed = "previous verified model".toByteArray()
        val repo = repository(installed)
        repo.download()
        val tampered = "replacement with wrong hash".toByteArray()
        val failing = LocalModelRepository(
            temporary.root, "https://unit.test/model", sha256(installed), installed.size.toLong(),
            1, 10 * 1024 * 1024, { FakeConnection(it, tampered) }
        )
        try {
            failing.download()
            throw AssertionError("Expected replacement hash mismatch")
        } catch (_: IllegalStateException) {
            assertArrayEquals(installed, repo.modelFile.readBytes())
            assertTrue(repo.isModelInstalled())
            assertFalse(File(repo.modelFile.parentFile, "${LocalModelRepository.MODEL_FILE}.part").exists())
        }
    }

    @Test fun interruptedReplacementRestoresThePreviouslyVerifiedModel() = runBlocking {
        val installed = "previous verified model".toByteArray()
        val repo = repository(installed)
        repo.download()
        val previous = File(repo.modelFile.parentFile, "${LocalModelRepository.MODEL_FILE}.previous")
        assertTrue(repo.modelFile.renameTo(previous))
        repo.modelFile.writeBytes("incomplete replacement".toByteArray())

        assertTrue(repo.isModelInstalled())
        assertArrayEquals(installed, repo.modelFile.readBytes())
        assertFalse(previous.exists())
    }

    private fun repository(bytes: ByteArray) = LocalModelRepository(
        temporary.root, "https://unit.test/model", sha256(bytes), bytes.size.toLong(),
        1, 10 * 1024 * 1024, { FakeConnection(it, bytes) }
    )

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private class FakeConnection(url: URL, private val bytes: ByteArray) : HttpURLConnection(url) {
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy() = false
        override fun getResponseCode() = 200
        override fun getInputStream() = ByteArrayInputStream(bytes)
        override fun getContentLengthLong() = bytes.size.toLong()
    }
}
