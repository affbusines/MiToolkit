package dev.mitoolkit.app.data.local.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.mitoolkit.app.AppMode
import dev.mitoolkit.app.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "mitoolkit_prefs")

@Singleton
class AppPreferences @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private val KEY_THEME_MODE       = stringPreferencesKey("theme_mode")
        private val KEY_APP_MODE         = stringPreferencesKey("app_mode")
        private val KEY_MONET            = booleanPreferencesKey("monet_enabled")
        private val KEY_DISCLAIMER_DONE  = booleanPreferencesKey("disclaimer_accepted")
    }

    val themeMode: Flow<ThemeMode> = context.dataStore.data.map { prefs ->
        runCatching { ThemeMode.valueOf(prefs[KEY_THEME_MODE] ?: ThemeMode.SYSTEM.name) }
            .getOrDefault(ThemeMode.SYSTEM)
    }

    val appMode: Flow<AppMode> = context.dataStore.data.map { prefs ->
        runCatching { AppMode.valueOf(prefs[KEY_APP_MODE] ?: AppMode.ADVANCED.name) }
            .getOrDefault(AppMode.ADVANCED)
    }

    val isMonetEnabled: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[KEY_MONET] ?: false
    }

    val disclaimerAccepted: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[KEY_DISCLAIMER_DONE] ?: false
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[KEY_THEME_MODE] = mode.name }
    }

    suspend fun setAppMode(mode: AppMode) {
        context.dataStore.edit { it[KEY_APP_MODE] = mode.name }
    }

    suspend fun setMonetEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_MONET] = enabled }
    }

    suspend fun setDisclaimerAccepted() {
        context.dataStore.edit { it[KEY_DISCLAIMER_DONE] = true }
    }
}
