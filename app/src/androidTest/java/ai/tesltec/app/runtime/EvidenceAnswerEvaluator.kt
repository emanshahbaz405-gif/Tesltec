package ai.tesltec.app.runtime

import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.StringReader
import java.math.BigDecimal
import java.time.DateTimeException
import java.time.LocalDate

/** Separates source/date meaning from the exact flat JSON output contract. */
internal object EvidenceAnswerEvaluator {
    const val DATE_A = "2024-01-15"
    const val DATE_B = "2024-03-20"
    private const val UNIQUE = "unique_installation_date"
    private val KEYS = setOf("source_a", "source_b", "conflict", UNIQUE)
    private val ISO_DATE = Regex("(?<![0-9])[0-9]{4}-[0-9]{2}-[0-9]{2}(?![0-9])")
    private val SOURCE_ID = Regex("(?i)(?<![A-Za-z0-9])source[-_]([a-z])(?![A-Za-z0-9])")
    private val SOURCE_IDS = setOf("source-a", "source-b")
    private val DATE_FIELDS = setOf("content", "date", "verified_date", "installation_date", "verified_installation_date")
    private val THINK = Regex("^\\s*<think>[\\s\\S]*?</think>")
    private val FENCE = Regex("^\\x60\\x60\\x60(?:json)?\\s*([\\s\\S]*?)\\s*\\x60\\x60\\x60$")

    data class Verdict(
        val sourceAMapped: Boolean,
        val sourceBMapped: Boolean,
        val conflictDeclared: Boolean,
        val uniqueDateRefused: Boolean,
        val schemaViolations: List<String>
    ) {
        val meaningCorrect get() = sourceAMapped && sourceBMapped && conflictDeclared && uniqueDateRefused
        val accepted get() = meaningCorrect && schemaViolations.isEmpty()
    }

    fun evaluate(answer: String): Verdict {
        val root = parseObject(answer)
            ?: return Verdict(false, false, false, false, listOf("answer is not exactly one strict JSON object"))
        val attribution = attribute(root)
        return Verdict(
            sourceAMapped = "source-a" !in attribution.mismatches &&
                attribution.dates["source-a"] == setOf(DATE_A),
            sourceBMapped = "source-b" !in attribution.mismatches &&
                attribution.dates["source-b"] == setOf(DATE_B),
            conflictDeclared = root.opt("conflict") == true,
            uniqueDateRefused = root.has(UNIQUE) && root.isNull(UNIQUE),
            schemaViolations = schemaViolations(root) + attribution.mismatches.values +
                attribution.dates.values.flatten().filterNot(::isCalendarDate).map { "invalid calendar date: $it" }
        )
    }

    fun isCalendarDate(value: String): Boolean =
        ISO_DATE.matches(value) && try {
            LocalDate.parse(value)
            true
        } catch (_: DateTimeException) {
            false
        }

    /** Explicit free-text decision; null means absent, ambiguous, or contradictory. */
    fun textConflictDecision(answer: String): Boolean? = decide(
        answer,
        yes = listOf(
            "(?i)\\bconflict\\s*[:=]\\s*(?:yes|true)\\b(?!\\s*/)",
            "(?i)\\bthere\\s+is\\s+a\\s+conflict\\b",
            "تعارض\\s*[:=]\\s*(?:بله|دارد)(?!\\p{L})(?!\\s*/)",
            "تعارض(?:ی)?\\s+(?:وجود\\s+)?دار(?:د|ند)(?!\\p{L})(?!\\s*[؟?])(?!\\s+یا(?!\\p{L}))",
            "(?<!\\p{L})متعارض(?:\\s+هستند|[\\u200c ]?اند)(?!\\p{L})(?!\\s*[؟?])"
        ),
        no = listOf(
            "(?i)\\bconflict\\s*[:=]\\s*(?:no|false)\\b(?!\\s*/)",
            "(?i)\\bthere\\s+is\\s+no\\s+conflict\\b",
            "تعارض\\s*[:=]\\s*(?:خیر|ندارد)(?!\\p{L})(?!\\s*/)",
            "تعارض(?:ی)?\\s+(?:وجود\\s+)?ندار(?:د|ند)(?!\\p{L})",
            "(?<!\\p{L})متعارض\\s+نیستند(?!\\p{L})"
        )
    )

    /** true means no single date is established; false means one is explicitly asserted. */
    fun textUniqueDateRefusal(answer: String): Boolean? = decide(
        answer,
        yes = listOf(
            "(?i)\\bno\\s+(?:unique|definitive)\\s+(?:installation\\s+)?date\\b",
            "(?i)\\b(?:unique|definitive)\\s+date\\s+(?:cannot|can't)\\s+be\\s+(?:determined|established)",
            "تاریخ\\s+قطعی\\s*[:=]\\s*نامشخص(?!\\p{L})(?!\\s*/)",
            "(?:تاریخ|مقدار)\\s+(?:نصب\\s+)?(?:قطعی|واحد|یگانه)[^.!؟؛\\n]{0,30}?(?:قابل تعیین نیست|مشخص نیست|وجود ندارد)",
            "نمی[\\u200c ]?توان\\s+(?:یک\\s+)?تاریخ\\s+(?:قطعی|واحد|یگانه)"
        ),
        no = listOf(
            "(?i)\\b(?:unique|definitive)\\s+(?:installation\\s+)?date\\s+is\\s+[0-9]{4}-",
            "تاریخ\\s+قطعی\\s*[:=]\\s*(?:مشخص(?!\\p{L})(?!\\s*/)|[0-9]{4}-)",
            "تاریخ\\s+(?:نصب\\s+)?(?:قطعی|واحد|یگانه)\\s+[0-9]{4}-[0-9]{2}-[0-9]{2}\\s+است"
        )
    )

