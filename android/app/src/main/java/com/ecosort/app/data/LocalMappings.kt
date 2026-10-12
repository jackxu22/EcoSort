package com.ecosort.app.data

import com.ecosort.app.data.local.DailyStatsEntity
import com.ecosort.app.data.local.ScanRecordEntity
import com.ecosort.app.data.local.UserStateEntity
import com.ecosort.app.model.DailyStats
import com.ecosort.app.model.ScanMode
import com.ecosort.app.model.ScanRecord
import com.ecosort.app.model.UserState
import java.time.Instant

/**
 * Entity <-> model mapping for the Room tables.
 *
 * One file, `internal` to the data layer: entities must never leak past it
 * (ARCHITECTURE.md), and the ledger, the repositories and the sync engine all
 * need the same conversions. Private copies per file would drift the first time
 * a column is added.
 *
 * [ScanRecord] carries no sync flag -- whether a row has reached the cloud is
 * plumbing the UI has no business branching on, so [ScanRecordEntity.isSynced]
 * stays on this side of the boundary and is only ever read by the sync engine.
 *
 * Nor do [ScanRecord] and [DailyStats] say whose they are: a screen is always
 * handed the current user's rows and nobody else's, so the owner is a column
 * on the entity and an argument on the way in -- `toEntity(userId)` cannot be
 * called without deciding it.
 */

internal fun ScanRecordEntity.toModel() = ScanRecord(
    id = id,
    label = label,
    confidence = confidence,
    capturedAt = Instant.ofEpochMilli(capturedAtEpochMs),
    modelVersion = modelVersion,
    // The column is `NOT NULL DEFAULT 'QUICK'`, but a name no current build
    // recognises (an old row's enum value after a rename) still has to read as
    // *something*; QUICK is what every pre-`mode` row was, so it is the safe
    // fallback rather than a crash on open.
    mode = runCatching { ScanMode.valueOf(mode) }.getOrDefault(ScanMode.QUICK),
    correctness = correctness,
)

internal fun ScanRecord.toEntity(userId: String) = ScanRecordEntity(
    id = id,
    label = label,
    confidence = confidence,
    capturedAtEpochMs = capturedAt.toEpochMilli(),
    modelVersion = modelVersion,
    mode = mode.name,
    correctness = correctness,
    userId = userId,
)

internal fun DailyStatsEntity.toModel() = DailyStats(
    date = date,
    plasticCount = plasticCount,
    paperCount = paperCount,
    metalCount = metalCount,
    glassCount = glassCount,
    eWasteCount = eWasteCount,
    totalScans = totalScans,
    correctCount = correctCount,
    incorrectCount = incorrectCount,
)

internal fun DailyStats.toEntity(userId: String) = DailyStatsEntity(
    userId = userId,
    date = date,
    plasticCount = plasticCount,
    paperCount = paperCount,
    metalCount = metalCount,
    glassCount = glassCount,
    eWasteCount = eWasteCount,
    totalScans = totalScans,
    correctCount = correctCount,
    incorrectCount = incorrectCount,
)

internal fun UserStateEntity.toModel() = UserState(
    userId = userId,
    currentStreak = currentStreak,
    longestStreak = longestStreak,
    accumulatedXp = accumulatedXp,
    currentLevel = currentLevel,
    totalCo2Saved = totalCo2Saved,
    totalWaterSaved = totalWaterSaved,
    lastActiveTimestamp = lastActiveTimestamp,
)

internal fun UserState.toEntity() = UserStateEntity(
    userId = userId,
    currentStreak = currentStreak,
    longestStreak = longestStreak,
    accumulatedXp = accumulatedXp,
    currentLevel = currentLevel,
    totalCo2Saved = totalCo2Saved,
    totalWaterSaved = totalWaterSaved,
    lastActiveTimestamp = lastActiveTimestamp,
)
