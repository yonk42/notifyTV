package io.github.notifytv

import android.graphics.Bitmap
import io.github.notifytv.data.ClientRegistry
import io.github.notifytv.model.PairedClient
import io.github.notifytv.model.PairingPrompt
import io.github.notifytv.model.TvNotification
import io.github.notifytv.overlay.NotificationPresenter

class FakeRegistry : ClientRegistry {
    val clients = mutableListOf<PairedClient>()
    val touches = mutableListOf<String>()

    override suspend fun add(client: PairedClient) {
        clients += client
    }

    override suspend fun findByTokenHash(tokenHash: String) = clients.firstOrNull { it.tokenHash == tokenHash }

    override suspend fun touch(clientId: String) {
        touches += clientId
    }

    fun revokeAll() = clients.clear()
}

class FakePresenter : NotificationPresenter {
    var canDraw = true
    val shown = mutableListOf<TvNotification>()
    val dismissed = mutableListOf<String>()
    val prompts = mutableListOf<PairingPrompt>()
    val hiddenPrompts = mutableListOf<String>()

    override fun canDraw() = canDraw
    override fun show(notification: TvNotification) {
        shown += notification
    }

    override fun dismiss(id: String) {
        dismissed += id
    }

    override fun showPairingPrompt(prompt: PairingPrompt) {
        prompts += prompt
    }

    override fun hidePairingPrompt(requestId: String) {
        hiddenPrompts += requestId
    }
}

/** Android's Bitmap cannot be built in plain JVM tests; allocate an empty shell instead. */
fun fakeBitmap(): Bitmap {
    val field = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }
    val unsafe = field.get(null) as sun.misc.Unsafe
    return unsafe.allocateInstance(Bitmap::class.java) as Bitmap
}
