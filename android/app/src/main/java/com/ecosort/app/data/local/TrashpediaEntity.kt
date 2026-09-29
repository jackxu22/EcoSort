package com.ecosort.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * One offline Trashpedia entry, as Room stores it.
 *
 * [category] and [recyclability] are stored as the matching enum's `name()`,
 * the same convention [ScanRecordEntity.mode] uses, so the column stays a
 * plain TEXT affinity and the mapping lives in one place
 * (`RoomTrashpediaRepository`) rather than a bespoke Room TypeConverter.
 *
 * [modelLabel] is nullable and looked up directly by the in-camera guidance
 * popup: an exact match against the raw detection label resolves straight to
 * one entry without scanning the whole table by category.
 */
@Entity(tableName = "trashpedia_items")
data class TrashpediaItemEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    val category: String,
    val recyclability: String,
    val instructions: String,
    val note: String?,
    @ColumnInfo(name = "model_label")
    val modelLabel: String?,
)
