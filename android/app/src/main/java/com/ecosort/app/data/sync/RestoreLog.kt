package com.ecosort.app.data.sync

import android.content.Context
import androidx.core.content.edit

/**
 * Which accounts have already had their cloud copy brought back to this
 * install.
 *
 * The first sync an account makes on an install is a restore: it pulls the
 * scan history and every stored day, not just the recent window, so a
 * reinstall or a second phone shows the same History the totals describe.
 * That is a few hundred document reads, which is fine once and wasteful on
 * every run -- hence a record of having done it.
 *
 * Kept outside the database on purpose. "Does this user have rows here" cannot
 * stand in for it: somebody who scans one item before their first sync has
 * rows and still has not been restored.
 */
interface RestoreLog {
    suspend fun isRestored(userId: String): Boolean

    suspend fun markRestored(userId: String)
}

/**
 * [RestoreLog] in SharedPreferences, so it is wiped by exactly the things that
 * wipe the database -- an uninstall or "clear storage" -- and the next sync
 * after either restores again.
 */
class SharedPreferencesRestoreLog(context: Context) : RestoreLog {

    private val preferences =
        context.applicationContext.getSharedPreferences(PREFERENCES_FILE, Context.MODE_PRIVATE)

    override suspend fun isRestored(userId: String): Boolean =
        preferences.getBoolean(KEY_PREFIX + userId, false)

    override suspend fun markRestored(userId: String) {
        preferences.edit { putBoolean(KEY_PREFIX + userId, true) }
    }

    private companion object {
        const val PREFERENCES_FILE = "ecosort_sync"
        const val KEY_PREFIX = "restored_"
    }
}
