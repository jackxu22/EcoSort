package com.ecosort.app.model

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The progression rules (SCRUM-52): XP, level, lifetime impact and the streak,
 * plus the conflict resolution the sync engine relies on.
 *
 * Pinned to Asia/Kuala_Lumpur -- the app's target market, UTC+8 with no DST --
 * so a day boundary means the same thing on every machine that runs the suite.
 * `ZoneId.systemDefault()` would make the streak tests pass or fail depending on
 * where CI happens to be.
 */
class UserStateTest {

    private val zone = ZoneId.of("Asia/Kuala_Lumpur")

    private fun at(day: Int, hour: Int = 12, minute: Int = 0): Long =
        ZonedDateTime.of(2026, 3, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun state(
        streak: Int = 0,
        longest: Int = 0,
        xp: Int = 0,
        lastActive: Long = 0L,
    ) = UserState(
        userId = USER,
        currentStreak = streak,
        longestStreak = longest,
        accumulatedXp = xp,
        currentLevel = UserState.levelFor(xp),
        lastActiveTimestamp = lastActive,
    )

    // --- streak --------------------------------------------------------------

    @Test
    fun `first ever scan starts a streak of one`() {
        val after = state().afterScan(WasteCategory.PLASTIC, correctness = null, nowEpochMs = at(10), zone)

        assertEquals(1, after.currentStreak)
        assertEquals(1, after.longestStreak)
    }

    @Test
    fun `a second scan the same day keeps the streak`() {
        val after = state(streak = 4, longest = 7, lastActive = at(10, hour = 9))
            .afterScan(WasteCategory.GLASS, correctness = null, nowEpochMs = at(10, hour = 18), zone)

        assertEquals(4, after.currentStreak)
        assertEquals(7, after.longestStreak)
    }

    @Test
    fun `a scan on the next calendar day extends the streak`() {
        val after = state(streak = 4, longest = 4, lastActive = at(10))
            .afterScan(WasteCategory.METAL, correctness = null, nowEpochMs = at(11), zone)

        assertEquals(5, after.currentStreak)
        assertEquals(5, after.longestStreak)
    }

    /**
     * Twenty minutes apart, but on either side of local midnight -- the case a
     * "24 hours since last scan" rule gets wrong.
     */
    @Test
    fun `scans either side of midnight are consecutive days`() {
        val after = state(streak = 2, longest = 2, lastActive = at(10, hour = 23, minute = 50))
            .afterScan(WasteCategory.PAPER, correctness = null, nowEpochMs = at(11, hour = 0, minute = 10), zone)

        assertEquals(3, after.currentStreak)
    }

    @Test
    fun `a skipped day resets the streak but keeps the longest`() {
        val after = state(streak = 6, longest = 9, lastActive = at(10))
            .afterScan(WasteCategory.E_WASTE, correctness = null, nowEpochMs = at(12), zone)

        assertEquals(1, after.currentStreak)
        assertEquals(9, after.longestStreak)
    }

    /** A device clock corrected backwards must not punish the user for it. */
    @Test
    fun `a timestamp in the future does not break the streak`() {
        val after = state(streak = 3, longest = 5, lastActive = at(12))
            .afterScan(WasteCategory.PLASTIC, correctness = null, nowEpochMs = at(11), zone)

        assertEquals(3, after.currentStreak)
        assertEquals(5, after.longestStreak)
    }

    // --- xp and level --------------------------------------------------------

    @Test
    fun `a quick mode scan earns the scan xp only`() {
        val after = state().afterScan(WasteCategory.PLASTIC, correctness = null, nowEpochMs = at(10), zone)

        assertEquals(UserState.XP_PER_SCAN, after.accumulatedXp)
    }

    @Test
    fun `a correct learn mode answer earns the bonus on top of the scan xp`() {
        val after = state().afterScan(WasteCategory.PLASTIC, correctness = true, nowEpochMs = at(10), zone)

        assertEquals(UserState.XP_PER_SCAN + UserState.XP_PER_CORRECT_ANSWER, after.accumulatedXp)
    }

    @Test
    fun `an incorrect learn mode answer earns no bonus`() {
        val after = state().afterScan(WasteCategory.PLASTIC, correctness = false, nowEpochMs = at(10), zone)

        assertEquals(UserState.XP_PER_SCAN, after.accumulatedXp)
    }

    /**
     * Tier 1 ends at 100 XP, so the scan that lands on 101 is the one that
     * promotes -- the boundary belongs to the tier table, not to a fixed span.
     */
    @Test
    fun `the level rolls over once xp crosses a tier boundary`() {
        val oneShort = state(xp = GamificationTier.ECO_NOVICE.maxXp - UserState.XP_PER_SCAN)
            .afterScan(WasteCategory.METAL, correctness = null, nowEpochMs = at(10), zone)
        val exactlyOver = state(xp = GamificationTier.ECO_NOVICE.maxXp - UserState.XP_PER_SCAN + 1)
            .afterScan(WasteCategory.METAL, correctness = null, nowEpochMs = at(10), zone)

        assertEquals(GamificationTier.ECO_NOVICE.maxXp, oneShort.accumulatedXp)
        assertEquals(GamificationTier.ECO_NOVICE, oneShort.tier)
        assertEquals(1, oneShort.currentLevel)
        assertEquals(GamificationTier.RECYCLING_SCOUT.minXp, exactlyOver.accumulatedXp)
        assertEquals(GamificationTier.RECYCLING_SCOUT, exactlyOver.tier)
        assertEquals(2, exactlyOver.currentLevel)
    }

    @Test
    fun `xp progress reports the position inside the current tier`() {
        val after = state(xp = GamificationTier.RECYCLING_SCOUT.minXp)
            .afterScan(WasteCategory.METAL, correctness = true, nowEpochMs = at(10), zone)

        assertEquals(2, after.currentLevel)
        assertEquals(UserState.XP_PER_SCAN + UserState.XP_PER_CORRECT_ANSWER, after.xpIntoCurrentLevel)
        assertEquals(
            GamificationTier.RECYCLING_SCOUT.maxXp + 1 - after.accumulatedXp,
            after.xpToNextLevel,
        )
        assertFalse(after.isMaxLevel)
    }

    /** The top rung has no next level, so it must not promise one. */
    @Test
    fun `the top tier reports no xp left to earn`() {
        val master = state(xp = GamificationTier.GREEN_MASTER.minXp)

        assertEquals(GamificationTier.GREEN_MASTER, master.tier)
        assertEquals(5, master.currentLevel)
        assertEquals(0, master.xpToNextLevel)
        assertEquals(1f, master.levelProgress, 0f)
        assertTrue(master.isMaxLevel)
    }

    // --- impact --------------------------------------------------------------

    @Test
    fun `lifetime impact accumulates per category`() {
        var after = state().afterScan(WasteCategory.METAL, correctness = null, nowEpochMs = at(10), zone)
        after = after.afterScan(WasteCategory.METAL, correctness = null, nowEpochMs = at(10, hour = 13), zone)
        after = after.afterScan(WasteCategory.PLASTIC, correctness = null, nowEpochMs = at(10, hour = 14), zone)

        assertEquals(
            2 * ImpactFactors.co2Kg(WasteCategory.METAL) + ImpactFactors.co2Kg(WasteCategory.PLASTIC),
            after.totalCo2Saved,
            TOLERANCE,
        )
        assertEquals(
            2 * ImpactFactors.waterLitres(WasteCategory.METAL) + ImpactFactors.waterLitres(WasteCategory.PLASTIC),
            after.totalWaterSaved,
            TOLERANCE,
        )
    }

    /** An item the model could not place still earns XP, but diverts nothing. */
    @Test
    fun `an unknown label adds no impact`() {
        val after = state().afterScan(WasteCategory.UNKNOWN, correctness = null, nowEpochMs = at(10), zone)

        assertEquals(UserState.XP_PER_SCAN, after.accumulatedXp)
        assertEquals(0.0, after.totalCo2Saved, TOLERANCE)
        assertEquals(0.0, after.totalWaterSaved, TOLERANCE)
    }

    @Test
    fun `last active timestamp follows the scan`() {
        val now = at(10, hour = 15)

        val after = state(lastActive = at(9)).afterScan(WasteCategory.GLASS, null, now, zone)

        assertEquals(now, after.lastActiveTimestamp)
    }

    // --- undo (WBS 2.4.2) -----------------------------------------------------

    @Test
    fun `undoing a scan subtracts exactly the xp and impact it added`() {
        val before = state(xp = 50)
        val scanAt = at(10)
        val after = before.afterScan(WasteCategory.METAL, correctness = null, nowEpochMs = scanAt, zone)

        val undone = after.afterUndoingScan(
            category = WasteCategory.METAL,
            correctness = null,
            scanCapturedAtEpochMs = scanAt,
            previousStreak = before.currentStreak,
            previousLongestStreak = before.longestStreak,
            previousLastActiveTimestamp = before.lastActiveTimestamp,
        )

        assertEquals(before, undone)
    }

    @Test
    fun `undoing a correct learn mode answer subtracts the bonus too`() {
        val before = state(xp = 50)
        val scanAt = at(10)
        val after = before.afterScan(WasteCategory.GLASS, correctness = true, nowEpochMs = scanAt, zone)

        val undone = after.afterUndoingScan(
            category = WasteCategory.GLASS,
            correctness = true,
            scanCapturedAtEpochMs = scanAt,
            previousStreak = before.currentStreak,
            previousLongestStreak = before.longestStreak,
            previousLastActiveTimestamp = before.lastActiveTimestamp,
        )

        assertEquals(before.accumulatedXp, undone.accumulatedXp)
    }

    /** The level column must never disagree with the xp undo left behind. */
    @Test
    fun `undoing a scan that crossed a tier boundary demotes the level too`() {
        val before = state(xp = GamificationTier.ECO_NOVICE.maxXp - UserState.XP_PER_SCAN + 1)
        val scanAt = at(10)
        val after = before.afterScan(WasteCategory.METAL, correctness = null, nowEpochMs = scanAt, zone)
        assertEquals(2, after.currentLevel)

        val undone = after.afterUndoingScan(
            category = WasteCategory.METAL,
            correctness = null,
            scanCapturedAtEpochMs = scanAt,
            previousStreak = before.currentStreak,
            previousLongestStreak = before.longestStreak,
            previousLastActiveTimestamp = before.lastActiveTimestamp,
        )

        assertEquals(before.accumulatedXp, undone.accumulatedXp)
        assertEquals(1, undone.currentLevel)
    }

    /** Nothing else has touched the profile since, so the streak restores exactly. */
    @Test
    fun `undoing the only scan of the day restores the streak fields exactly`() {
        val before = state(streak = 3, longest = 5, lastActive = at(9))
        val scanAt = at(10)
        val after = before.afterScan(WasteCategory.METAL, correctness = null, nowEpochMs = scanAt, zone)
        assertEquals(4, after.currentStreak)

        val undone = after.afterUndoingScan(
            category = WasteCategory.METAL,
            correctness = null,
            scanCapturedAtEpochMs = scanAt,
            previousStreak = before.currentStreak,
            previousLongestStreak = before.longestStreak,
            previousLastActiveTimestamp = before.lastActiveTimestamp,
        )

        assertEquals(before, undone)
    }

    /**
     * The scenario the ticket calls out by name: two different items logged in
     * quick succession, the first one undone. Its xp must come back out even
     * though the second scan landed on top of it in between -- and the second
     * scan's own contribution to the streak and "last active" must survive,
     * which is exactly the guard [UserState.afterUndoingScan] documents.
     */
    @Test
    fun `undoing the first of two rapid scans leaves the second scan's xp and streak intact`() {
        val before = state(xp = 0, streak = 0, longest = 0)
        val firstScanAt = at(10)
        val secondScanAt = at(10, hour = 12, minute = 1)
        val afterFirst = before.afterScan(WasteCategory.METAL, correctness = null, nowEpochMs = firstScanAt, zone)
        val afterSecond = afterFirst.afterScan(WasteCategory.PLASTIC, correctness = null, nowEpochMs = secondScanAt, zone)

        val undoneFirst = afterSecond.afterUndoingScan(
            category = WasteCategory.METAL,
            correctness = null,
            scanCapturedAtEpochMs = firstScanAt,
            previousStreak = before.currentStreak,
            previousLongestStreak = before.longestStreak,
            previousLastActiveTimestamp = before.lastActiveTimestamp,
        )

        // Only the first scan's xp is gone; the second scan's is still there.
        assertEquals(UserState.XP_PER_SCAN, undoneFirst.accumulatedXp)
        // The guard fires: lastActiveTimestamp no longer matches the first
        // scan's own timestamp (the second scan moved it), so the streak
        // fields are left exactly as the second scan set them rather than
        // rolled back to before either scan happened.
        assertEquals(afterSecond.currentStreak, undoneFirst.currentStreak)
        assertEquals(afterSecond.longestStreak, undoneFirst.longestStreak)
        assertEquals(afterSecond.lastActiveTimestamp, undoneFirst.lastActiveTimestamp)
    }

    // --- conflict resolution (SCRUM-98) --------------------------------------

    @Test
    fun `merge takes the larger of every cumulative field`() {
        val local = UserState(
            userId = USER,
            currentStreak = 2,
            longestStreak = 8,
            accumulatedXp = 900,
            currentLevel = 2,
            totalCo2Saved = 4.0,
            totalWaterSaved = 30.0,
            lastActiveTimestamp = 2_000L,
        )
        val remote = UserState(
            userId = USER,
            currentStreak = 5,
            longestStreak = 6,
            accumulatedXp = 1_200,
            currentLevel = 3,
            totalCo2Saved = 1.5,
            totalWaterSaved = 60.0,
            lastActiveTimestamp = 5_000L,
        )

        val merged = local.mergedWith(remote)

        assertEquals(5, merged.currentStreak)
        assertEquals(8, merged.longestStreak)
        assertEquals(1_200, merged.accumulatedXp)
        assertEquals(4.0, merged.totalCo2Saved, TOLERANCE)
        assertEquals(60.0, merged.totalWaterSaved, TOLERANCE)
        assertEquals(5_000L, merged.lastActiveTimestamp)
    }

    @Test
    fun `merge recomputes the level so it can never disagree with xp`() {
        val local = UserState(userId = USER, accumulatedXp = 400, currentLevel = 1)
        val remote = UserState(userId = USER, accumulatedXp = 1_100, currentLevel = 99)

        val merged = local.mergedWith(remote)

        assertEquals(1_100, merged.accumulatedXp)
        assertEquals(UserState.levelFor(1_100), merged.currentLevel)
        assertEquals(GamificationTier.SUSTAINABILITY_CHAMPION.level, merged.currentLevel)
    }

    @Test
    fun `merge keeps the longest streak either device reached`() {
        val local = UserState(userId = USER, currentStreak = 1, longestStreak = 3)
        val remote = UserState(userId = USER, currentStreak = 7, longestStreak = 7)

        assertEquals(7, local.mergedWith(remote).longestStreak)
    }

    /**
     * Whichever device syncs second must reach the same answer, otherwise the
     * profile depends on the order two phones happened to find a network.
     */
    @Test
    fun `merge does not depend on which side is local`() {
        val a = UserState(
            userId = USER,
            currentStreak = 2,
            longestStreak = 8,
            accumulatedXp = 900,
            currentLevel = 2,
            totalCo2Saved = 4.0,
            totalWaterSaved = 30.0,
            lastActiveTimestamp = 2_000L,
        )
        val b = UserState(
            userId = USER,
            currentStreak = 5,
            longestStreak = 6,
            accumulatedXp = 1_200,
            currentLevel = 3,
            totalCo2Saved = 1.5,
            totalWaterSaved = 60.0,
            lastActiveTimestamp = 5_000L,
        )

        assertEquals(a.mergedWith(b), b.mergedWith(a))
    }

    /**
     * Merging is idempotent: re-running a sync against the same cloud copy must
     * not grow any number, which is what makes an at-least-once worker safe.
     */
    @Test
    fun `merge is idempotent`() {
        val local = UserState(userId = USER, currentStreak = 3, longestStreak = 4, accumulatedXp = 250)
        val remote = UserState(userId = USER, currentStreak = 1, longestStreak = 9, accumulatedXp = 100)

        val once = local.mergedWith(remote)

        assertEquals(once, once.mergedWith(remote))
        assertTrue(once.accumulatedXp >= local.accumulatedXp)
    }

    // --- absorbing a guest ----------------------------------------------------

    /** A guest's scans are nobody else's, so unlike a merge the totals add up. */
    @Test
    fun `absorbing a guest adds its xp and impact and recomputes the level`() {
        val account = UserState(userId = USER, accumulatedXp = 900, totalCo2Saved = 2.0, totalWaterSaved = 30.0)
        val guest = UserState(userId = "guest-1", accumulatedXp = 400, totalCo2Saved = 0.5, totalWaterSaved = 4.0)

        val absorbed = account.absorbing(guest)

        assertEquals(USER, absorbed.userId)
        assertEquals(1_300, absorbed.accumulatedXp)
        assertEquals(UserState.levelFor(1_300), absorbed.currentLevel)
        assertEquals(2.5, absorbed.totalCo2Saved, TOLERANCE)
        assertEquals(34.0, absorbed.totalWaterSaved, TOLERANCE)
    }

    @Test
    fun `absorbing a guest keeps the run that was touched last`() {
        val account = UserState(userId = USER, currentStreak = 12, longestStreak = 12, lastActiveTimestamp = 1_000)
        val guest = UserState(userId = "guest-1", currentStreak = 2, longestStreak = 3, lastActiveTimestamp = 9_000)

        val absorbed = account.absorbing(guest)

        // The account's 12 days ended before the guest's run began: showing 12
        // with the guest's timestamp would revive a streak that is over.
        assertEquals(2, absorbed.currentStreak)
        assertEquals(9_000, absorbed.lastActiveTimestamp)
        assertEquals(12, absorbed.longestStreak)
    }

    @Test
    fun `absorbing a guest that was used earlier leaves the account's run alone`() {
        val account = UserState(userId = USER, currentStreak = 4, longestStreak = 4, lastActiveTimestamp = 9_000)
        val guest = UserState(userId = "guest-1", currentStreak = 7, longestStreak = 7, lastActiveTimestamp = 1_000)

        val absorbed = account.absorbing(guest)

        assertEquals(4, absorbed.currentStreak)
        assertEquals(9_000, absorbed.lastActiveTimestamp)
        assertEquals(7, absorbed.longestStreak)
    }

    private companion object {
        const val USER = "uid-1"
        const val TOLERANCE = 1e-9
    }
}
