package io.github.notifytv

import android.content.Context
import io.github.notifytv.data.ClientStore
import io.github.notifytv.data.SettingsRepository
import io.github.notifytv.overlay.NotificationPresenter
import io.github.notifytv.overlay.OverlayPresenter

/**
 * Manual dependency container (no DI framework, to keep the app small).
 * Access via `(context.applicationContext as NotifyTvApp).container`.
 *
 * Backend agent adds: pairingManager (security/PairingManager), serverController (server/ServerController).
 */
class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext
    val settingsRepository by lazy { SettingsRepository(appContext) }
    val clientStore by lazy { ClientStore(appContext) }
    val presenter: NotificationPresenter by lazy { OverlayPresenter(appContext, settingsRepository) }
}
