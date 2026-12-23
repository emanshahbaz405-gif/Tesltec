package ai.tesltec.tools

import ai.tesltec.core.connectors.GitHubReadOnlyConnector
import ai.tesltec.core.security.RiskLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Safe adapters for the existing GitHub read-only connector. */
class GitHubCurrentUserTool(
    private val connector: GitHubReadOnlyConnector
) : TesltecTool {
    override val descriptor = ToolDescriptor(
        id = "github.current_user",
        title = "مشاهده حساب GitHub متصل",
        risk = RiskLevel.READ_ONLY,
        requiresUserApproval = false
    )

    override suspend fun execute(arguments: Map<String, String>): String {
        require(arguments.isEmpty()) { "این ابزار ورودی نمی‌پذیرد." }
        return withContext(Dispatchers.IO) { connector.currentUser().toString() }
    }
}

class GitHubRepositoryLookupTool(
    private val connector: GitHubReadOnlyConnector
) : TesltecTool {
    override val descriptor = ToolDescriptor(
        id = "github.repository.read",
        title = "مشاهده اطلاعات مخزن GitHub",
        risk = RiskLevel.READ_ONLY,
        requiresUserApproval = false
    )

    override suspend fun execute(arguments: Map<String, String>): String {
        require(arguments.keys == setOf("owner", "name")) { "پارامترهای ابزار معتبر نیستند." }
        return withContext(Dispatchers.IO) { connector.repository(arguments.getValue("owner"), arguments.getValue("name")).toString() }
    }
}
