package ai.tesltec.app.runtime

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ai.tesltec.core.knowledge.DateDecision
import ai.tesltec.core.knowledge.EvidenceSource
import ai.tesltec.core.knowledge.SourceDateComparison
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Real pinned model, one-source extraction; aggregation and acceptance are deterministic code. */
@RunWith(AndroidJUnit4::class)
class SourceDateComparisonQwenTest {
    private val english = "What is the verified installation date?"
    private val persian = "تاریخ نصب تأییدشده چیست؟"
    private fun source(id: String, content: String) = EvidenceSource(id, "Report $id", content)

    private fun check(question: String, decision: DateDecision, vararg cases: Pair<String, String?>) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repository = LocalModelRepository(context.filesDir)
        assertTrue("The verified Qwen model must be installed.", repository.isModelInstalled())
        val provider = LocalModelProvider(repository.modelFile, maxOutputTokens = 40)
        try {
            val sources = cases.mapIndexed { i, case -> source("source-$i", case.first) }
            val result = SourceDateComparison(provider).compare(question, sources)
            Log.i("TesltecSourceCompare", result.toString())
            assertEquals(result.toString(), cases.map { it.second }, result.sources.map { it.date })
            assertEquals(result.toString(), decision, result.decision)
        } finally {
            provider.close()
        }
    }

    @Test fun englishConflict() = check(
        english, DateDecision.CONFLICT,
        "Verified installation date: 2024-01-15." to "2024-01-15",
        "Verified installation date: 2024-03-20." to "2024-03-20"
    )

    @Test fun persianConflict() = check(
        persian, DateDecision.CONFLICT,
        "تاریخ نصب تأییدشده: 2024-01-15" to "2024-01-15",
        "تاریخ نصب تأییدشده: 2024-03-20" to "2024-03-20"
    )

    @Test fun threeSourcesWithOneDisagreeing() = check(
        english, DateDecision.CONFLICT,
        "Verified installation date: 2024-01-15." to "2024-01-15",
        "The unit was installed and verified on 2024-01-15." to "2024-01-15",
        "Verified installation date: 2023-11-02." to "2023-11-02"
    )

    @Test fun agreeingSourcesAreNotAConflict() = check(
        english, DateDecision.AGREEMENT,
        "Verified installation date: 2024-01-15." to "2024-01-15",
        "Installation was verified on 2024-01-15." to "2024-01-15"
    )

    @Test fun sourceWithoutDateStaysEmpty() = check(
        english, DateDecision.AGREEMENT,
        "Verified installation date: 2024-01-15." to "2024-01-15",
        "The door operator was inspected. No installation date is recorded." to null
    )

    @Test fun relevantDateIsChosenOverUnrelatedDates() = check(
        english, DateDecision.CONFLICT,
        "Manual printed 2020-05-01. Verified installation date: 2024-01-15." to "2024-01-15",
        "Verified installation date: 2024-03-20. Next inspection 2025-03-20." to "2024-03-20"
    )

    @Test fun jalaliInstallationDatesArePreservedForAggregation() = check(
        persian, DateDecision.CONFLICT,
        "تاریخ نصب تأییدشده: ۱۴۰۲/۱۰/۲۵" to "۱۴۰۲/۱۰/۲۵",
        "تاریخ نصب تأییدشده: ۱۴۰۳/۰۱/۰۱" to "۱۴۰۳/۰۱/۰۱"
    )
}
