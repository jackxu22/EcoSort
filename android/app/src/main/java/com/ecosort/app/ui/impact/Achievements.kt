package com.ecosort.app.ui.impact

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.WineBar
import androidx.compose.ui.graphics.vector.ImageVector
import com.ecosort.app.R

enum class BadgeStatus { UNLOCKED, IN_PROGRESS, LOCKED }

/**
 * One achievement and how far the user is towards it.
 *
 * [current] is capped at [target], so a badge never reads "143 / 100".
 */
data class AchievementBadge(
    val id: String,
    @param:StringRes val titleRes: Int,
    @param:StringRes val descriptionRes: Int,
    val icon: ImageVector,
    val current: Int,
    val target: Int,
) {
    val progress: Float get() = if (target <= 0) 1f else current / target.toFloat()

    val status: BadgeStatus
        get() = when {
            current >= target -> BadgeStatus.UNLOCKED
            current > 0 -> BadgeStatus.IN_PROGRESS
            else -> BadgeStatus.LOCKED
        }
}

/**
 * The four achievements, evaluated against what the user has actually done.
 *
 * These were a hard-coded list until now, and it showed: a fresh install with
 * no scans at all displayed "First Scan -- Unlocked" and "Recycle Streak 3 --
 * Unlocked". Every figure they need already exists -- lifetime counts in the
 * `daily_stats` aggregate, the longest streak on the profile -- so they are
 * computed rather than claimed.
 *
 * Pure, so the rules are tested without a database.
 */
fun achievementsFor(totalScans: Int, glassScans: Int, longestStreak: Int): List<AchievementBadge> = listOf(
    badge("first_scan", R.string.impact_badge_first_scan_title, R.string.impact_badge_first_scan_desc,
        Icons.Filled.PhotoCamera, totalScans, target = 1),
    badge("recycle_streak_3", R.string.impact_badge_recycle_streak_title, R.string.impact_badge_recycle_streak_desc,
        Icons.Filled.LocalFireDepartment, longestStreak, target = 3),
    badge("master_of_glass", R.string.impact_badge_master_of_glass_title, R.string.impact_badge_master_of_glass_desc,
        Icons.Filled.WineBar, glassScans, target = 20),
    badge("zero_waste_hero", R.string.impact_badge_zero_waste_hero_title, R.string.impact_badge_zero_waste_hero_desc,
        Icons.Filled.EmojiEvents, totalScans, target = 100),
)

private fun badge(
    id: String,
    @StringRes title: Int,
    @StringRes description: Int,
    icon: ImageVector,
    done: Int,
    target: Int,
) = AchievementBadge(
    id = id,
    titleRes = title,
    descriptionRes = description,
    icon = icon,
    current = done.coerceIn(0, target),
    target = target,
)
