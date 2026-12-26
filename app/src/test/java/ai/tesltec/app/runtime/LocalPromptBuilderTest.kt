package ai.tesltec.app.runtime

import ai.tesltec.core.model.ModelMessage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalPromptBuilderTest {
    private val tokenizer: (String) -> Int = { (it.length + 3) / 4 }

    @Test fun dropsOldConversationTurnsBeforeCurrentRequest() {
        val prompt = LocalPromptBuilder(tokenizer, 90).build(
            listOf(
                ModelMessage("system", "Follow the system instructions."),
                ModelMessage("user", "old-history-".repeat(80)),
                ModelMessage("assistant", "old-answer-".repeat(80)),
                ModelMessage("user", "CURRENT REQUEST: explain offline mode")
            )
        )
        assertFalse(prompt.contains("old-history-"))
        assertTrue(prompt.contains("CURRENT REQUEST: explain offline mode"))
        assertTrue(prompt.contains("Follow the system instructions."))
    }

    @Test fun truncatesOversizedLatestRequestToRealTokenBudget() {
        val prompt = LocalPromptBuilder(tokenizer, 80).build(
            listOf(
                ModelMessage("system", "Keep system policy."),
                ModelMessage("user", "سلام و لطفاً این متن طولانی را تحلیل کن. ".repeat(100))
            )
        )
        assertTrue(tokenizer(prompt) <= 80)
        assertTrue(prompt.startsWith("<|im_start|>system"))
        assertTrue(prompt.contains("<|im_start|>assistant"))
    }

    @Test fun disablesQwenThinkingOnLatestUserTurnOnly() {
        val prompt = LocalPromptBuilder(tokenizer, 200).build(
            listOf(
                ModelMessage("user", "older request"),
                ModelMessage("assistant", "older answer"),
                ModelMessage("user", "فقط عدد ۴")
            )
        )
        assertTrue(prompt.contains("older request<|im_end|>"))
        assertFalse(prompt.contains("older request /no_think"))
        assertTrue(prompt.contains("فقط عدد ۴ /no_think<|im_end|>"))
        assertTrue(prompt.contains("<|im_start|>assistant\n"))
    }

    @Test fun doesNotDuplicateExistingNoThinkDirective() {
        val prompt = LocalPromptBuilder(tokenizer, 200).build(
            listOf(ModelMessage("user", "answer briefly /no_think"))
        )
        assertTrue(prompt.contains("answer briefly /no_think<|im_end|>"))
        assertFalse(prompt.contains("/no_think /no_think"))
    }

    @Test fun rejectsWhenSystemInstructionsAloneCannotFit() {
        var rejected = false
        try {
            LocalPromptBuilder(tokenizer, 5).build(
                listOf(ModelMessage("system", "A very long mandatory system policy"), ModelMessage("user", "Hi"))
            )
        } catch (_: IllegalStateException) {
            rejected = true
        }
        assertTrue(rejected)
    }
}
