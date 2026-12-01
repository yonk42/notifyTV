package io.github.notifytv.overlay

import android.content.Context
import io.github.notifytv.data.SettingsRepository
import io.github.notifytv.model.PairingPrompt
import io.github.notifytv.model.TvNotification

/** WindowManager-based overlay renderer. */
class OverlayPresenter(
    private val context: Context,
    private val settings: SettingsRepository,
) : NotificationPresenter {
    override fun canDraw(): Boolean = TODO("ui agent")
    override fun show(notification: TvNotification): Unit = TODO("ui agent")
    override fun dismiss(id: String): Unit = TODO("ui agent")
    override fun showPairingPrompt(prompt: PairingPrompt): Unit = TODO("ui agent")
    override fun hidePairingPrompt(requestId: String): Unit = TODO("ui agent")
}
