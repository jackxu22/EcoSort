package com.ecosort.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface TrashpediaDao {

    /** An exact detection match, if the seed data has one for this model label. */
    @Query("SELECT * FROM trashpedia_items WHERE model_label = :modelLabel LIMIT 1")
    suspend fun findByModelLabel(modelLabel: String): TrashpediaItemEntity?

    /**
     * The fallback when no [findByModelLabel] entry exists: the first item
     * filed under the detection's coarse category, alphabetically, so the
     * choice is stable rather than whatever SQLite's row order happens to be.
     */
    @Query("SELECT * FROM trashpedia_items WHERE category = :category ORDER BY name LIMIT 1")
    suspend fun findFirstByCategory(category: String): TrashpediaItemEntity?

    /** One entry by its own id -- how the Trashpedia detail screen loads what it was navigated to. */
    @Query("SELECT * FROM trashpedia_items WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): TrashpediaItemEntity?

    /**
     * Every entry with a [TrashpediaItemEntity.modelLabel] -- the ten the
     * detector can actually recognise -- alphabetically, for the Learn tab's
     * object grid.
     */
    @Query("SELECT * FROM trashpedia_items WHERE model_label IS NOT NULL ORDER BY name")
    suspend fun findAllDetectable(): List<TrashpediaItemEntity>

    @Query("SELECT COUNT(*) FROM trashpedia_items")
    suspend fun count(): Int

    /**
     * [OnConflictStrategy.IGNORE] rather than a plain insert: seeding runs
     * again on every process that finds an empty table for the very first
     * time, and two app processes racing to seed the same fresh install must
     * not crash each other on the primary key.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(items: List<TrashpediaItemEntity>)
}
