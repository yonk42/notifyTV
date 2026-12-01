package io.github.notifytv.overlay

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import io.github.notifytv.R
import io.github.notifytv.model.NotificationIcon
import io.github.notifytv.model.TvNotification
import kotlin.math.min

/** The notification card shown in the overlay. Can be created and rendered without a WindowManager. */
class NotificationCardView(context: Context, scale: Float = 1f) : CardFrame(context, scale, CARD_WIDTH_DP) {

    private val image = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        visibility = GONE
    }
    private val badge = Badge(context, this)
    private val title = TextView(context)
    private val message = TextView(context)
    private val source = TextView(context)
    private val row = LinearLayout(context)

    init {
        title.style(18f, context.getColor(R.color.card_title), "sans-serif-medium")
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        message.style(15f, context.getColor(R.color.card_message))
        message.maxLines = 5
        message.ellipsize = TextUtils.TruncateAt.END
        message.setLineSpacing(0f, 1.15f)
        source.style(12f, context.getColor(R.color.card_secondary), "sans-serif-medium")
        source.maxLines = 1

        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(title)
            addView(message, margined(top = 4f))
            addView(source, margined(top = 8f))
        }
        row.apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16f), dp(16f), dp(16f), dp(16f) + dp(3f))
            addView(badge)
            addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(14f)
                gravity = Gravity.CENTER_VERTICAL
            })
        }
        content.addView(image, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(IMAGE_MAX_DP)))
        content.addView(row)
    }

    private fun margined(top: Float) =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(top) }

    /** Fills the card with [n]. Does not touch the progress bar. */
    fun bind(n: TvNotification) {
        n.accentColor?.let { setAccent(it) } ?: setAccent(context.getColor(R.color.card_accent))

        val bitmap = n.image
        if (bitmap != null) {
            val width = dp(CARD_WIDTH_DP)
            val natural = width.toFloat() * bitmap.height / bitmap.width.coerceAtLeast(1)
            image.layoutParams.height = min(natural, dp(IMAGE_MAX_DP).toFloat()).toInt().coerceAtLeast(dp(120f))
            image.setImageBitmap(bitmap)
            image.visibility = VISIBLE
        } else {
            image.setImageDrawable(null)
            image.visibility = GONE
        }

        title.setTextOrHide(n.title)
        message.setTextOrHide(n.message)
        val src = n.source
        source.setTextOrHide(src)
        val hasText = !n.title.isNullOrBlank() || !n.message.isNullOrBlank() || !src.isNullOrBlank()
        row.visibility = if (hasText) VISIBLE else GONE
        (source.layoutParams as LinearLayout.LayoutParams).topMargin =
            if (title.visibility == VISIBLE || message.visibility == VISIBLE) dp(8f) else 0
        (message.layoutParams as LinearLayout.LayoutParams).topMargin = if (title.visibility == VISIBLE) dp(4f) else 0

        badge.bind(accent, n.icon?.drawableRes, n.iconBitmap)
    }

    private fun TextView.setTextOrHide(value: String?) {
        text = value
        visibility = if (value.isNullOrBlank()) GONE else VISIBLE
    }

    companion object {
        const val CARD_WIDTH_DP = 400f
        const val IMAGE_MAX_DP = 225f
    }
}

@get:DrawableRes
val NotificationIcon.drawableRes: Int
    get() = when (this) {
        NotificationIcon.INFO -> R.drawable.ic_notif_info
        NotificationIcon.SUCCESS -> R.drawable.ic_notif_success
        NotificationIcon.WARNING -> R.drawable.ic_notif_warning
        NotificationIcon.ERROR -> R.drawable.ic_notif_error
        NotificationIcon.DOORBELL -> R.drawable.ic_notif_doorbell
        NotificationIcon.CAMERA -> R.drawable.ic_notif_camera
        NotificationIcon.HOME -> R.drawable.ic_notif_home
        NotificationIcon.MESSAGE -> R.drawable.ic_notif_message
        NotificationIcon.PHONE -> R.drawable.ic_notif_phone
        NotificationIcon.CALENDAR -> R.drawable.ic_notif_calendar
        NotificationIcon.WEATHER -> R.drawable.ic_notif_weather
        NotificationIcon.LOCK -> R.drawable.ic_notif_lock
    }
