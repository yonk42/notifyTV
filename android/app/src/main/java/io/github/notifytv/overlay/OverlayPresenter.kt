package io.github.notifytv.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.animation.LayoutTransition
import android.widget.LinearLayout
import io.github.notifytv.data.SettingsRepository
import io.github.notifytv.model.AppSettings
import io.github.notifytv.model.OverlayPosition
import io.github.notifytv.model.PairingPrompt
import io.github.notifytv.model.TvNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * WindowManager-based overlay renderer. Up to [MAX_CARDS] notification cards are stacked in one
 * window per screen corner (newest nearest the anchored edge); the pairing PIN card has its own
 * window at the top center. Every public method may be called from any thread.
 */
class OverlayPresenter(
    private val context: Context,
    private val settings: SettingsRepository,
) : NotificationPresenter {

    private val appContext = context.applicationContext
    private val windowManager = appContext.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var current = AppSettings()

    // Main-thread only state below.
    private val windows = HashMap<Any, StackWindow>()
    private val entries = ArrayList<Entry>() // oldest first
    private var pairing: PairingEntry? = null

    init {
        scope.launch {
            settings.settings.catch { Log.w(TAG, "Could not read settings", it) }.collect { current = it }
        }
    }

    override fun canDraw(): Boolean = Settings.canDrawOverlays(appContext)

    override fun show(notification: TvNotification) = onMain {
        if (!canDraw()) {
            Log.w(TAG, "Overlay permission missing, dropping notification ${notification.id}")
            return@onMain
        }
        showCard(notification)
    }

    override fun dismiss(id: String) = onMain {
        entries.firstOrNull { it.id == id }?.let { removeEntry(it, animate = true) }
    }

    override fun showPairingPrompt(prompt: PairingPrompt) = onMain {
        if (!canDraw()) {
            Log.w(TAG, "Overlay permission missing, cannot show pairing PIN")
            return@onMain
        }
        showPairing(prompt)
    }

    override fun hidePairingPrompt(requestId: String) = onMain {
        pairing?.takeIf { it.requestId == requestId }?.let { removePairing(it, animate = true) }
    }

    // --- notifications ---

    private fun showCard(n: TvNotification) {
        val position = n.position ?: current.position
        val scale = current.size.scale
        val existing = entries.firstOrNull { it.id == n.id }
        if (existing != null && existing.position == position && existing.scale == scale) {
            existing.card.bind(n)
            existing.restartTimer(n.durationMs)
            return
        }
        existing?.let { removeEntry(it, animate = false) }
        while (entries.size >= MAX_CARDS) removeEntry(entries.first(), animate = true)

        val card = NotificationCardView(appContext, scale).apply { bind(n) }
        val window = windows.getOrPut(position) { StackWindow(position.gravity, scale, onEmpty = { windows.remove(position) }) }
        val entry = Entry(n.id, position, scale, card, window, window.slotFor(card))
        if (!window.add(entry.slot)) return
        entries += entry
        entry.restartTimer(n.durationMs)
    }

    private fun removeEntry(entry: Entry, animate: Boolean) {
        entry.cancelTimer()
        entries.remove(entry)
        entry.window.removeSlot(entry.slot, animate)
    }

    private inner class Entry(
        val id: String,
        val position: OverlayPosition,
        val scale: Float,
        val card: NotificationCardView,
        val window: StackWindow,
        val slot: View,
    ) {
        private val expire = Runnable { if (entries.contains(this)) removeEntry(this, animate = true) }

        fun restartTimer(durationMs: Long) {
            handler.removeCallbacks(expire)
            card.startProgress(durationMs)
            handler.postDelayed(expire, durationMs)
        }

        fun cancelTimer() {
            handler.removeCallbacks(expire)
            card.stopProgress()
        }
    }

    // --- pairing ---

    private fun showPairing(prompt: PairingPrompt) {
        val scale = current.size.scale.coerceAtLeast(1f)
        pairing?.let {
            if (it.requestId == prompt.requestId) return
            removePairing(it, animate = false)
        }
        val card = PairingCardView(appContext, scale).apply { bind(prompt) }
        val window = windows.getOrPut(PAIRING_KEY) {
            StackWindow(Gravity.TOP or Gravity.CENTER_HORIZONTAL, scale, onEmpty = { windows.remove(PAIRING_KEY) })
        }
        val entry = PairingEntry(prompt, card, window.slotFor(card))
        if (!window.add(entry.slot)) return
        pairing = entry
        card.startProgress((prompt.expiresAtMillis - System.currentTimeMillis()).coerceAtLeast(1))
        handler.postDelayed(entry.tick, 1000)
    }

    private fun removePairing(entry: PairingEntry, animate: Boolean) {
        handler.removeCallbacks(entry.tick)
        entry.card.stopProgress()
        if (pairing === entry) pairing = null
        windows[PAIRING_KEY]?.removeSlot(entry.slot, animate)
    }

    private inner class PairingEntry(val prompt: PairingPrompt, val card: PairingCardView, val slot: View) {
        val requestId get() = prompt.requestId
        val tick: Runnable = object : Runnable {
            override fun run() {
                if (System.currentTimeMillis() >= prompt.expiresAtMillis) {
                    removePairing(this@PairingEntry, animate = true)
                } else {
                    card.updateCountdown(prompt.expiresAtMillis)
                    handler.postDelayed(this, 1000)
                }
            }
        }
    }

    // --- window handling ---

    /** One overlay window holding a vertical stack of cards, anchored at [gravity]. */
    private inner class StackWindow(val gravity: Int, scale: Float, private val onEmpty: () -> Unit) {
        private val density = appContext.resources.displayMetrics.density
        private val slack = (SHADOW_SLACK_DP * scale * density).roundToInt()
        private val topAnchored = gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.TOP
        private val hAlign = gravity and Gravity.HORIZONTAL_GRAVITY_MASK
        private val enterDx = when (hAlign) {
            Gravity.END -> 1f
            Gravity.START -> -1f
            else -> 0f
        } * SLIDE_DP * density
        private val enterDy = if (hAlign == Gravity.CENTER_HORIZONTAL) -SLIDE_DP * density / 2 else 0f
        private var attached = false

        private val container = LinearLayout(appContext).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            val h = (SAFE_H_DP * density).roundToInt() - slack
            val v = (SAFE_V_DP * density).roundToInt() - slack
            setPadding(h, v, h, v)
            // Only animate siblings sliding into place; enter/exit are animated per card.
            layoutTransition = LayoutTransition().apply {
                disableTransitionType(LayoutTransition.APPEARING)
                disableTransitionType(LayoutTransition.DISAPPEARING)
                setDuration(200)
            }
        }

        private val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // No FLAG_NOT_TOUCHABLE: since Android 12 the system caps untrusted pass-through
            // overlays at 80% opacity, which made cards see-through. TVs have no touch input and
            // the window only wraps the cards, so NOT_TOUCH_MODAL (outside touches pass) suffices.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).also {
            it.gravity = gravity
            it.title = "NotifyTV"
        }

        /** Wraps [card] in a transparent slot that leaves room for its shadow. */
        fun slotFor(card: View): View = FrameLayout(appContext).apply {
            clipChildren = false
            clipToPadding = false
            setPadding(slack, slack / 2, slack, slack / 2)
            addView(card)
        }

        fun add(slot: View): Boolean {
            slot.alpha = 0f
            slot.translationX = enterDx
            slot.translationY = enterDy
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { gravity = hAlign or Gravity.TOP }
            container.addView(slot, if (topAnchored) 0 else container.childCount, lp)
            if (!attached) {
                try {
                    windowManager.addView(container, params)
                    attached = true
                } catch (e: Exception) { // BadTokenException / SecurityException when permission was revoked
                    Log.w(TAG, "Could not add overlay window", e)
                    container.removeView(slot)
                    onEmpty()
                    return false
                }
            }
            slot.animate().alpha(1f).translationX(0f).translationY(0f).setDuration(ENTER_MS)
                .setInterpolator(ENTER_INTERPOLATOR).start()
            return true
        }

        fun removeSlot(slot: View, animate: Boolean) {
            if (slot.parent !== container) return
            if (!animate) {
                slot.animate().cancel()
                detachSlot(slot)
                return
            }
            slot.animate().alpha(0f).translationX(enterDx).translationY(enterDy).setDuration(EXIT_MS)
                .setInterpolator(EXIT_INTERPOLATOR).withEndAction { detachSlot(slot) }.start()
        }

        private fun detachSlot(slot: View) {
            container.removeView(slot)
            if (container.childCount == 0 && attached) {
                attached = false
                try {
                    windowManager.removeViewImmediate(container)
                } catch (e: IllegalArgumentException) {
                    Log.w(TAG, "Overlay window already gone", e)
                }
                onEmpty()
            }
        }
    }

    private inline fun onMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() === Looper.getMainLooper()) block() else handler.post { block() }
    }

    private val OverlayPosition.gravity: Int
        get() = when (this) {
            OverlayPosition.TOP_END -> Gravity.TOP or Gravity.END
            OverlayPosition.TOP_START -> Gravity.TOP or Gravity.START
            OverlayPosition.BOTTOM_END -> Gravity.BOTTOM or Gravity.END
            OverlayPosition.BOTTOM_START -> Gravity.BOTTOM or Gravity.START
        }

    private companion object {
        const val TAG = "NotifyTV.Overlay"
        const val MAX_CARDS = 3
        const val ENTER_MS = 250L
        const val EXIT_MS = 200L
        const val SLIDE_DP = 64f
        const val SAFE_H_DP = 48f
        const val SAFE_V_DP = 28f
        const val SHADOW_SLACK_DP = 12f
        val PAIRING_KEY = Any()
        val ENTER_INTERPOLATOR = PathInterpolator(0f, 0f, 0.2f, 1f) // decelerate
        val EXIT_INTERPOLATOR = PathInterpolator(0.4f, 0f, 1f, 1f)
    }
}
