package ai.tesltec.app.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PiRuntimePolicyTest {
    @Test
    fun projectIdsRejectPathTraversalAndWhitespace() {
        val valid = listOf("project-1", "Iliana_Lift", "abc123")
        val invalid = listOf("../private", "a/b", "two words", "", "a".repeat(81))

        valid.forEach { assertEquals(true, it.matches(Regex("[A-Za-z0-9_-]{1,80}"))) }
        invalid.forEach { assertFalse(it.matches(Regex("[A-Za-z0-9_-]{1,80}"))) }
    }
}
