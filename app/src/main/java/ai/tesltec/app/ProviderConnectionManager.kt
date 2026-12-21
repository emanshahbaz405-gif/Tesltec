package ai.tesltec.app

import ai.tesltec.core.model.ProviderKind

enum class ProviderConnectionState {
    READY,
    CONNECTING,
    CONNECTED,
    ERROR,
    CANCELLED
}

data class ProviderConnectionStatus(
    val state: ProviderConnectionState,
    val message: String
)

/**
 * Keeps connection state isolated per provider. This class has no Android or Compose
 * dependencies so its transitions can be tested as ordinary JVM unit tests.
 */
class ProviderConnectionManager(
    initialProvider: ProviderKind = ProviderKind.OPENAI
) {
    private val statuses = mutableMapOf<ProviderKind, ProviderConnectionStatus>()
    var selectedProvider: ProviderKind = initialProvider
        private set

    @Synchronized
    fun select(provider: ProviderKind): ProviderConnectionStatus {
        selectedProvider = provider
        return statusFor(provider)
    }

    @Synchronized
    fun update(
        provider: ProviderKind,
        state: ProviderConnectionState,
        message: String
    ): ProviderConnectionStatus {
        return ProviderConnectionStatus(state, message).also { statuses[provider] = it }
    }

    @Synchronized
    fun statusFor(provider: ProviderKind): ProviderConnectionStatus =
        statuses[provider] ?: ProviderConnectionStatus(
            ProviderConnectionState.READY,
            "برای این ارائه‌دهنده هنوز درخواستی ارسال نشده است."
        )

    @Synchronized
    fun snapshot(): Map<ProviderKind, ProviderConnectionStatus> = statuses.toMap()
}
