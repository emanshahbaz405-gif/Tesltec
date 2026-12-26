package ai.tesltec.core.knowledge

/**
 * Serializes retrieved evidence as data, not prompt syntax. In particular, '<' and '>'
 * are Unicode-escaped so document text cannot inject llama/Qwen control-token spellings.
 */
object UntrustedEvidenceEnvelope {
    fun encode(kind: String, id: String, title: String, content: String): String {
        require(kind in setOf("memory", "document"))
        return """{"kind":${quote(kind)},"id":${quote(id)},"title":${quote(title)},"content":${quote(content)}}"""
    }

    private fun quote(value: String): String = buildString {
        append('"')
        value.forEach { char ->
            when (char) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000c' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '<' -> append("\\u003c")
                '>' -> append("\\u003e")
                '&' -> append("\\u0026")
                else -> if (char.code < 0x20) append("\\u%04x".format(char.code)) else append(char)
            }
        }
        append('"')
    }
}
