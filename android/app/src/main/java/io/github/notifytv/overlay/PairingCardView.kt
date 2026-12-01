package io.github.notifytv.overlay

import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import io.github.notifytv.R
import io.github.notifytv.model.PairingPrompt

/** Prominent card showing the 6-digit pairing PIN with a live countdown. */
class PairingCardView(context: Context, scale: Float = 1f) : CardFrame(context, scale, CARD_WIDTH_DP) {

    private val badge = Badge(context, this)
    private val message = TextView(context)
    private val pin = TextView(context)
    private val expires = TextView(context)

    init {
        val title = TextView(context).apply {
            style(18f, context.getColor(R.color.card_title), "sans-serif-medium")
            setText(R.string.pairing_title)
        }
        message.style(15f, context.getColor(R.color.card_message))
        message.setLineSpacing(0f, 1.15f)
        pin.style(40f, context.getColor(R.color.card_title), "sans-serif-medium")
        pin.letterSpacing = 0.12f
        pin.gravity = Gravity.CENTER
        expires.style(12f, context.getColor(R.color.card_secondary), "sans-serif-medium")
        expires.gravity = Gravity.CENTER

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(badge)
            addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(14f) })
        }
        content.setPadding(dp(20f), dp(20f), dp(20f), dp(20f) + dp(3f))
        content.addView(header)
        content.addView(message, top(14f))
        content.addView(pin, top(14f))
        content.addView(expires, top(10f))
    }

    private fun top(dpValue: Float) =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(dpValue) }

    fun bind(prompt: PairingPrompt, nowMillis: Long = System.currentTimeMillis()) {
        badge.bind(accent, R.drawable.ic_notif_lock, null)
        message.text = context.getString(R.string.pairing_message, prompt.clientName)
        pin.text = prompt.pin.chunked(3).joinToString(" ")
        updateCountdown(prompt.expiresAtMillis, nowMillis)
    }

    /** Updates the "Expires in m:ss" line. */
    fun updateCountdown(expiresAtMillis: Long, nowMillis: Long = System.currentTimeMillis()) {
        val left = ((expiresAtMillis - nowMillis + 999) / 1000).coerceAtLeast(0)
        expires.text = context.getString(R.string.pairing_expires, left / 60, left % 60)
    }

    companion object {
        const val CARD_WIDTH_DP = 440f
    }
}
