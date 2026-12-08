package io.github.notifytv.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.core.graphics.ColorUtils
import io.github.notifytv.R
import kotlin.math.roundToInt

/**
 * Base for overlay cards: a rounded dark surface with elevation, a vertical [content] column and a
 * thin progress bar along the bottom edge. All dimensions are dp multiplied by [scale].
 * The card is [maxWidthDp] wide unless [minWidthPx] is set lower, in which case it shrinks to fit
 * its content (but never below [minWidthPx]).
 * Subclasses are plain Views so they can be rendered without a WindowManager (screenshot tests).
 */
abstract class CardFrame(context: Context, protected val scale: Float, maxWidthDp: Float) : FrameLayout(context) {

    protected val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val bar = View(context)

    @ColorInt
    protected var accent: Int = 0
        private set

    init {
        background = GradientDrawable().apply {
            setColor(context.getColor(R.color.card_surface))
            cornerRadius = dpF(16f)
        }
        clipToOutline = true
        elevation = dpF(8f)
        layoutParams = ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, dp(3f), Gravity.BOTTOM))
        bar.pivotX = 0f
        bar.visibility = GONE
        setAccent(context.getColor(R.color.card_accent))
    }

    protected val maxWidthPx = dp(maxWidthDp)

    /** Narrowest the card may shrink to; equal to [maxWidthPx] means a fixed width. */
    protected var minWidthPx = maxWidthPx

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        var width = maxWidthPx
        if (minWidthPx < maxWidthPx) {
            // Measure only the content: the progress bar would otherwise claim the full width.
            content.measure(MeasureSpec.makeMeasureSpec(maxWidthPx, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED)
            width = content.measuredWidth.coerceIn(minWidthPx, maxWidthPx)
        }
        super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec)
    }

    protected open fun setAccent(@ColorInt color: Int) {
        accent = color
        bar.setBackgroundColor(color)
    }

    /** Sets the bar to [fraction] (1 = full, 0 = empty) without animating. */
    fun setProgress(fraction: Float) {
        stopProgress()
        bar.visibility = VISIBLE
        bar.scaleX = fraction.coerceIn(0f, 1f)
    }

    private var progressStart = 0L
    private var progressDuration = 0L
    private var progressFrom = 1f

    // Driven by the uptime clock rather than an Animator: animators follow the system's
    // "Animator duration scale" (often 0.5x on TVs), which made the bar empty before the card
    // actually expired. The expiry timer (Handler.postDelayed) uses the same clock.
    private val progressFrame = object : Runnable {
        override fun run() {
            val elapsed = SystemClock.uptimeMillis() - progressStart
            val left = (1f - elapsed.toFloat() / progressDuration).coerceAtLeast(0f)
            bar.scaleX = progressFrom * left
            if (left > 0f) bar.postOnAnimation(this)
        }
    }

    /** Drains the progress bar linearly from [fromFraction] to empty over [durationMs]. */
    fun startProgress(durationMs: Long, fromFraction: Float = 1f) {
        setProgress(fromFraction)
        progressFrom = fromFraction.coerceIn(0f, 1f)
        progressDuration = durationMs.coerceAtLeast(1)
        progressStart = SystemClock.uptimeMillis()
        bar.postOnAnimation(progressFrame)
    }

    fun stopProgress() {
        bar.removeCallbacks(progressFrame)
    }

    // --- helpers shared by subclasses ---

    internal fun dpF(v: Float): Float = v * scale * resources.displayMetrics.density

    internal fun dp(v: Float): Int = dpF(v).roundToInt()

    protected fun TextView.style(sp: Float, @ColorInt color: Int, font: String = "sans-serif") {
        setTextSize(TypedValue.COMPLEX_UNIT_PX, dpF(sp) * resources.configuration.fontScale)
        setTextColor(color)
        typeface = Typeface.create(font, Typeface.NORMAL)
        includeFontPadding = false
    }

    /** Circular accent badge holding a white (or dark, on light accents) glyph. */
    protected class Badge(context: Context, private val card: CardFrame, sizeDp: Float = 40f) : FrameLayout(context) {
        private val glyph = ImageView(context)
        private val glyphPx = card.dp(sizeDp * 0.6f)

        init {
            val size = card.dp(sizeDp)
            layoutParams = LinearLayout.LayoutParams(size, size)
            addView(glyph, LayoutParams(glyphPx, glyphPx, Gravity.CENTER))
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }

        fun bind(@ColorInt accent: Int, @DrawableRes icon: Int?, bitmap: android.graphics.Bitmap?) {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(accent)
            }
            if (bitmap != null) {
                glyph.clearColorFilter()
                glyph.scaleType = ImageView.ScaleType.CENTER_CROP
                glyph.setImageBitmap(bitmap)
                (glyph.layoutParams as LayoutParams).apply { width = LayoutParams.MATCH_PARENT; height = LayoutParams.MATCH_PARENT }
            } else {
                glyph.scaleType = ImageView.ScaleType.FIT_CENTER
                glyph.setImageResource(icon ?: R.drawable.ic_notif_default)
                val onAccent = if (ColorUtils.calculateLuminance(accent) > 0.4) {
                    context.getColor(R.color.card_icon_dark)
                } else {
                    Color.WHITE
                }
                glyph.setColorFilter(onAccent)
                (glyph.layoutParams as LayoutParams).apply { width = glyphPx; height = glyphPx }
            }
            glyph.requestLayout()
        }
    }
}
