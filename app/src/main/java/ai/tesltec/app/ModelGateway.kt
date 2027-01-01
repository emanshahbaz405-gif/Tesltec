package ai.tesltec.app

import ai.tesltec.core.model.ModelProvider
import ai.tesltec.core.model.ProviderConfig

/** Single application boundary for explicit local-versus-remote provider resolution. */
sealed class ModelSelection {
    object Local : ModelSelection()
    data class Remote(val config: ProviderConfig) : ModelSelection()
}

class ModelGateway(
    private val localProvider: () -> ModelProvider,
    private val remoteProvider: (ProviderConfig) -> ModelProvider
) {
    fun resolve(selection: ModelSelection): ModelProvider = when (selection) {
        ModelSelection.Local -> localProvider()
        is ModelSelection.Remote -> {
            require(selection.config.enabled) { "ارائه‌دهندهٔ انتخاب‌شده غیرفعال است." }
            remoteProvider(selection.config)
        }
    }
}
