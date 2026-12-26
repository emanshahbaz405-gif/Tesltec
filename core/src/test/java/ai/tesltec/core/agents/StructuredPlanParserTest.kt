package ai.tesltec.core.agents

import org.junit.Assert.*
import org.junit.Test

class StructuredPlanParserTest {
    private val assistants = listOf(
        AssistantDescriptor("general", AssistantDomain.GENERAL),
        AssistantDescriptor("coding", AssistantDomain.SOFTWARE),
        AssistantDescriptor("engineering", AssistantDomain.ELEVATOR),
    )

    @Test fun parsesOrderedPersianPlanAndForcesApprovalForWrites() {
        val json = """{
          "schemaVersion":1,"projectId":"tesltec","intent":"اصلاح و آزمون",
          "steps":[
            {"id":"inspect","assistantId":"general","domain":"GENERAL","objective":"بررسی وضعیت فعلی","dependsOn":[],"toolIds":["github.read"],"risk":"READ_ONLY","requiresApproval":false},
            {"id":"change","assistantId":"coding","domain":"SOFTWARE","objective":"اعمال اصلاح پس از بررسی","dependsOn":["inspect"],"toolIds":["github.write"],"risk":"REVERSIBLE_WRITE","requiresApproval":false}
          ]
        }"""
        val plan = StructuredPlanParser.parse(json, "tesltec", assistants)
        assertEquals("tesltec", plan.projectId)
        assertEquals(listOf("inspect", "change"), plan.steps.map { it.id })
        assertTrue(plan.steps[0].requiresApproval.not())
        assertTrue(plan.steps[1].requiresApproval)
    }

    @Test fun parsesEnglishResearchPlanWithoutInventingTools() {
        val json = """{
          "schemaVersion":1,"projectId":"tesltec","intent":"Compare two documented options",
          "steps":[
            {"id":"collect","assistantId":"general","domain":"RESEARCH","objective":"Extract facts from available sources","dependsOn":[],"toolIds":[],"risk":"READ_ONLY","requiresApproval":false},
            {"id":"compare","assistantId":"general","domain":"GENERAL","objective":"Compare only verified facts","dependsOn":["collect"],"toolIds":[],"risk":"READ_ONLY","requiresApproval":false}
          ]
        }"""
        val plan = StructuredPlanParser.parse(json, "tesltec", assistants)
        assertEquals("Compare two documented options", plan.intent)
        assertEquals(listOf("collect", "compare"), plan.steps.map { it.id })
        assertTrue(plan.steps.all { it.toolIds.isEmpty() })
    }

    @Test fun rejectsPlanForAnotherProject() {
        val json = basePlan().replace("\"tesltec\"", "\"ilianalift\"")
        assertRejected { StructuredPlanParser.parse(json, "tesltec", assistants) }
    }

    @Test fun rejectsUnknownAssistant() {
        val json = basePlan().replace("\"general\"", "\"unknown\"")
        assertRejected { StructuredPlanParser.parse(json, "tesltec", assistants) }
    }

    @Test fun rejectsForwardDependencyAndCycles() {
        val json = basePlan().replace("\"dependsOn\":[]", "\"dependsOn\":[\"later\"]")
        assertRejected { StructuredPlanParser.parse(json, "tesltec", assistants) }
    }

    @Test fun rejectsDuplicateStepIds() {
        val json = """{
          "schemaVersion":1,"projectId":"tesltec","intent":"بررسی",
          "steps":[
            {"id":"same","assistantId":"general","domain":"GENERAL","objective":"اول","dependsOn":[],"toolIds":[],"risk":"READ_ONLY","requiresApproval":false},
            {"id":"same","assistantId":"coding","domain":"SOFTWARE","objective":"دوم","dependsOn":["same"],"toolIds":[],"risk":"READ_ONLY","requiresApproval":false}
          ]
        }"""
        assertRejected { StructuredPlanParser.parse(json, "tesltec", assistants) }
    }

    private fun basePlan() = """{
      "schemaVersion":1,"projectId":"tesltec","intent":"بررسی",
      "steps":[{"id":"inspect","assistantId":"general","domain":"GENERAL","objective":"بررسی","dependsOn":[],"toolIds":[],"risk":"READ_ONLY","requiresApproval":false}]
    }"""

    private fun assertRejected(block: () -> Unit) {
        try { block(); fail("Expected plan validation to reject input") }
        catch (_: IllegalArgumentException) { }
    }
}
