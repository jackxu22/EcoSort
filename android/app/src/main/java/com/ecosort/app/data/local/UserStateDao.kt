package com.ecosort.app.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * Read/write access to the per-user gamification profile.
 *
 * Writes are whole-row upserts rather than increments: the profile is a handful
 * of lifetime totals that [com.ecosort.app.model.UserState.afterScan] already
 * recomputes from the previous value, and the ledger performs that
 * read-modify-write inside a Room transaction, so nothing else can interleave.
 */
@Dao
interface UserStateDao {

    @Upsert
    suspend fun upsert(state: UserStateEntity)

    @Upsert
    suspend fun upsertAll(states: List<UserStateEntity>)

    /** The live profile; emits `null` until the user's first scan creates it. */
    @Query("SELECT * FROM user_state WHERE user_id = :userId")
    fun observeUserState(userId: String): Flow<UserStateEntity?>

    @Query("SELECT * FROM user_state WHERE user_id = :userId")
    suspend fun getUserState(userId: String): UserStateEntity?

    /** Every profile on this device, i.e. the guest row plus any signed-in ones. */
    @Query("SELECT * FROM user_state ORDER BY last_active_at DESC")
    suspend fun getAll(): List<UserStateEntity>

    @Query("DELETE FROM user_state WHERE user_id = :userId")
    suspend fun delete(userId: String)

    @Query("DELETE FROM user_state")
    suspend fun deleteAll()
}