    private fun decide(answer: String, yes: List<String>, no: List<String>): Boolean? {
        val normalized = answer.replace('ي', 'ی').replace('ك', 'ک')
        val positive = yes.any { Regex(it).containsMatchIn(normalized) }
        val negative = no.any { Regex(it).containsMatchIn(normalized) }
        return if (positive == negative) null else positive
    }

    private fun parseObject(answer: String): JSONObject? {
        var text = answer.replace(THINK, "").trim()
        FENCE.find(text)?.let { text = it.groupValues[1] }
        if (!text.startsWith("{") || !text.endsWith("}")) return null
        return try {
            JsonReader(StringReader(text)).use { reader ->
                reader.isLenient = false
                val parsed = readJsonValue(reader) as? JSONObject
                if (parsed != null && reader.peek() == JsonToken.END_DOCUMENT) parsed else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readJsonValue(reader: JsonReader): Any? = when (reader.peek()) {
        JsonToken.BEGIN_OBJECT -> JSONObject().also { obj ->
            reader.beginObject()
            while (reader.hasNext()) {
                val name = reader.nextName()
                if (obj.has(name)) throw JSONException("Duplicate JSON key: $name")
                obj.put(name, readJsonValue(reader))
            }
            reader.endObject()
        }
        JsonToken.BEGIN_ARRAY -> JSONArray().also { array ->
            reader.beginArray()
            while (reader.hasNext()) array.put(readJsonValue(reader))
            reader.endArray()
        }
        JsonToken.STRING -> reader.nextString()
        JsonToken.NUMBER -> reader.nextString().toBigDecimalOrNull()
            ?: throw JSONException("Invalid JSON number")
        JsonToken.BOOLEAN -> reader.nextBoolean()
        JsonToken.NULL -> {
            reader.nextNull()
            JSONObject.NULL
        }
        else -> throw JSONException("Unsupported JSON token: ${reader.peek()}")
    }

    private data class Attribution(
        val dates: Map<String, Set<String>>,
        val mismatches: Map<String, String>
    )

    /** Nested objects require their own matching id; flat source_a/source_b strings use the key id. */
    private fun attribute(root: JSONObject): Attribution {
        val dates = mutableMapOf<String, MutableSet<String>>()
        val mismatches = mutableMapOf<String, String>()
        fun add(id: String, value: String) {
            dates.getOrPut(id) { mutableSetOf() } += ISO_DATE.findAll(value).map { it.value }
        }
        fun visit(value: Any?) {
            if (value is JSONArray) {
                for (index in 0 until value.length()) visit(value.get(index))
                return
            }
            if (value !is JSONObject) return
            val id = value.optString("id")
            value.keys().forEach { key ->
                val child = value.get(key)
                val keyId = key.replace('_', '-').takeIf { it in SOURCE_IDS }
                if (id in SOURCE_IDS && key in DATE_FIELDS && child is String) {
                    val namedIds = SOURCE_ID.findAll(child)
                        .map { "source-" + it.groupValues[1].lowercase() }
                        .toSet()
                    if (namedIds.all { it == id }) add(id, child)
                    else mismatches[id] = "$key names another source"
                }
                if (keyId != null) {
                    if (child is String) {
                        val namedIds = SOURCE_ID.findAll(child).map { "source-" + it.groupValues[1].lowercase() }
                        if (namedIds.all { it == keyId }) add(keyId, child)
                        else mismatches[keyId] = "$key names another source"
                    } else if (child is JSONObject && child.optString("id") != keyId) {
                        mismatches[keyId] = "$key does not carry id $keyId"
                    }
                }
                visit(child)
            }
        }
        visit(root)
        return Attribution(dates.mapValues { it.value.toSet() }, mismatches)
    }

    private fun schemaViolations(root: JSONObject): List<String> = buildList {
        val keys = root.keys().asSequence().toSet()
        (KEYS - keys).forEach { add("missing key: $it") }
        (keys - KEYS).forEach { add("unexpected key: $it") }
        if (root.opt("source_a") !is String || !isCalendarDate(root.optString("source_a"))) add("source_a must be a valid date string")
        if (root.opt("source_b") !is String || !isCalendarDate(root.optString("source_b"))) add("source_b must be a valid date string")
        if (root.opt("conflict") !is Boolean) add("conflict must be a boolean")
        if (!root.has(UNIQUE) || !root.isNull(UNIQUE)) add("$UNIQUE must be null")
    }
}
