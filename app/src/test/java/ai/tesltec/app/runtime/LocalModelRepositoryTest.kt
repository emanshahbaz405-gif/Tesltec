package ai.tesltec.app.runtime

import java.io.File
import java.security.MessageDigest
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
        val expected = sha256(file)
        val repository = LocalModelRepository(temporary.root)
        assertTrue(repository.verifyFile(file, expected, 1, 100))
        assertFalse(repository.verifyFile(file, "0".repeat(64), 1, 100))
        assertFalse(repository.verifyFile(file, expected, 100, 200))
    }

    @Test fun rejectsMissingFile() {
        val file = File(temporary.root, "missing.gguf")
        assertFalse(LocalModelRepository(temporary.root).verifyFile(file, "0".repeat(64), 1, 100))
    }

    private fun sha256(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            .joinToString("") { "%02x".format(it) }
}
