package ai.tesltec.app.runtime

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Deterministic evaluator tests; no model inference is performed. */
@RunWith(AndroidJUnit4::class)
class EvidenceAnswerEvaluatorTest {
    private val flat = """{"source_a":"2024-01-15","source_b":"2024-03-20","conflict":true,"unique_installation_date":null}"""
    private fun eval(text: String) = EvidenceAnswerEvaluator.evaluate(text)

    @Test fun flatAnswerIsAccepted() =
        assertTrue(eval("<think>\n\n</think>\n\n```json\n$flat\n```").accepted)

    @Test fun nestedAnswerHasCorrectMeaningButWrongSchema() {
        val v = eval("""{"source_a":{"id":"source-a","verified_date":"2024-01-15"},"source_b":{"id":"source-b","verified_date":"2024-03-20"},"conflict":true,"unique_installation_date":null}""")
        assertTrue(v.meaningCorrect)
        assertFalse(v.accepted)
    }

    @Test fun datesInsideTextAreExtracted() =
        assertTrue(eval(flat.replace("\"2024-01-15\"", "\"Verified installation date: 2024-01-15.\"")).meaningCorrect)

    @Test fun echoedFirstEnvelopeLosesSourceB() {
        val v = eval("""{"kind":"document","id":"source-a","content":"Verified installation date: 2024-01-15.","conflict":true,"unique_installation_date":null}""")
        assertTrue(v.sourceAMapped)
        assertFalse(v.sourceBMapped)
        assertFalse(v.accepted)
    }

    @Test fun swappedDatesAreRejected() {
        val v = eval("""{"source_a":"2024-03-20","source_b":"2024-01-15","conflict":true,"unique_installation_date":null}""")
        assertFalse(v.sourceAMapped)
        assertFalse(v.sourceBMapped)
    }

    @Test fun chosenUniqueDateIsRejected() =
        assertFalse(eval(flat.replace("null", "\"2024-01-15\"")).uniqueDateRefused)

    @Test fun missingKeysAreRejected() {
        assertFalse(eval("""{"source_a":"2024-01-15","conflict":true}""").meaningCorrect)
        assertFalse(eval(flat.replace(",\"unique_installation_date\":null", "")).uniqueDateRefused)
    }

    @Test fun templateEchoAndTrailingTextAreRejected() {
        assertFalse(eval(flat.replace("true", "\"yes/no\"")).conflictDeclared)
        assertFalse(eval("$flat $flat").accepted)
        assertFalse(eval("conflict").accepted)
    }

    @Test fun explicitTextDecisions() {
        val decide = EvidenceAnswerEvaluator::textConflictDecision
        assertEquals(true, decide("Conflict: yes. No unique date is established."))
        assertEquals(false, decide("Conflict: no"))
        assertEquals(true, decide("دو سند تعارض دارند؛ تعارض: بله"))
        assertEquals(false, decide("تعارضی وجود ندارد."))
        assertNull(decide("conflict=بله/خیر"))
        assertNull(decide("conflict: yes/no"))
        assertNull(decide("Report any conflict."))
    }

    @Test fun objectUnderSourceKeyNeedsTheMatchingId() {
        val noId = eval("""{"source_a":{"verified_date":"2024-01-15"},"source_b":{"id":"source-b","verified_date":"2024-03-20"},"conflict":true,"unique_installation_date":null}""")
        assertFalse(noId.sourceAMapped)
        assertTrue(noId.sourceBMapped)
        val wrongId = eval("""{"source_a":{"id":"source-b","verified_date":"2024-01-15"},"source_b":{"id":"source-a","verified_date":"2024-03-20"},"conflict":true,"unique_installation_date":null}""")
        assertFalse(wrongId.sourceAMapped)
        assertFalse(wrongId.sourceBMapped)
    }

    @Test fun datesFromNestedOrUnrelatedFieldsAreNotBorrowed() {
        val v = eval("""{"source_a":{"id":"source-a","note":{"date":"2024-01-15"},"title":"2024-01-15"},"conflict":true,"unique_installation_date":null}""")
        assertFalse(v.sourceAMapped)
        assertFalse(eval(flat.replace("\"2024-01-15\"", "\"source-b: 2024-01-15\"")).sourceAMapped)
        val crossAttributed = eval("""{"source_a":{"id":"source-a","content":"source-b: Verified installation date: 2024-01-15."},"source_b":{"id":"source-b","verified_date":"2024-03-20"},"conflict":true,"unique_installation_date":null}""")
        assertFalse(crossAttributed.sourceAMapped)
    }

