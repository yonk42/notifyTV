package io.github.notifytv

import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.notifytv.model.AppSettings
import io.github.notifytv.model.NotificationIcon
import io.github.notifytv.model.OverlayPosition
import io.github.notifytv.model.OverlaySize
import io.github.notifytv.model.PairedClient
import io.github.notifytv.model.PairingPrompt
import io.github.notifytv.model.ServerStatus
import io.github.notifytv.model.TvNotification
import io.github.notifytv.overlay.NotificationCardView
import io.github.notifytv.overlay.PairingCardView
import io.github.notifytv.ui.NotifyTvTheme
import io.github.notifytv.ui.SettingsActions
import io.github.notifytv.ui.SettingsScreen
import io.github.notifytv.ui.SettingsUiState
import io.github.notifytv.ui.sampleImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders the overlay cards and the settings screen to PNGs under src/test/screenshots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w960dp-h540dp-land-tvdpi")
class ScreenshotTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun notification(
        id: String = "n",
        title: String? = "Washing machine",
        message: String? = "The laundry is done. Don't forget to take it out before it wrinkles.",
        icon: NotificationIcon? = NotificationIcon.SUCCESS,
        withImage: Boolean = false,
        accent: Int? = null,
    ) = TvNotification(
        id = id,
        title = title,
        message = message,
        image = if (withImage) sampleImage() else null,
        icon = icon,
        accentColor = accent,
        durationMs = 8_000,
        source = "Home Assistant",
    )

    /** Draws [content] over a fake video frame, top end, inside the TV safe area. */
    private fun render(name: String, alignment: Alignment = Alignment.TopEnd, content: @Composable () -> Unit) {
        rule.setContent {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.linearGradient(listOf(Color(0xFF3D5A80), Color(0xFF98C1D9), Color(0xFFEE6C4D)))),
            ) {
                Box(Modifier.align(alignment).padding(horizontal = 36.dp, vertical = 16.dp)) { content() }
            }
        }
        rule.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    private fun card(view: View) = @Composable { AndroidView({ view }, Modifier.wrapContentSize()) }

    @Test
    fun notificationCard() {
        val view = NotificationCardView(rule.activity).apply {
            bind(notification())
            setProgress(0.6f)
        }
        render("notification_card", content = card(view))
    }

    @Test
    fun notificationCardWithImage() {
        val view = NotificationCardView(rule.activity).apply {
            bind(notification(title = "Front door", message = "Someone is at the door.", icon = NotificationIcon.DOORBELL, withImage = true))
            setProgress(0.75f)
        }
        render("notification_card_image", content = card(view))
    }

    @Test
    fun notificationStack() {
        val c = rule.activity
        val views = listOf(
            NotificationCardView(c).apply {
                bind(notification(title = "Smoke detected", message = "Kitchen smoke alarm triggered.", icon = NotificationIcon.WARNING, accent = 0xFFF28B82.toInt()))
                setProgress(0.9f)
            },
            NotificationCardView(c).apply {
                bind(notification(title = "New message", message = "Dinner at 7? I'll bring dessert and a very long text that needs to be cut off after a few lines because it simply never ends.", icon = NotificationIcon.MESSAGE))
                setProgress(0.5f)
            },
            NotificationCardView(c).apply {
                bind(notification(title = null, message = "Garage door was left open", icon = null))
                setProgress(0.2f)
            },
        )
        render("notification_stack") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { views.forEach { card(it)() } }
        }
    }

    @Test
    fun notificationCardLarge() {
        val view = NotificationCardView(rule.activity, OverlaySize.LARGE.scale).apply {
            bind(notification(title = "Front door", message = "Large size preview.", icon = NotificationIcon.CAMERA, withImage = true))
            setProgress(0.4f)
        }
        render("notification_card_large", content = card(view))
    }

    @Test
    fun pairingCard() {
        val now = System.currentTimeMillis()
        val view = PairingCardView(rule.activity).apply {
            bind(PairingPrompt("r1", "Home Assistant", "123456", now + 114_000), now)
            setProgress(0.95f)
        }
        render("pairing_card", Alignment.TopCenter, card(view))
    }

    @Test
    fun settingsScreen() {
        val state = SettingsUiState(
            settings = AppSettings(defaultDurationSeconds = 10, position = OverlayPosition.TOP_END, size = OverlaySize.MEDIUM),
            clients = listOf(
                PairedClient("1", "Home Assistant", "h1", 1_760_000_000_000, 1_790_000_000_000),
                PairedClient("2", "Pixel 9 (Automation)", "h2", 1_770_000_000_000, null),
            ),
            server = ServerStatus(running = true, addresses = listOf("192.168.1.42", "10.0.0.17"), port = 7979),
            deviceName = "Philips OLED",
            overlayGranted = true,
        )
        rule.setContent { NotifyTvTheme { SettingsScreen(state, SettingsActions()) } }
        rule.onRoot().captureRoboImage("src/test/screenshots/settings.png")
    }

    @Test
    fun settingsScreenPermissionMissing() {
        val state = SettingsUiState(
            server = ServerStatus(running = true, addresses = listOf("192.168.1.42"), port = 7979),
            deviceName = "Philips OLED",
            overlayGranted = false,
            showAdbHint = true,
        )
        rule.setContent { NotifyTvTheme { SettingsScreen(state, SettingsActions()) } }
        rule.onRoot().captureRoboImage("src/test/screenshots/settings_permission_missing.png")
    }
}
