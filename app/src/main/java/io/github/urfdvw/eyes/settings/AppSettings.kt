package io.github.urfdvw.eyes.settings

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.urfdvw.eyes.core.DetectionConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

data class AppSettings(
    val useFrontCamera: Boolean = true,
    val warnSeconds: Int = 5,
    val alarmSeconds: Int = 20,
    val headDownDegrees: Int = 25,
    val keepScreenOn: Boolean = true,
) {
    fun toDetectionConfig() = DetectionConfig(
        warnAfterMs = warnSeconds * 1_000L,
        alarmAfterMs = alarmSeconds * 1_000L,
        headDownDegrees = headDownDegrees.toFloat(),
    )
}

private val Context.dataStore by preferencesDataStore(name = "settings")

class SettingsRepository(context: Context) {

    private val store = context.applicationContext.dataStore

    val settings: Flow<AppSettings> = store.data
        .map { prefs -> prefs.toSettings() }
        .distinctUntilChanged()

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        store.edit { prefs ->
            val next = transform(prefs.toSettings())
            prefs[FRONT] = next.useFrontCamera
            prefs[WARN] = next.warnSeconds
            prefs[ALARM] = next.alarmSeconds
            prefs[HEAD_DOWN] = next.headDownDegrees
            prefs[KEEP_SCREEN_ON] = next.keepScreenOn
        }
    }

    private fun Preferences.toSettings(): AppSettings {
        val defaults = AppSettings()
        return AppSettings(
            useFrontCamera = this[FRONT] ?: defaults.useFrontCamera,
            warnSeconds = this[WARN] ?: defaults.warnSeconds,
            alarmSeconds = this[ALARM] ?: defaults.alarmSeconds,
            headDownDegrees = this[HEAD_DOWN] ?: defaults.headDownDegrees,
            keepScreenOn = this[KEEP_SCREEN_ON] ?: defaults.keepScreenOn,
        )
    }

    private companion object {
        val FRONT = booleanPreferencesKey("use_front_camera")
        val WARN = intPreferencesKey("warn_seconds")
        val ALARM = intPreferencesKey("alarm_seconds")
        val HEAD_DOWN = intPreferencesKey("head_down_degrees")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
    }
}
