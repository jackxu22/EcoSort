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
 * Mock data for the achievement carousel, the one part of the Impact dashboard
 * still standing in for something real.
 *
 * The profile header and the EPA metrics used to live here too; both now come
 * from Room through [ImpactViewModel] (SCRUM-53/62/63) and were deleted rather
 * than left as an unused fallback, so there is no hard-coded number left that a
 * screen could accidentally bind to.
 *
 * Badges stay mock until the aggregation that unlocks them lands: a badge needs
 * a rule ("sort 20 glass items") evaluated against history, which is a different
 * ticket from the metrics.
 */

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