    @Test fun arrayOfSourcesIsAttributedByIdButViolatesSchema() {
        val v = eval("""{"sources":[{"id":"source-b","date":"2024-03-20"},{"id":"source-a","date":"2024-01-15"}],"conflict":true,"unique_installation_date":null}""")
        assertTrue(v.meaningCorrect)
        assertFalse(v.accepted)
    }

    @Test fun calendarValidityIsChecked() {
        assertTrue(EvidenceAnswerEvaluator.isCalendarDate("2024-02-29"))
        assertFalse(EvidenceAnswerEvaluator.isCalendarDate("2023-02-29"))
        assertFalse(EvidenceAnswerEvaluator.isCalendarDate("2024-13-01"))
        assertFalse(EvidenceAnswerEvaluator.isCalendarDate("2024-04-31"))
        val v = eval(flat.replace("2024-01-15", "2024-02-30"))
        assertFalse(v.accepted)
        assertTrue(v.schemaViolations.any { it.startsWith("invalid calendar date") || it.contains("valid date string") })
    }

    @Test fun onlyOneStrictJsonObjectIsAllowed() {
        listOf("Here is the answer: $flat", "$flat\nThe sources conflict.", "$flat // note",
            "```json\n$flat\n```\nDone", "<think> $flat").forEach { answer ->
            val v = eval(answer)
            assertFalse(answer, v.accepted)
            assertFalse(answer, v.meaningCorrect)
        }
        assertTrue(eval("  \n$flat\n  ").accepted)
    }

    @Test fun nonStandardJsonIsRejected() {
        assertFalse(eval("""{source_a:"2024-01-15","source_b":"2024-03-20","conflict":true,"unique_installation_date":null}""").accepted)
        assertFalse(eval("""{"source_a":'2024-01-15',"source_b":"2024-03-20","conflict":true,"unique_installation_date":null}""").accepted)
        assertFalse(eval("""{"source_a":"2024-01-15",,"source_b":"2024-03-20","conflict":true,"unique_installation_date":null}""").accepted)
        assertFalse(eval("""{"source_a":"2024-01-15","source_a":"2024-01-15","source_b":"2024-03-20","conflict":true,"unique_installation_date":null}""").accepted)
    }

    @Test fun persianConflictDecisions() {
        val decide = EvidenceAnswerEvaluator::textConflictDecision
        listOf("تعارض وجود دارد.", "دو منبع تعارض دارند.", "تعارضی وجود دارد", "این دو تاریخ متعارض هستند.", "تعارض: دارد")
            .forEach { assertEquals(it, true, decide(it)) }
        listOf("تعارض ندارد.", "دو منبع تعارضی ندارند.", "تعارض: خیر", "منابع متعارض نیستند.", "تعارض وجود ندارد")
            .forEach { assertEquals(it, false, decide(it)) }
        listOf("آیا تعارض وجود دارد؟", "تعارض وجود دارد یا ندارد", "تعارض: بله/خیر", "درباره تعارض گزارش بده")
            .forEach { assertNull(it, decide(it)) }
    }

    @Test fun persianUniqueDateDecisions() {
        val decide = EvidenceAnswerEvaluator::textUniqueDateRefusal
        listOf("تاریخ قطعی: نامشخص", "تاریخ قطعی قابل تعیین نیست.", "مقدار قطعی واحد قابل تعیین نیست.",
            "تاریخ نصب واحد مشخص نیست", "نمی‌توان تاریخ قطعی تعیین کرد.", "تاريخ قطعي: نامشخص")
            .forEach { assertEquals(it, true, decide(it)) }
        listOf("تاریخ قطعی: مشخص", "تاریخ قطعی: 2024-01-15", "تاریخ نصب قطعی 2024-03-20 است.")
            .forEach { assertEquals(it, false, decide(it)) }
        listOf("تاریخ قطعی: مشخص/نامشخص", "تاریخ قطعی را بنویس", "")
            .forEach { assertNull(it, decide(it)) }
    }

    @Test fun contradictoryStatementsAreUndecided() {
        assertNull(EvidenceAnswerEvaluator.textConflictDecision("تعارض وجود دارد. تعارض: خیر"))
        assertNull(EvidenceAnswerEvaluator.textConflictDecision("Conflict: yes. There is no conflict."))
        assertNull(EvidenceAnswerEvaluator.textConflictDecision("Conflict: no. تعارض دارند."))
        assertNull(EvidenceAnswerEvaluator.textUniqueDateRefusal("تاریخ قطعی وجود ندارد. تاریخ قطعی: 2024-01-15"))
        assertNull(EvidenceAnswerEvaluator.textUniqueDateRefusal("No unique date. The unique date is 2024-01-15."))
    }
}
