package ai.tesltec.app.memory

import ai.tesltec.app.chat.StoredChatMessage
import ai.tesltec.core.memory.MemoryRecord
import java.security.MessageDigest

data class MemoryProposal(
    val id: String,
    val projectId: String,
    val assistantId: String,
    val category: String,
    val content: String,
    val sourceMessageId: String
)

/**
 * Conservative, local-only extraction of durable statements from user messages.
 * It never calls a model and never writes to storage; every result needs user approval.
 */
object MemoryProposalExtractor {
    private val durableCues = listOf(
        "از این به بعد", "همیشه", "ترجیح می دهم", "ترجیح میدم", "به خاطر بسپار",
        "یادت باشه", "یادت باشد", "هدفم این است", "هدفم اینه", "سبک مورد علاقه",
        "روال من", "from now on", "going forward", "i always", "i prefer",
        "remember that", "please remember", "my goal is", "my workflow"
    )

    private val sensitivePatterns = listOf(
        Regex("""(?i)[a-z0-9._%+-]+@[a-z0-9.-]+\.[a-z]{2,}"""),
        Regex("""(?<!\d)(?:\+?\d[\d\s()-]{8,}\d)(?!\d)"""),
        Regex("""(?i)\b(password|passcode|secret|access token|api[ _-]?key|credit card|bank account|national id|medical|health|diagnosis|medication|health condition|diabetes|cancer|asthma|depression|anxiety|disability|pregnan\w*|religion|ethnicity|race|sexual orientation|politic\w*|criminal record|union membership|home address|street address|current address|home location|precise location)\b"""),
        Regex("""رمز عبور|گذرواژه|رمز یکبار مصرف|شماره کارت|شماره حساب|کد ملی|شماره تلفن|شماره موبایل|آدرس خانه|نشانی خانه|آدرس محل سکونت|نشانی محل سکونت|موقعیت دقیق|بیماری|دارو|تشخیص پزشکی|اطلاعات سلامت|دیابت|سرطان|آسم|افسردگی|اضطراب|بارداری|معلولیت|مذهب|دین|قومیت|نژاد|گرایش جنسی|وابستگی سیاسی|عضویت حزبی|سابقه کیفری""")
    )

    fun extract(
        messages: List<StoredChatMessage>,
        projectId: String,
        assistantId: String,
        existing: List<MemoryRecord>,
        excludedProposalIds: Set<String> = emptySet()
    ): List<MemoryProposal> {
        require(projectId.matches(Regex("[A-Za-z0-9_-]{1,80}")))
        require(assistantId.matches(Regex("[A-Za-z0-9_.-]{1,80}")))
        val knownIds = existing.map { it.id }.toHashSet()
        val knownContent = existing.map { normalize(it.content) }.toHashSet()
        val seen = hashSetOf<String>()
        return messages.asSequence()
            .filter { it.role == "user" }
            .toList().takeLast(30).asSequence()
            .map { it to it.content.trim() }
            .filter { (_, text) ->
                text.length in 20..1_200 &&
                    durableCues.any { cue -> normalize(text).contains(normalize(cue)) } &&
                    !isSensitiveContent(text)
            }
            .mapNotNull { (message, text) ->
                val normalized = normalize(text)
                if (normalized.length < 16 || !seen.add(normalized) || normalized in knownContent) {
                    null
                } else {
                    val id = stableId(projectId, assistantId, normalized)
                    if (id in knownIds || id in excludedProposalIds) null else MemoryProposal(
                        id = id,
                        projectId = projectId,
                        assistantId = assistantId,
                        category = if (text.contains("ترجیح") || text.contains("i prefer", true) || text.contains("مورد علاقه")) "preference" else "project_context",
                        content = text,
                        sourceMessageId = message.id
                    )
                }
            }
            .toList()
            .takeLast(4)
    }

    fun isSensitiveContent(content: String): Boolean {
        val normalized = normalize(content)
        return sensitivePatterns.any { it.containsMatchIn(normalized) }
    }

    fun containsEquivalent(existing: List<MemoryRecord>, content: String): Boolean {
        val candidate = normalize(content)
        return existing.any { normalize(it.content) == candidate }
    }

    fun toRecord(proposal: MemoryProposal, content: String): MemoryRecord {
        val normalized = normalize(content)
        require(normalized.length in 16..4_000)
        require(!isSensitiveContent(content)) { "پیشنهاد شامل اطلاعات حساس است و ذخیره خودکار آن مجاز نیست." }
        return MemoryRecord(
            id = stableId(proposal.projectId, proposal.assistantId, normalized),
            projectId = proposal.projectId,
            category = proposal.category,
            content = content.trim(),
            sensitivity = "private",
            priority = 2,
            createdAt = System.currentTimeMillis(),
            assistantId = proposal.assistantId.takeIf { it != "general" }
        )
    }

    private fun stableId(projectId: String, assistantId: String, normalized: String): String {
        val input = "$projectId|$assistantId|$normalized".toByteArray(Charsets.UTF_8)
        val hash = MessageDigest.getInstance("SHA-256").digest(input)
            .joinToString("") { "%02x".format(it) }
        return "mem_auto_$hash"
    }

    private fun normalize(value: String): String = value
        .lowercase()
        .replace("\u200c", " ")
        .replace(Regex("""[\p{Punct}\s]+"""), " ")
        .trim()
}
