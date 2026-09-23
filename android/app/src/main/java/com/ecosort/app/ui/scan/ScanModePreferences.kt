package com.ecosort.app.ui.scan

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ecosort.app.model.ScanMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** One DataStore for the whole process, named for what it holds. */
private val Context.scanModeDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "scan_mode_prefs",
)

/**
 * Persists which [ScanMode] the Scan tab was last left in (SCRUM-61), so a
 * cold start reopens on Quick or Learn -- whichever the user actually left
 * it on -- instead of always defaulting to Quick.
 */
interface ScanModePreferences {
    val mode: Flow<ScanMode>
    suspend fun setMode(mode: ScanMode)
}

class DataStoreScanModePreferences(context: Context) : ScanModePreferences {

    private val dataStore = context.applicationContext.scanModeDataStore

    override val mode: Flow<ScanMode> = dataStore.data.map { prefs ->
        // A missing key (first launch) or an unrecognised value (an old build's
        // enum name after a rename) both fall back to QUICK -- the mode a
        // fresh install shows anyway, and the safer of the two to land a
        // returning user on.
        prefs[KEY_MODE]?.let { stored ->
            runCatching { ScanMode.valueOf(stored) }.getOrNull()
        } ?: ScanMode.QUICK
    }

    override suspend fun setMode(mode: ScanMode) {
        dataStore.edit { prefs -> prefs[KEY_MODE] = mode.name }
    }

    private companion object {
        val KEY_MODE = stringPreferencesKey("scan_mode")
    }
}
