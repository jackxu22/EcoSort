package com.ecosort.app.ui.impact

import org.junit.Assert.assertEquals
import org.junit.Test

class AchievementsTest {

    private fun statusOf(id: String, badges: List<AchievementBadge>) = badges.first { it.id == id }.status

    /** The bug this replaces: a fresh install claimed two badges it had not earned. */
    @Test
    fun aNewUserHasEarnedNothing() {
        val badges = achievementsFor(totalScans = 0, glassScans = 0, longestStreak = 0)

        assertEquals(List(4) { BadgeStatus.LOCKED }, badges.map { it.status })
    }

    @Test
    fun oneScanUnlocksTheFirstBadgeAndStartsTheOthers() {
        val badges = achievementsFor(totalScans = 1, glassScans = 1, longestStreak = 1)

        assertEquals(BadgeStatus.UNLOCKED, statusOf("first_scan", badges))
        assertEquals(BadgeStatus.IN_PROGRESS, statusOf("recycle_streak_3", badges))
        assertEquals(BadgeStatus.IN_PROGRESS, statusOf("master_of_glass", badges))
        assertEquals(BadgeStatus.IN_PROGRESS, statusOf("zero_waste_hero", badges))
    }

    @Test
    fun theStreakBadgeReadsTheLongestStreakNotTheCurrentOne() {
        val badges = achievementsFor(totalScans = 5, glassScans = 0, longestStreak = 3)

        assertEquals(BadgeStatus.UNLOCKED, statusOf("recycle_streak_3", badges))
    }

    @Test
    fun progressIsCappedAtTheTarget() {
        val hero = achievementsFor(totalScans = 143, glassScans = 0, longestStreak = 0)
            .first { it.id == "zero_waste_hero" }

        assertEquals(100, hero.current)
        assertEquals(1f, hero.progress, 0f)
    }

    @Test
    fun glassProgressIsAFractionOfTwenty() {
        val glass = achievementsFor(totalScans = 30, glassScans = 12, longestStreak = 0)
            .first { it.id == "master_of_glass" }

        assertEquals(0.6f, glass.progress, 1e-6f)
    }
}
