package io.github.notifytv.security

import io.github.notifytv.data.ClientRegistry
import io.github.notifytv.model.PairedClient
import io.github.notifytv.model.PairingPrompt
import io.github.notifytv.overlay.NotificationPresenter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

/** PIN based pairing and token authentication. See docs/API.md. */
class PairingManager(
    private val scope: CoroutineScope,
    private val presenter: NotificationPresenter,
    private val clients: ClientRegistry,
    private val isPairingAllowed: suspend () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
) {
    sealed interface StartResult {
        data class Started(val requestId: String, val expiresInSeconds: Int) : StartResult
        data object Disabled : StartResult
        data object RateLimited : StartResult
    }

    sealed interface ConfirmResult {
        data class Success(val token: String, val client: PairedClient) : ConfirmResult
        data class WrongPin(val attemptsLeft: Int) : ConfirmResult
        data object UnknownRequest : ConfirmResult
    }

    private class Pending(
        val requestId: String,
        val clientName: String,
        val pin: String,
        val expiresAt: Long,
    ) {
        var wrongAttempts = 0
        var expiryJob: Job? = null
    }

    private val mutex = Mutex()
    private var pending: Pending? = null
    private val recentStarts = ArrayDeque<Long>()
    private val lastTouched = HashMap<String, Long>()

    suspend fun start(clientName: String): StartResult = mutex.withLock {
        if (!isPairingAllowed()) return StartResult.Disabled
        val now = clock()
        while (recentStarts.isNotEmpty() && now - recentStarts.first() >= RATE_WINDOW_MS) recentStarts.removeFirst()
        if (recentStarts.size >= MAX_STARTS_PER_WINDOW) return StartResult.RateLimited
        recentStarts.addLast(now)

        pending?.let { drop(it, cancelExpiry = true) }
        val p = Pending(
            requestId = UUID.randomUUID().toString(),
            clientName = clientName,
            pin = "%06d".format(random.nextInt(1_000_000)),
            expiresAt = now + EXPIRY_MS,
        )
        pending = p
        p.expiryJob = scope.launch {
            delay(EXPIRY_MS)
            mutex.withLock { if (pending === p) drop(p, cancelExpiry = false) }
        }
        presenter.showPairingPrompt(PairingPrompt(p.requestId, p.clientName, p.pin, p.expiresAt))
        StartResult.Started(p.requestId, (EXPIRY_MS / 1000).toInt())
    }

    suspend fun confirm(requestId: String, pin: String): ConfirmResult = mutex.withLock {
        val p = pending
        if (p == null || p.requestId != requestId) return ConfirmResult.UnknownRequest
        if (clock() >= p.expiresAt) {
            drop(p, cancelExpiry = true)
            return ConfirmResult.UnknownRequest
        }
        if (!MessageDigest.isEqual(pin.toByteArray(), p.pin.toByteArray())) {
            p.wrongAttempts++
            val left = (MAX_WRONG_ATTEMPTS - p.wrongAttempts).coerceAtLeast(0)
            if (left == 0) drop(p, cancelExpiry = true)
            return ConfirmResult.WrongPin(left)
        }
        val token = newToken()
        val client = PairedClient(
            id = UUID.randomUUID().toString(),
            name = p.clientName,
            tokenHash = hashToken(token),
            createdAtMillis = clock(),
            lastSeenMillis = null,
        )
        clients.add(client)
        drop(p, cancelExpiry = true)
        ConfirmResult.Success(token, client)
    }

    /** Returns the client owning [token], or null if unknown/revoked. Touches lastSeen at most once per minute. */
    suspend fun authenticate(token: String): PairedClient? {
        val client = clients.findByTokenHash(hashToken(token)) ?: return null
        val now = clock()
        val shouldTouch = synchronized(lastTouched) {
            val last = lastTouched[client.id]
            (last == null || now - last >= TOUCH_INTERVAL_MS).also { if (it) lastTouched[client.id] = now }
        }
        if (shouldTouch) clients.touch(client.id)
        return client
    }

    private fun drop(p: Pending, cancelExpiry: Boolean) {
        if (pending === p) pending = null
        if (cancelExpiry) p.expiryJob?.cancel()
        presenter.hidePairingPrompt(p.requestId)
    }

    private fun newToken(): String {
        val bytes = ByteArray(32).also(random::nextBytes)
        return "ntv_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    companion object {
        const val EXPIRY_MS = 120_000L
        const val MAX_WRONG_ATTEMPTS = 5
        const val MAX_STARTS_PER_WINDOW = 5
        const val RATE_WINDOW_MS = 60_000L
        const val TOUCH_INTERVAL_MS = 60_000L

        fun hashToken(token: String): String =
            MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
