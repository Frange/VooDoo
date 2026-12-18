package app.voodoo.android

import android.content.Context
import app.voodoo.model.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class SettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("voodoo_settings", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val state = MutableStateFlow(load())
    val flow: StateFlow<AppSettings> = state.asStateFlow()

    private fun load(): AppSettings = runCatching {
        json.decodeFromString<AppSettings>(prefs.getString("settings", null) ?: return@runCatching AppSettings())
    }.getOrDefault(AppSettings())

    fun update(transform: (AppSettings) -> AppSettings) {
        val new = state.updateAndGet(transform)
        prefs.edit().putString("settings", json.encodeToString(new)).apply()
    }
}
