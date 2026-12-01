package io.github.notifytv.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import io.github.notifytv.R
import io.github.notifytv.model.NotificationIcon
import io.github.notifytv.model.TvNotification

/** The sample notification behind "Send test notification". */
fun buildTestNotification(context: Context, durationMs: Long): TvNotification = TvNotification(
    id = "notifytv-test",
    title = context.getString(R.string.test_title),
    message = context.getString(R.string.test_message),
    image = sampleImage(),
    icon = NotificationIcon.DOORBELL,
    durationMs = durationMs,
    source = context.getString(R.string.test_source),
)

/** A 16:9 gradient "camera snapshot" stand-in, drawn at runtime so no asset is needed. */
fun sampleImage(width: Int = 800, height: Int = 450): Bitmap {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val w = width.toFloat()
    val h = height.toFloat()
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    paint.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(0xFF1B2A41.toInt(), 0xFF324A5F.toInt(), 0xFF5C7C8A.toInt()), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, w, h, paint)
    paint.shader = null

    // Ground and a porch.
    paint.color = 0xFF263238.toInt()
    canvas.drawRect(0f, h * 0.78f, w, h, paint)
    paint.color = 0xFF37474F.toInt()
    canvas.drawRect(w * 0.12f, h * 0.2f, w * 0.88f, h * 0.78f, paint)

    // Door with a lit window and a visitor silhouette.
    paint.color = 0xFF455A64.toInt()
    canvas.drawRoundRect(RectF(w * 0.38f, h * 0.26f, w * 0.62f, h * 0.78f), 12f, 12f, paint)
    paint.color = 0xFFFFE082.toInt()
    canvas.drawRoundRect(RectF(w * 0.43f, h * 0.31f, w * 0.57f, h * 0.45f), 8f, 8f, paint)
    paint.color = 0xFF0F1A20.toInt()
    canvas.drawCircle(w * 0.5f, h * 0.52f, h * 0.075f, paint)
    canvas.drawRoundRect(RectF(w * 0.43f, h * 0.6f, w * 0.57f, h * 0.9f), 30f, 30f, paint)

    // Camera-style vignette.
    paint.shader = LinearGradient(0f, 0f, w, 0f, intArrayOf(0x66000000, 0x00000000, 0x66000000), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, w, h, paint)
    paint.shader = null
    paint.color = 0xFFEA4335.toInt()
    canvas.drawCircle(w * 0.06f, h * 0.08f, 8f, paint)
    return bitmap
}
