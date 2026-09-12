package com.ecosort.app.data

import com.ecosort.app.data.local.DailyStatsEntity
import com.ecosort.app.data.local.ScanRecordEntity
import com.ecosort.app.data.local.UserStateEntity
import com.ecosort.app.model.DailyStats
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
 */

internal fun ScanRecordEntity.toModel() = ScanRecord(
    id = id,
    label = label,
    confidence = confidence,
    capturedAt = Instant.ofEpochMilli(capturedAtEpochMs),
    modelVersion = modelVersion,
    correctness = correctness,
)

internal fun ScanRecord.toEntity() = ScanRecordEntity(
    id = id,
    label = label,
    confidence = confidence,
    capturedAtEpochMs = capturedAt.toEpochMilli(),
    modelVersion = modelVersion,
    correctness = correctness,
)

internal fun DailyStatsEntity.toModel() = DailyStats(
    date = date,
    plasticCount = plasticCount,
    paperCount = paperCount,
    metalCount = metalCount,
    glassCount = glassCount,
    organicCount = organicCount,
    totalScans = totalScans,
    correctCount = correctCount,
    incorrectCount = incorrectCount,
)

internal fun DailyStats.toEntity() = DailyStatsEntity(
    date = date,
    plasticCount = plasticCount,
    paperCount = paperCount,
    metalCount = metalCount,
    glassCount = glassCount,
    organicCount = organicCount,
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
