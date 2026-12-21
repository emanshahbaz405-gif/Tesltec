package ai.tesltec.app

import ai.tesltec.core.model.ProviderKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderConnectionManagerTest {
    @Test fun everyProviderStartsReadyAndIndependent() {
        val manager = ProviderConnectionManager()
        ProviderKind.values().forEach { kind ->
            assertEquals(ProviderConnectionState.READY, manager.statusFor(kind).state)
        }
        manager.update(ProviderKind.OPENAI, ProviderConnectionState.CONNECTING, "در حال اتصال")
        assertEquals(ProviderConnectionState.CONNECTING, manager.statusFor(ProviderKind.OPENAI).state)
        assertEquals(ProviderConnectionState.READY, manager.statusFor(ProviderKind.ANTHROPIC).state)
    }

    @Test fun recordsSuccessfulConnectionAndProviderError() {
        val manager = ProviderConnectionManager()
        manager.update(ProviderKind.OPENAI, ProviderConnectionState.CONNECTED, "پاسخ دریافت شد.")
        manager.update(ProviderKind.ANTHROPIC, ProviderConnectionState.ERROR, "خطای شبکه")
        assertEquals(ProviderConnectionState.CONNECTED, manager.statusFor(ProviderKind.OPENAI).state)
        assertEquals(ProviderConnectionState.ERROR, manager.statusFor(ProviderKind.ANTHROPIC).state)
        assertEquals("خطای شبکه", manager.statusFor(ProviderKind.ANTHROPIC).message)
    }

    @Test fun recordsCancellationWithoutChangingOtherProviders() {
        val manager = ProviderConnectionManager()
        manager.update(ProviderKind.GEMINI, ProviderConnectionState.CANCELLED, "درخواست لغو شد")
        assertEquals(ProviderConnectionState.CANCELLED, manager.statusFor(ProviderKind.GEMINI).state)
        assertEquals(ProviderConnectionState.READY, manager.statusFor(ProviderKind.OPENAI_COMPATIBLE).state)
    }

    @Test fun switchingProvidersRestoresTheirOwnPreviousStatus() {
        val manager = ProviderConnectionManager()
        manager.update(ProviderKind.OPENAI, ProviderConnectionState.CONNECTED, "OpenAI connected")
        manager.update(ProviderKind.ANTHROPIC, ProviderConnectionState.ERROR, "Anthropic failed")
        manager.update(ProviderKind.GEMINI, ProviderConnectionState.CANCELLED, "Gemini cancelled")

        assertEquals(ProviderConnectionState.CONNECTED, manager.select(ProviderKind.OPENAI).state)
        assertEquals("Anthropic failed", manager.select(ProviderKind.ANTHROPIC).message)
        assertEquals(ProviderConnectionState.CANCELLED, manager.select(ProviderKind.GEMINI).state)
        assertEquals(ProviderKind.GEMINI, manager.selectedProvider)
    }

    @Test fun selectingUninitializedProviderReturnsReadyStateAndUpdatesSelection() {
        val manager = ProviderConnectionManager(ProviderKind.OPENAI)
        val selected = manager.select(ProviderKind.OPENAI_COMPATIBLE)
        assertEquals(ProviderConnectionState.READY, selected.state)
        assertEquals(ProviderKind.OPENAI_COMPATIBLE, manager.selectedProvider)
    }

    @Test fun snapshotIsImmutableAndContainsOnlyRecordedProviders() {
        val manager = ProviderConnectionManager()
        manager.update(ProviderKind.OPENAI, ProviderConnectionState.CONNECTING, "connecting")
        val snapshot = manager.snapshot()
        assertTrue(snapshot.containsKey(ProviderKind.OPENAI))
        assertFalse(snapshot.containsKey(ProviderKind.GEMINI))
        assertEquals(1, snapshot.size)
    }
}
