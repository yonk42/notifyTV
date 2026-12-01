package io.github.notifytv.data

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.notifytv.model.AppSettings
import io.github.notifytv.model.OverlayPosition
import io.github.notifytv.model.OverlaySize
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** Persists [AppSettings] and the stable device identity with Preferences DataStore. */
class SettingsRepository(context: Context) {
    private val appContext = context.applicationContext
    private val store get() = appContext.settingsDataStore

    @Volatile
    private var cachedDeviceId: String? = null

    val settings: Flow<AppSettings> = appContext.settingsDataStore.data.map { it.toSettings() }

    suspend fun current(): AppSettings = settings.first()

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        store.edit { prefs ->
            val new = transform(prefs.toSettings())
            prefs[DURATION] = new.defaultDurationSeconds
            prefs[POSITION] = new.position.name
            prefs[SIZE] = new.size.name
            prefs[ALLOW_PAIRING] = new.allowPairing
            prefs[PORT] = new.port
        }
    }

    /** Random UUID generated on first launch, used as unique_id by Home Assistant. */
    suspend fun deviceId(): String {
        cachedDeviceId?.let { return it }
        store.edit { if (it[DEVICE_ID] == null) it[DEVICE_ID] = UUID.randomUUID().toString() }
        return store.data.first()[DEVICE_ID]!!.also { cachedDeviceId = it }
    }

    /** Human readable TV name (system device name, falling back to Build.MODEL). */
    fun deviceName(): String {
        val name = runCatching { Settings.Global.getString(appContext.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()
        return name?.takeIf { it.isNotBlank() } ?: Build.MODEL
    }

    private fun Preferences.toSettings(): AppSettings {
        val d = AppSettings()
        return AppSettings(
            defaultDurationSeconds = (this[DURATION] ?: d.defaultDurationSeconds).coerceIn(1, 300),
            position = this[POSITION]?.let { n -> OverlayPosition.entries.firstOrNull { it.name == n } } ?: d.position,
            size = this[SIZE]?.let { n -> OverlaySize.entries.firstOrNull { it.name == n } } ?: d.size,
            allowPairing = this[ALLOW_PAIRING] ?: d.allowPairing,
            port = (this[PORT] ?: d.port).takeIf { it in 1024..65535 } ?: d.port,
        )
    }

    private companion object {
        val DURATION = intPreferencesKey("default_duration_seconds")
        val POSITION = stringPreferencesKey("position")
        val SIZE = stringPreferencesKey("size")
        val ALLOW_PAIRING = booleanPreferencesKey("allow_pairing")
        val PORT = intPreferencesKey("port")
        val DEVICE_ID = stringPreferencesKey("device_id")
    }
}
