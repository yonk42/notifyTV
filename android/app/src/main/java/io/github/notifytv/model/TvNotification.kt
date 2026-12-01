package io.github.notifytv.model

import android.graphics.Bitmap

/** Where on screen notifications are stacked. Serialized names are the API values. */
enum class OverlayPosition(val apiName: String) {
    TOP_END("top_end"),
    TOP_START("top_start"),
    BOTTOM_END("bottom_end"),
    BOTTOM_START("bottom_start");

    companion object {
        fun fromApi(value: String?): OverlayPosition? = entries.firstOrNull { it.apiName == value?.lowercase() }
    }
}

/** Overall overlay size multiplier. */
enum class OverlaySize(val scale: Float) { SMALL(0.85f), MEDIUM(1.0f), LARGE(1.25f) }

/** Built-in icons a client can reference by name (see docs/API.md). */
enum class NotificationIcon(val apiName: String) {
    INFO("info"), SUCCESS("success"), WARNING("warning"), ERROR("error"),
    DOORBELL("doorbell"), CAMERA("camera"), HOME("home"), MESSAGE("message"),
    PHONE("phone"), CALENDAR("calendar"), WEATHER("weather"), LOCK("lock");

    companion object {
        fun fromApi(value: String?): NotificationIcon? = entries.firstOrNull { it.apiName == value?.lowercase() }
    }
}

/**
 * A fully parsed notification, ready to be rendered. Images are already decoded and
 * downsampled (max 1280px on the long edge) by the server layer.
 *
 * @param id client supplied tag or generated UUID. Showing a notification with the id of one that
 *   is currently visible replaces it in place (and restarts its timer).
 * @param durationMs how long it stays on screen. Already clamped to 1..300 s.
 * @param position null = use the user's default from settings.
 * @param accentColor ARGB color for the icon badge / progress bar; null = default accent.
 * @param source display name of the paired client that sent it (e.g. "Home Assistant").
 */
data class TvNotification(
    val id: String,
    val title: String?,
    val message: String?,
    val image: Bitmap? = null,
    val icon: NotificationIcon? = null,
    val iconBitmap: Bitmap? = null,
    val accentColor: Int? = null,
    val durationMs: Long,
    val position: OverlayPosition? = null,
    val source: String? = null,
)
