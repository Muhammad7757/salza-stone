package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

enum class AppThemeMode(
    val title: String,
    val subtitle: String
) {
    DARK(
        title = "Dark Mode",
        subtitle = "Original luxury obsidian & warm gold workspace"
    ),
    LIGHT(
        title = "Light Mode",
        subtitle = "Crisp white & slate business theme with high contrast"
    ),
    SYSTEM(
        title = "System Default",
        subtitle = "Automatically follows your Android device theme"
    );

    companion object {
        fun fromStoredValue(raw: String?): AppThemeMode {
            if (raw.isNullOrBlank()) return DARK
            return entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: DARK
        }
    }
}

private val Context.salzaThemeDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "salza_theme_prefs"
)

class ThemePreferences(context: Context) {
    private val appContext = context.applicationContext

    private object Keys {
        val THEME_MODE = stringPreferencesKey("app_theme_mode")
        val FINISHED_SLAB_PRODUCTION_MODE = stringPreferencesKey("finished_slab_production_mode")
        val FINISHED_SLAB_SALE_MODE = stringPreferencesKey("finished_slab_sale_mode")
    }

    val themeModeFlow: Flow<AppThemeMode> = appContext.salzaThemeDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            AppThemeMode.fromStoredValue(prefs[Keys.THEME_MODE])
        }

    val finishedSlabProductionModeFlow: Flow<String> = appContext.salzaThemeDataStore.data
        .catch { exception ->
            if (exception is IOException) emit(emptyPreferences()) else throw exception
        }
        .map { prefs ->
            prefs[Keys.FINISHED_SLAB_PRODUCTION_MODE] ?: "DIMENSION"
        }

    val finishedSlabSaleModeFlow: Flow<String> = appContext.salzaThemeDataStore.data
        .catch { exception ->
            if (exception is IOException) emit(emptyPreferences()) else throw exception
        }
        .map { prefs ->
            prefs[Keys.FINISHED_SLAB_SALE_MODE] ?: "DIMENSION"
        }

    suspend fun setThemeMode(mode: AppThemeMode) {
        appContext.salzaThemeDataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = mode.name
        }
    }

    suspend fun setFinishedSlabProductionMode(mode: String) {
        appContext.salzaThemeDataStore.edit { prefs ->
            prefs[Keys.FINISHED_SLAB_PRODUCTION_MODE] = mode
        }
    }

    suspend fun setFinishedSlabSaleMode(mode: String) {
        appContext.salzaThemeDataStore.edit { prefs ->
            prefs[Keys.FINISHED_SLAB_SALE_MODE] = mode
        }
    }
}
