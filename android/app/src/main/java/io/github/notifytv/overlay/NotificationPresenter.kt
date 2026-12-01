package io.github.notifytv.overlay

import io.github.notifytv.model.PairingPrompt
import io.github.notifytv.model.TvNotification

/**
 * Renders things on top of whatever is playing. Implemented by [OverlayPresenter].
 * All methods are safe to call from any thread.
 */
interface NotificationPresenter {
    /** True if the app may draw over other apps (SYSTEM_ALERT_WINDOW granted). */
    fun canDraw(): Boolean

    /** Show (or replace, if [TvNotification.id] is already visible) a notification. */
    fun show(notification: TvNotification)

    /** Remove a visible notification early. No-op if not visible. */
    fun dismiss(id: String)

    /** Show a pairing PIN card until [hidePairingPrompt] is called or it expires. */
    fun showPairingPrompt(prompt: PairingPrompt)

    fun hidePairingPrompt(requestId: String)
}
