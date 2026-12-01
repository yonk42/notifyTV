package io.github.notifytv

import android.content.Context
import io.github.notifytv.data.ClientStore
import io.github.notifytv.data.SettingsRepository
import io.github.notifytv.overlay.NotificationPresenter
import io.github.notifytv.overlay.OverlayPresenter
import io.github.notifytv.security.PairingManager
import io.github.notifytv.server.ServerController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Manual dependency container (no DI framework, to keep the app small).
 * Access via `(context.applicationContext as NotifyTvApp).container`.
 */
class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext
    val settingsRepository by lazy { SettingsRepository(appContext) }
    val clientStore by lazy { ClientStore(appContext) }
    val presenter: NotificationPresenter by lazy { OverlayPresenter(appContext, settingsRepository) }

    // BACKEND-OWNED below this line (pairing manager, server controller wiring).
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val pairingManager: PairingManager by lazy {
        PairingManager(
            scope = appScope,
            presenter = presenter,
            clients = clientStore,
            isPairingAllowed = { settingsRepository.current().allowPairing },
        )
    }

    val serverController: ServerController by lazy {
        ServerController(appContext, settingsRepository, pairingManager, presenter)
    }
}
