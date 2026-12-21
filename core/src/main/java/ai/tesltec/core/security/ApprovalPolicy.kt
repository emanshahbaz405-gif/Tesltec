package ai.tesltec.core.security

enum class RiskLevel { READ_ONLY, REVERSIBLE_WRITE, SENSITIVE, DESTRUCTIVE }

data class ToolPermission(
    val toolId: String,
    val risk: RiskLevel,
    val requiresUserApproval: Boolean = risk >= RiskLevel.SENSITIVE,
)
