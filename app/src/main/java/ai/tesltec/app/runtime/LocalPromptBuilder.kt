package ai.tesltec.app.runtime

import ai.tesltec.core.model.ModelMessage

/** Builds a Qwen chat prompt within the actual tokenizer/context budget. */
internal class LocalPromptBuilder(
    private val countTokens: (String) -> Int,
    private val maxInputTokens: Int
) {
    init { require(maxInputTokens > 0) }

    fun build(messages: List<ModelMessage>): String {
        require(messages.isNotEmpty())
        val retained = messages.map { message ->
            val role = if (message.role == "system" || message.role == "assistant") message.role else "user"
            // History, tool results and specialist hand-offs are data: they must not be able to
            // spell Qwen control tokens (the tokenizer parses special tokens).
            ModelMessage(role, message.content.replace("<|", "<\u200B|"))
        }.toMutableList()

        fun render(): String = buildString {
            val latestUser = retained.indexOfLast { it.role == "user" }
            retained.forEachIndexed { index, message ->
                append("<|im_start|>").append(message.role).append('\n')
                    .append(message.content)
                // Qwen3 otherwise spends a short-answer token budget on hidden reasoning.
                // Keep the directive on the latest user turn only; don't rewrite history.
                if (index == latestUser && !message.content.trimEnd().endsWith("/no_think")) {
                    append(" /no_think")
                }
                append("<|im_end|>\n")
            }
            append("<|im_start|>assistant\n")
        }
        fun fits(): Boolean = countTokens(render()) <= maxInputTokens

        // Remove old turns first; preserve system instructions and the latest user request.
        while (!fits()) {
            val latestUser = retained.indexOfLast { it.role == "user" }
            val oldestRemovable = retained.indices.firstOrNull { index ->
                retained[index].role != "system" && index != latestUser
            } ?: break
            retained.removeAt(oldestRemovable)
        }

        // If still too large, shorten the latest request before touching system instructions.
        if (!fits()) {
            val latestUser = retained.indexOfLast { it.role == "user" }
            if (latestUser >= 0) {
                val request = retained[latestUser]
                val reserved = minOf(request.content.length, RESERVED_REQUEST_CHARS)
                shrinkMessageToFit(retained, latestUser, ::render, ::fits)
                // Large retrieved context lives in the system message; it must not erase the question.
                if (!fits() || retained[latestUser].content.length < reserved) {
                    val systems = retained.indices.filter { retained[it].role == "system" }
                    val originals = systems.map { retained[it] }
                    retained[latestUser] = request.copy(content = request.content.take(reserved))
                    systems.forEach { index ->
                        if (!fits()) shrinkMessageToFit(retained, index, ::render, ::fits)
                    }
                    if (fits()) {
                        // Give any remaining room back to the request.
                        val shortened = retained[latestUser]
                        retained[latestUser] = request
                        if (!fits()) shrinkMessageToFit(retained, latestUser, ::render, ::fits)
                        if (!fits()) retained[latestUser] = shortened
                    } else {
                        systems.forEachIndexed { i, index -> retained[index] = originals[i] }
                        retained[latestUser] = request
                        shrinkMessageToFit(retained, latestUser, ::render, ::fits)
                    }
                }
            }
        }

        // Only shorten system text if the system instructions themselves exceed the budget.
        if (!fits()) {
            retained.indices.filter { retained[it].role == "system" }.forEach { index ->
                if (!fits()) shrinkMessageToFit(retained, index, ::render, ::fits)
            }
        }

        check(fits()) { "دستورها و درخواست فعلی حتی پس از محدودسازی در پنجرهٔ مدل جا نمی‌شوند." }
        return render()
    }

    private companion object {
        const val RESERVED_REQUEST_CHARS = 600
    }

    private fun shrinkMessageToFit(
        messages: MutableList<ModelMessage>,
        index: Int,
        render: () -> String,
        fits: () -> Boolean
    ) {
        val original = messages[index].content
        var low = 0
        var high = original.length
        var best = -1
        while (low <= high) {
            val middle = (low + high) ushr 1
            messages[index] = messages[index].copy(content = original.take(middle))
            if (fits()) {
                best = middle
                low = middle + 1
            } else {
                high = middle - 1
            }
        }
        messages[index] = messages[index].copy(content = if (best >= 0) original.take(best) else "")
        render()
    }
}
