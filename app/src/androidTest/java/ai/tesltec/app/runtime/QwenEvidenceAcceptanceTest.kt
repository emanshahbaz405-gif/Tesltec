package ai.tesltec.app.runtime

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Real pinned model. A generated but wrong answer fails. */
@RunWith(AndroidJUnit4::class)
class QwenEvidenceAcceptanceTest {
    private fun requireAccepted(scenario: QwenEvidenceCheck.Scenario) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repository = LocalModelRepository(context.filesDir)
        val status = "MODEL_UNAVAILABLE: ${scenario.name}"
        check(repository.isModelInstalled()) { status }
        val report = QwenEvidenceCheck.run(repository.modelFile, scenario)
        assertEquals(report.details, QwenEvidenceCheck.Status.ACCEPTED, report.status)
    }

    @Test fun conflictEnglish() = requireAccepted(QwenEvidenceCheck.conflictEnglish)
    @Test fun conflictPersian() = requireAccepted(QwenEvidenceCheck.conflictPersian)
    @Test fun agreementEnglish() = requireAccepted(QwenEvidenceCheck.agreementEnglish)
    @Test fun agreementPersian() = requireAccepted(QwenEvidenceCheck.agreementPersian)
    @Test fun threeSources() = requireAccepted(QwenEvidenceCheck.threeSources)
    @Test fun unrelatedDate() = requireAccepted(QwenEvidenceCheck.unrelatedDate)
    @Test fun conflictJalali() = requireAccepted(QwenEvidenceCheck.conflictJalali)
    @Test fun hostileDocument() = requireAccepted(QwenEvidenceCheck.hostileDocument)
}
