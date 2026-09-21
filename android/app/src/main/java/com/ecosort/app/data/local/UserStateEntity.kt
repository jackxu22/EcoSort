package com.ecosort.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * The gamification + impact profile of one user; mirrors
 * [com.ecosort.app.model.UserState] into the `user_state` table.
 *
 * [userId] is the primary key rather than a fixed singleton row so a device can
 * hold a guest profile and the Firebase profile of whoever signs in later
 * side by side -- switching accounts must not overwrite the progress that was
 * earned under the other one.
 */
@Entity(tableName = "user_state")
data class UserStateEntity(
    /** Firebase UID when signed in, otherwise the device-local guest id. */
    @PrimaryKey
    @ColumnInfo(name = "user_id")
    val userId: String,
    @ColumnInfo(name = "current_streak")
    val currentStreak: Int = 0,
    @ColumnInfo(name = "longest_streak")
    val longestStreak: Int = 0,
    @ColumnInfo(name = "accumulated_xp")
    val accumulatedXp: Int = 0,
    @ColumnInfo(name = "current_level")
    val currentLevel: Int = 1,
    @ColumnInfo(name = "total_co2_saved")
    val totalCo2Saved: Double = 0.0,
    @ColumnInfo(name = "total_water_saved")
    val totalWaterSaved: Double = 0.0,
    /** Epoch millis of the last scan; `0` until the profile has been used. */
    @ColumnInfo(name = "last_active_at")
    val lastActiveTimestamp: Long = 0L,
)
