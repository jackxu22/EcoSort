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
 * [steps] is the ordered disposal/prep steps joined with `\n`, for the same
 * reason: one plain TEXT column rather than a converter or a second table,
 * split back into a list by `RoomTrashpediaRepository`'s mapping function.
 * None of the seeded step text contains a newline, so the join is unambiguous.
 *
 * [parts] and [stepActions] (schema v9) are the curated visual guide: one
 * part per line as `name|material|resinCode|DESTINATION` (resinCode empty
 * when not a plastic), and the steps' actions comma-joined in step order.
 * Both are null for entries nobody has curated yet; the seed data test pins
 * that no field contains the separators.
 *
 * [modelLabel] is nullable and looked up directly by the in-camera guidance
 * screen: an exact match against the raw detection label resolves straight to
 * one entry without scanning the whole table by category.
 */
@Entity(tableName = "trashpedia_items")
data class TrashpediaItemEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    val category: String,
    val recyclability: String,
    val description: String,
    val steps: String,
    @ColumnInfo(name = "impact_fact")
    val impactFact: String?,
    @ColumnInfo(name = "reduction_tip")
    val reductionTip: String?,
    val note: String?,
    @ColumnInfo(name = "model_label")
    val modelLabel: String?,
    val parts: String? = null,
    @ColumnInfo(name = "step_actions")
    val stepActions: String? = null,
)
