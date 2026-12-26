package ai.tesltec.core.agents

import org.json.JSONObject

enum class PlannedRisk { READ_ONLY, REVERSIBLE_WRITE, IRREVERSIBLE_WRITE }

data class PlannedStep(
    val id: String,
    val assistantId: String,
    val domain: AssistantDomain,
    val objective: String,
    val dependsOn: List<String>,
    val toolIds: List<String>,
    val risk: PlannedRisk,
    val requiresApproval: Boolean,
)

data class StructuredAssistantPlan(
    val projectId: String,
    val intent: String,
    val steps: List<PlannedStep>,
)

/**
 * Strict boundary for model-proposed plans. Parsing never executes tools or grants permissions.
 * Dependencies must point backward, which makes the accepted plan acyclic and deterministic.
 */
object StructuredPlanParser {
    fun parse(
        rawJson: String,
        expectedProjectId: String,
        assistants: List<AssistantDescriptor>,
    ): StructuredAssistantPlan {
        require(rawJson.length in 2..32_000) { "حجم برنامهٔ ساخت‌یافته نامعتبر است." }
        require(expectedProjectId.matches(Regex("[A-Za-z0-9_-]{1,80}"))) { "شناسه پروژه نامعتبر است." }
        val root = JSONObject(rawJson)
        require(root.getInt("schemaVersion") == 1) { "نسخهٔ طرح پشتیبانی نمی‌شود." }
        val projectId = root.getString("projectId")
        require(projectId == expectedProjectId) { "برنامه متعلق به پروژهٔ فعال نیست." }
        val intent = root.getString("intent").trim()
        require(intent.isNotEmpty() && intent.length <= 500) { "هدف برنامه نامعتبر است." }
        val rawSteps = root.getJSONArray("steps")
        require(rawSteps.length() in 1..8) { "تعداد مراحل برنامه باید بین ۱ تا ۸ باشد." }

        val assistantIds = assistants.map { it.id }.toSet()
        require(assistantIds.isNotEmpty()) { "فهرست دستیارهای مجاز خالی است." }
        val accepted = mutableListOf<PlannedStep>()
        val seenIds = mutableSetOf<String>()

        for (index in 0 until rawSteps.length()) {
            val item = rawSteps.getJSONObject(index)
            val id = item.getString("id")
            require(id.matches(Regex("[A-Za-z0-9_-]{1,48}")) && seenIds.add(id)) {
                "شناسهٔ مرحله نامعتبر یا تکراری است."
            }
            val assistantId = item.getString("assistantId")
            require(assistantId in assistantIds) { "دستیار انتخاب‌شده در پروژه مجاز نیست." }
            val domain = runCatching { AssistantDomain.valueOf(item.getString("domain")) }
                .getOrElse { throw IllegalArgumentException("حوزهٔ تخصصی برنامه نامعتبر است.") }
            val objective = item.getString("objective").trim()
            require(objective.isNotEmpty() && objective.length <= 2_000) { "شرح مرحله نامعتبر است." }

            val dependencies = item.getJSONArray("dependsOn").let { array ->
                (0 until array.length()).map { array.getString(it) }
            }
            require(dependencies.size == dependencies.distinct().size &&
                dependencies.all { dependency -> accepted.any { it.id == dependency } }) {
                "وابستگی مرحله نامعتبر است؛ فقط به مراحل قبلی می‌توان وابسته بود."
            }

            val tools = item.getJSONArray("toolIds").let { array ->
                (0 until array.length()).map { array.getString(it) }
            }
            require(tools.size <= 5 && tools.size == tools.distinct().size &&
                tools.all { it.matches(Regex("[A-Za-z0-9_.:-]{1,100}")) }) {
                "فهرست ابزارهای پیشنهادی نامعتبر است."
            }
            val risk = runCatching { PlannedRisk.valueOf(item.getString("risk")) }
                .getOrElse { throw IllegalArgumentException("سطح ریسک برنامه نامعتبر است.") }
            val modelRequestedApproval = item.get("requiresApproval")
            require(modelRequestedApproval is Boolean) { "وضعیت تأیید کاربر باید صریح باشد." }
            val approvalRequired = modelRequestedApproval || risk != PlannedRisk.READ_ONLY

            accepted += PlannedStep(
                id = id,
                assistantId = assistantId,
                domain = domain,
                objective = objective,
                dependsOn = dependencies,
                toolIds = tools,
                risk = risk,
                requiresApproval = approvalRequired,
            )
        }
        return StructuredAssistantPlan(projectId, intent, accepted)
    }
}
