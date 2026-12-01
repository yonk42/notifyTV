package io.github.notifytv.model

/** User preferences, persisted by [io.github.notifytv.data.SettingsRepository]. */
data class AppSettings(
    val defaultDurationSeconds: Int = 8,
    val position: OverlayPosition = OverlayPosition.TOP_END,
    val size: OverlaySize = OverlaySize.MEDIUM,
    val allowPairing: Boolean = true,
    val port: Int = DEFAULT_PORT,
) {
    companion object {
        const val DEFAULT_PORT = 7979
        val DURATION_CHOICES = listOf(5, 8, 10, 15, 20, 30, 60)
    }
}

/** A client that completed pairing. The raw token is never stored, only its SHA-256 hash. */
data class PairedClient(
    val id: String,
    val name: String,
    val tokenHash: String,
    val createdAtMillis: Long,
    val lastSeenMillis: Long?,
)

/** Live state of the HTTP server, shown in the settings UI. */
data class ServerStatus(
    val running: Boolean = false,
    val port: Int = AppSettings.DEFAULT_PORT,
    val addresses: List<String> = emptyList(),
    val error: String? = null,
)

/** A pairing request awaiting PIN confirmation; shown on screen as an overlay card. */
data class PairingPrompt(
    val requestId: String,
    val clientName: String,
    val pin: String,
    val expiresAtMillis: Long,
)
