package io.github.notifytv.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.notifytv.service.NotifyService

class MainActivity : ComponentActivity() {

    private val viewModel: SettingsViewModel by viewModels { SettingsViewModel.Factory }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NotifyService.start(this)
        setContent {
            val state = viewModel.state.collectAsStateWithLifecycle().value
            val actions = SettingsActions(
                onCycleDuration = viewModel::cycleDuration,
                onCyclePosition = viewModel::cyclePosition,
                onCycleSize = viewModel::cycleSize,
                onSendTest = viewModel::sendTestNotification,
                onAllowPairingChange = viewModel::setAllowPairing,
                onRevoke = viewModel::revoke,
                onGrantOverlay = ::requestOverlayPermission,
            )
            NotifyTvTheme { SettingsScreen(state, actions) }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshOverlayPermission()
    }

    /** Opens the system permission screen; many Android TV builds lack it, so fall back to an ADB hint. */
    private fun requestOverlayPermission() {
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            viewModel.showAdbHint()
        } catch (_: SecurityException) {
            viewModel.showAdbHint()
        }
    }
}
