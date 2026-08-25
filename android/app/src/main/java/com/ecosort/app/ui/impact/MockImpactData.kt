package com.ecosort.app.ui.impact

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Recycling
import androidx.compose.material.icons.filled.WineBar
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.ecosort.app.R

/**
 * Mock data layer for the M1 Gamification & Environmental Impact skeleton.
 *
 * Everything in this file is hard-coded so the dashboard layout and the
 * motivation feedback loops (Fogg Behavior Model / Self-Determination Theory)
 * can be validated before the database-backed metrics aggregation lands.
 */

/** Gamification profile shown in the dashboard header. */
data class UserProfileState(
    val displayName: String,
    val levelNumber: Int,
    @param:StringRes val levelTitleRes: Int,
    val currentXp: Int,
    val xpForNextLevel: Int,
    val streakDays: Int,
)

/** EPA-style impact metrics aggregated from saved scans. */
data class ImpactMetrics(
    val co2AvoidedKg: Float,
    val waterPreservedLitres: Float,
    val treesSaved: Float,
)

/** Unlock state of an achievement badge. */
enum class BadgeStatus { UNLOCKED, IN_PROGRESS, LOCKED }

/** One achievement badge shown in the carousel. */
data class AchievementBadge(
    val id: String,
    @param:StringRes val titleRes: Int,
    @param:StringRes val descriptionRes: Int,
    val icon: ImageVector,
    val status: BadgeStatus,
    /** Unlock progress in 0f..1f; only meaningful for [BadgeStatus.IN_PROGRESS]. */
    val progress: Float,
    /** Vibrant marker colour used while unlocked or in progress. */
    val accentColor: Color,
)

val defaultUserProfile = UserProfileState(
    displayName = "EcoSorter",
    levelNumber = 2,
    levelTitleRes = R.string.impact_level_enthusiast,
    currentXp = 350,
    xpForNextLevel = 500,
    streakDays = 3,
)

val defaultImpactMetrics = ImpactMetrics(
    co2AvoidedKg = 1.8f,
    waterPreservedLitres = 14.2f,
    treesSaved = 0.05f,
)

val defaultAchievementBadges = listOf(
    AchievementBadge(
        id = "first_scan",
        titleRes = R.string.impact_badge_first_scan_title,
        descriptionRes = R.string.impact_badge_first_scan_desc,
        icon = Icons.Filled.PhotoCamera,
        status = BadgeStatus.UNLOCKED,
        progress = 1f,
        accentColor = Color(0xFFF9A825),
    ),
    AchievementBadge(
        id = "recycle_streak_3",
        titleRes = R.string.impact_badge_recycle_streak_title,
        descriptionRes = R.string.impact_badge_recycle_streak_desc,
        icon = Icons.Filled.Recycling,
        status = BadgeStatus.UNLOCKED,
        progress = 1f,
        accentColor = Color(0xFF66BB6A),
    ),
    AchievementBadge(
        id = "master_of_glass",
        titleRes = R.string.impact_badge_master_of_glass_title,
        descriptionRes = R.string.impact_badge_master_of_glass_desc,
        icon = Icons.Filled.WineBar,
        status = BadgeStatus.IN_PROGRESS,
        progress = 0.6f,
        accentColor = Color(0xFF26A69A),
    ),
    AchievementBadge(
        id = "zero_waste_hero",
        titleRes = R.string.impact_badge_zero_waste_hero_title,
        descriptionRes = R.string.impact_badge_zero_waste_hero_desc,
        icon = Icons.Filled.EmojiEvents,
        status = BadgeStatus.LOCKED,
        progress = 0f,
        accentColor = Color(0xFF9E9E9E),
    ),
)
