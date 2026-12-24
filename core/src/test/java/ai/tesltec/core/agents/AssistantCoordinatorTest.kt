package ai.tesltec.core.agents

import ai.tesltec.core.security.RiskLevel
import ai.tesltec.core.security.ToolPermission
import org.junit.Assert.*
import org.junit.Test

class AssistantCoordinatorTest {
    private val coordinator = AssistantCoordinator()
    private val assistants = listOf(
        AssistantDescriptor("general", AssistantDomain.GENERAL),
        AssistantDescriptor("coding", AssistantDomain.SOFTWARE),
        AssistantDescriptor("engineering", AssistantDomain.ELEVATOR),
        AssistantDescriptor("ilianalift", AssistantDomain.BUSINESS),
    )

    @Test
    fun multiDomainRequestCreatesOrderedSpecialistHandoffs() {
        val plan = coordinator.plan("ilianalift", "کد و طراحی آسانسور را بررسی کن", assistants)
        assertEquals(listOf(AssistantDomain.SOFTWARE, AssistantDomain.ELEVATOR), plan.workItems.map { it.domain })
        assertTrue(plan.workItems[0].dependsOn.isEmpty())
        assertEquals(listOf(plan.workItems[0].id), plan.workItems[1].dependsOn)
        assertEquals(listOf(plan.workItems[0]), coordinator.readyWorkItems(plan, emptyList()))
    }

    @Test
    fun completedOutputIsPassedOnlyToDependentSpecialist() {
        val plan = coordinator.plan("personal", "کد و آسانسور", assistants)
        val first = plan.workItems.first()
        val second = plan.workItems[1]
        val output = coordinator.recordOutput(plan, emptyList(), first.id, first.assistantId, "نتیجه بررسی کد")
        assertEquals(listOf(second), coordinator.readyWorkItems(plan, output))
        assertTrue(coordinator.contextFor(second, plan, output).contains("نتیجه بررسی کد"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOutputFromUnexpectedAssistant() {
        val plan = coordinator.plan("personal", "برنامه‌نویسی", assistants)
        val item = plan.workItems.single()
        coordinator.recordOutput(plan, emptyList(), item.id, "general", "خروجی")
    }

    @Test
    fun progressReportsCompletedStagesAndNextReadySpecialist() {
        val plan = coordinator.plan("ilianalift", "کد و طراحی آسانسور را بررسی کن", assistants)
        val initial = coordinator.progress(plan, emptyList())
        assertEquals(2, initial.totalWorkItems)
        assertEquals(0, initial.completedWorkItems)
        assertEquals(plan.workItems.first().id, initial.nextWorkItemId)
        assertFalse(initial.isComplete)

        val first = plan.workItems.first()
        val outputs = coordinator.recordOutput(plan, emptyList(), first.id, first.assistantId, "نتیجه")
        val next = coordinator.progress(plan, outputs)
        assertEquals(1, next.completedWorkItems)
        assertEquals(plan.workItems[1].id, next.nextWorkItemId)
        assertFalse(next.isComplete)

        val second = plan.workItems[1]
        val completed = coordinator.recordOutput(plan, outputs, second.id, second.assistantId, "نتیجه دوم")
        val final = coordinator.progress(plan, completed)
        assertEquals(2, final.completedWorkItems)
        assertNull(final.nextWorkItemId)
        assertTrue(final.isComplete)
    }

    @Test
    fun progressRejectsOutputFromAnotherPlan() {
        val plan = coordinator.plan("personal", "برنامه‌نویسی", assistants)
        val otherPlan = coordinator.plan("personal", "آسانسور", assistants)
        val foreign = AgentOutput(otherPlan.workItems.single().id, otherPlan.workItems.single().assistantId, "خروجی")
        try {
            coordinator.progress(plan, listOf(foreign))
            fail("Expected foreign work item to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected: outputs cannot be mixed across plans.
        }
    }

    @Test
    fun allWritesRequireExplicitApproval() {
        val permission = ToolPermission("github.write", RiskLevel.REVERSIBLE_WRITE)
        val denied = coordinator.authorizeTool(permission, userApproved = false)
        assertFalse(denied.allowed)
        assertTrue(denied.requiresApproval)
        assertTrue(coordinator.authorizeTool(permission, userApproved = true).allowed)
        assertTrue(coordinator.authorizeTool(ToolPermission("docs.read", RiskLevel.READ_ONLY), false).allowed)
    }
}
