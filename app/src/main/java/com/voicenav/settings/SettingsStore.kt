package com.voicenav.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore("voicenav")

enum class AppTheme { AUTO, LIGHT, DARK }
enum class Units(val label: String) { KMH("км/ч"), MPH("mph") }
enum class NavProfile(val label: String) { CITY("Город"), HIGHWAY("Трасса"), NIGHT("Ночь") }

data class Settings(
    val language: String = "ru",
    val voiceName: String = "",
    val speechRate: Float = 1.0f,
    val pitch: Float = 1.0f,
    val volume: Float = 1.0f,
    val warnDistance: Int = 300,
    val theme: AppTheme = AppTheme.AUTO,
    val hud: Boolean = false,
    val hudMirror: Boolean = true,
    val host: String = "",
    val port: Int = 30000,
    val units: Units = Units.KMH,
    val profile: NavProfile = NavProfile.CITY,
    val autoDiscover: Boolean = true
)

private inline fun <reified T : Enum<T>> Preferences.enumOr(key: Preferences.Key<String>, def: T): T =
    this[key]?.let { runCatching { enumValueOf<T>(it) }.getOrNull() } ?: def

class SettingsStore(context: Context) {
    private val dataStore = context.applicationContext.dataStore
    val settings: Flow<Settings> = dataStore.data.map { it.toSettings() }
    suspend fun save(s: Settings) = dataStore.edit { p ->
        p[LANG] = s.language
        p[VOICE] = s.voiceName.trim()
        p[RATE] = s.speechRate.coerceIn(0.5f, 2.0f)
        p[PITCH] = s.pitch.coerceIn(0.5f, 2.0f)
        p[VOLUME] = s.volume.coerceIn(0f, 1f)
        p[WARN] = s.warnDistance.takeIf { it in WARN_DISTANCES } ?: 300
        p[THEME] = s.theme.name
        p[HUD] = s.hud
        p[MIRROR] = s.hudMirror
        p[HOST] = s.host.trim()
        p[PORT] = s.port.coerceIn(1, 65535)
        p[UNITS] = s.units.name
        p[PROFILE] = s.profile.name
        p[AUTO] = s.autoDiscover
    }
    suspend fun update(transform: (Settings) -> Settings) = save(transform(settings.first()))
    suspend fun reset() = dataStore.edit { it.clear() }
    private fun Preferences.toSettings(): Settings {
        val d = Settings()
        val codes = LANGUAGES.map { it.first }
        return Settings(
            language = this[LANG]?.takeIf { it in codes } ?: d.language,
            voiceName = this[VOICE] ?: d.voiceName,
            speechRate = (this[RATE] ?: d.speechRate).coerceIn(0.5f, 2.0f),
            pitch = (this[PITCH] ?: d.pitch).coerceIn(0.5f, 2.0f),
            volume = (this[VOLUME] ?: d.volume).coerceIn(0f, 1f),
            warnDistance = (this[WARN] ?: d.warnDistance).takeIf { it in WARN_DISTANCES } ?: d.warnDistance,
            theme = enumOr(THEME, d.theme),
            hud = this[HUD] ?: d.hud,
            hudMirror = this[MIRROR] ?: d.hudMirror,
            host = this[HOST] ?: d.host,
            port = (this[PORT] ?: d.port).coerceIn(1, 65535),
            units = enumOr(UNITS, d.units),
            profile = enumOr(PROFILE, d.profile),
            autoDiscover = this[AUTO] ?: d.autoDiscover
        )
    }
    companion object {
        val WARN_DISTANCES = listOf(100, 300, 500)
        val LANGUAGES = listOf("ru" to "Русский", "en" to "English")
        private val LANG = stringPreferencesKey("language")
        private val VOICE = stringPreferencesKey("voice")
        private val RATE = floatPreferencesKey("rate")
        private val PITCH = floatPreferencesKey("pitch")
        private val VOLUME = floatPreferencesKey("volume")
        private val WARN = intPreferencesKey("warn")
        private val THEME = stringPreferencesKey("theme")
        private val HUD = booleanPreferencesKey("hud")
        private val MIRROR = booleanPreferencesKey("hud_mirror")
        private val HOST = stringPreferencesKey("host")
        private val PORT = intPreferencesKey("port")
        private val UNITS = stringPreferencesKey("units")
        private val PROFILE = stringPreferencesKey("profile")
        private val AUTO = booleanPreferencesKey("auto_discover")
    }
}
