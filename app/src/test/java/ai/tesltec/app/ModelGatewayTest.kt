package ai.tesltec.app

import ai.tesltec.core.model.ModelMessage
import ai.tesltec.core.model.ModelProvider
import ai.tesltec.core.model.ProviderConfig
import ai.tesltec.core.model.ProviderKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelGatewayTest {
    private class FakeProvider(override val id: String) : ModelProvider {
        override suspend fun complete(messages: List<ModelMessage>) =
            ModelMessage("assistant", id)
    }

    @Test fun localSelectionUsesOnlyLocalProvider() {
        var localCalls = 0
        var remoteCalls = 0
        val local = FakeProvider("local")
        val gateway = ModelGateway(
            localProvider = { localCalls++; local },
            remoteProvider = { remoteCalls++; FakeProvider(it.id) }
        )

        assertSame(local, gateway.resolve(ModelSelection.Local))
        assertEquals(1, localCalls)
        assertEquals(0, remoteCalls)
    }

    @Test fun remoteSelectionUsesItsExplicitConfiguration() {
        var localCalls = 0
        var resolvedConfig: ProviderConfig? = null
        val remote = FakeProvider("remote")
        val config = ProviderConfig("gemini", ProviderKind.GEMINI, "gemini-test")
        val gateway = ModelGateway(
            localProvider = { localCalls++; FakeProvider("local") },
            remoteProvider = { resolvedConfig = it; remote }
        )

        assertSame(remote, gateway.resolve(ModelSelection.Remote(config)))
        assertEquals(config, resolvedConfig)
        assertEquals(0, localCalls)
    }

    @Test fun disabledRemoteProviderIsRejectedBeforeConstruction() {
        var remoteCalls = 0
        val gateway = ModelGateway(
            localProvider = { FakeProvider("local") },
            remoteProvider = { remoteCalls++; FakeProvider(it.id) }
        )
        val failure = runCatching {
            gateway.resolve(
                ModelSelection.Remote(
                    ProviderConfig("remote", ProviderKind.OPENAI, "test", enabled = false)
                )
            )
        }.exceptionOrNull()

        assertTrue(failure is IllegalArgumentException)
        assertEquals(0, remoteCalls)
    }

    @Test fun localFailureDoesNotSilentlyFallbackToRemote() {
        var remoteCalls = 0
        val gateway = ModelGateway(
            localProvider = { error("local model unavailable") },
            remoteProvider = { remoteCalls++; FakeProvider(it.id) }
        )

        val failure = runCatching { gateway.resolve(ModelSelection.Local) }.exceptionOrNull()
        assertEquals("local model unavailable", failure?.message)
        assertEquals(0, remoteCalls)
    }
}
