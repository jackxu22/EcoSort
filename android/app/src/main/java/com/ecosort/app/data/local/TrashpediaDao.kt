package com.ecosort.app.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert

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

    /**
     * Writes the seed over whatever the table holds. An upsert rather than an
     * insert-if-empty, so a content fix in the seed (a renamed item, a
     * reworded step) reaches installs that were seeded by an older build --
     * the table is reference data with nothing a user wrote in it. Two
     * processes upserting the same rows at once cannot collide on the key.
     */
    @Upsert
    suspend fun upsertAll(items: List<TrashpediaItemEntity>)

    /** Drops rows the seed no longer has, such as an item's old id after a rename. */
    @Query("DELETE FROM trashpedia_items WHERE id NOT IN (:ids)")
    suspend fun deleteAllExcept(ids: List<String>)
}
