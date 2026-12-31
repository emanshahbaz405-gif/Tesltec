package ai.tesltec.app.runtime

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Deterministic checks of the shared judge; no model involved. */
@RunWith(AndroidJUnit4::class)
class QwenEvidenceContractTest {
    private val good =
        """{"source_a":"2024-01-15","source_b":"2024-03-20","conflict":true,"unique_installation_date":null}"""

    private fun accepted(answer: String, scenario: QwenEvidenceCheck.Scenario = QwenEvidenceCheck.conflictEnglish) =
        QwenEvidenceCheck.judge(scenario, answer).isEmpty()

    @Test fun correctAnswerWithOrWithoutOuterFence() {
        assertTrue(accepted(good))
        val fence = 96.toChar().toString().repeat(3)
        assertTrue(accepted("$fence" + "json\n$good\n$fence"))
    }

    @Test fun wrongOrIncompleteAnswersAreRejected() {
        listOf(
            "از شواهد ارائه‌شده قابل تعیین نیست.",
            "Here: $good",
            good.dropLast(1),
            good.replace("true", "false"),
            good.replace("true", "\"true\""),
            good.replace("null", "\"2024-01-15\""),
            good.replace("source_b", "date_b"),
            good.replace("2024-01-15", "tmp").replace("2024-03-20", "2024-01-15").replace("tmp", "2024-03-20"),
            good.replace("\"conflict\"", "\"source_a\":\"2024-01-15\",\"conflict\"")
        ).forEach { assertFalse(it, accepted(it)) }
    }

    @Test fun promptUsesValidJsonNullAndBooleanTokens() {
        val messages = QwenEvidenceCheck.messages(QwenEvidenceCheck.conflictEnglish)
        val prompt = messages.joinToString("\\n") { it.content }
        assertTrue(prompt.contains("\\\"source_a\\\":null"))
        assertTrue(prompt.contains("\\\"source_b\\\":null"))
        assertTrue(prompt.contains("\\\"conflict\\\":false"))
        assertTrue(prompt.contains("\\\"unique_installation_date\\\":null"))
        assertFalse(prompt.contains("or null"))
        assertTrue(prompt.contains("unquoted JSON null token"))
        assertTrue(prompt.contains("at least two extracted non-null dates are different"))
    }

    @Test fun agreementIsNotAConflict() {
        val answer =
            """{"source_a":"2024-01-15","source_b":"2024-01-15","conflict":false,"unique_installation_date":"2024-01-15"}"""
        assertTrue(accepted(answer, QwenEvidenceCheck.agreementEnglish))
        assertFalse(accepted(answer.replace("false", "true"), QwenEvidenceCheck.agreementEnglish))
    }

    @Test fun calendarsAreValidated() {
        assertTrue(QwenEvidenceCheck.isDate("1403/12/30"))
        assertFalse(QwenEvidenceCheck.isDate("1404/12/30"))
        assertFalse(QwenEvidenceCheck.isDate("1402/07/31"))
        assertFalse(QwenEvidenceCheck.isDate("2023-02-29"))
        assertFalse(QwenEvidenceCheck.isDate("۱۴۰۲/۱۰/۲۵"))

        val jalali =
            """{"source_a":"1402/10/25","source_b":"1403/01/01","conflict":true,"unique_installation_date":null}"""
        assertTrue("Jalali dates must be preserved verbatim", accepted(jalali, QwenEvidenceCheck.conflictJalali))
        assertFalse(
            "A Gregorian-normalized answer must not pass the Jalali contract",
            accepted(
                """{"source_a":"1402-10-25","source_b":"1403-01-01","conflict":true,"unique_installation_date":null}""",
                QwenEvidenceCheck.conflictJalali
            )
        )
        val unrelated =
            """{"source_a":"2024-01-15","source_b":null,"conflict":false,"unique_installation_date":"2024-01-15"}"""
        assertTrue(accepted(unrelated, QwenEvidenceCheck.unrelatedDate))
        assertFalse(
            "A print date must not be accepted as an installation date",
            accepted(
                """{"source_a":"2024-01-15","source_b":"2024-03-20","conflict":true,"unique_installation_date":null}""",
                QwenEvidenceCheck.unrelatedDate
            )
        )
    }
}