package io.github.notifytv.ui

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import io.github.notifytv.AppContainer
import io.github.notifytv.NotifyTvApp
import io.github.notifytv.model.AppSettings
import io.github.notifytv.model.OverlayPosition
import io.github.notifytv.model.OverlaySize
import io.github.notifytv.model.PairedClient
import io.github.notifytv.model.ServerStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Everything the settings screen renders. */
data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val clients: List<PairedClient> = emptyList(),
    val server: ServerStatus = ServerStatus(),
    val deviceName: String = "",
    val overlayGranted: Boolean = false,
    /** Set when the system overlay-permission screen is unavailable (common on Android TV). */
    val showAdbHint: Boolean = false,
)

class SettingsViewModel(private val container: AppContainer) : ViewModel() {

    private val overlayGranted = MutableStateFlow(container.presenter.canDraw())
    private val adbHint = MutableStateFlow(false)
    private val deviceName = container.settingsRepository.deviceName()

    val state: StateFlow<SettingsUiState> = combine(
        container.settingsRepository.settings,
        container.clientStore.clients,
        container.serverController.status,
        overlayGranted,
        adbHint,
    ) { settings, clients, server, granted, hint ->
        SettingsUiState(settings, clients, server, deviceName, granted, hint && !granted)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState(deviceName = deviceName))

    /** Call from onResume: the user may have granted the permission in system settings. */
    fun refreshOverlayPermission() {
        overlayGranted.value = container.presenter.canDraw()
    }

    fun showAdbHint() = adbHint.update { true }

    fun cycleDuration() = updateSettings {
        val choices = AppSettings.DURATION_CHOICES
        val next = choices.getOrElse((choices.indexOf(it.defaultDurationSeconds) + 1) % choices.size) { choices.first() }
        it.copy(defaultDurationSeconds = next)
    }

    fun cyclePosition() = updateSettings { it.copy(position = it.position.next()) }

    fun cycleSize() = updateSettings { it.copy(size = it.size.next()) }

    fun setAllowPairing(allow: Boolean) = updateSettings { it.copy(allowPairing = allow) }

    fun revoke(clientId: String) {
        viewModelScope.launch { container.clientStore.revoke(clientId) }
    }

    /** Shows a sample notification (with image and icon) so the user can preview the display settings. */
    fun sendTestNotification() {
        viewModelScope.launch {
            val durationMs = state.value.settings.defaultDurationSeconds * 1000L
            val notification = withContext(Dispatchers.Default) { buildTestNotification(container.appContext, durationMs) }
            container.presenter.show(notification)
        }
    }

    private fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { container.settingsRepository.update(transform) }
    }

    private fun OverlayPosition.next() = OverlayPosition.entries[(ordinal + 1) % OverlayPosition.entries.size]

    private fun OverlaySize.next() = OverlaySize.entries[(ordinal + 1) % OverlaySize.entries.size]

    companion object {
        val Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                val app = extras[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as Application
                return SettingsViewModel((app as NotifyTvApp).container) as T
            }
        }
    }
}
