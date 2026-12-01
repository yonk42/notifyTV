package io.github.notifytv.data

import android.content.Context
import io.github.notifytv.model.AppSettings
import kotlinx.coroutines.flow.Flow

/** Persists [AppSettings] and the stable device identity with Preferences DataStore. */
class SettingsRepository(context: Context) {
    val settings: Flow<AppSettings> = TODO("backend agent")

    suspend fun current(): AppSettings = TODO("backend agent")

    suspend fun update(transform: (AppSettings) -> AppSettings): Unit = TODO("backend agent")

    /** Random UUID generated on first launch, used as unique_id by Home Assistant. */
    suspend fun deviceId(): String = TODO("backend agent")

    /** Human readable TV name (system device name, falling back to Build.MODEL). */
    fun deviceName(): String = TODO("backend agent")
}
