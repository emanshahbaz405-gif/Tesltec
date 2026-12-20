package ai.tesltec.tools

import ai.tesltec.core.security.RiskLevel

data class ToolDescriptor(
    val id: String,
    val title: String,
    val risk: RiskLevel,
)

interface TesltecTool {
    val descriptor: ToolDescriptor
    suspend fun execute(arguments: Map<String, String>): String
}
