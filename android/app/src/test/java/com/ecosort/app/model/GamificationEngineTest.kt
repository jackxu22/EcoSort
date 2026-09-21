package com.ecosort.app.model

import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The gamification numerical engine in one suite (SCRUM-53, SCRUM-62, SCRUM-63):
 * the streak rule across day boundaries and timezone jumps, the tiered level
 * ladder, the XP weights, and the EPA 2023 impact conversions.
 *
 * Every rule here produces a number a user can check against their own behaviour
 * -- a badge that says four days, a bar that says one scan short, a dashboard that
 * says one tree. So each case is pinned to an explicit instant and an explicit
 * zone instead of `ZoneId.systemDefault()` or `System.currentTimeMillis()`: a
 * suite whose streak assertions depend on where CI happens to run is a suite that
 * fails on somebody else's machine for a reason nobody can reproduce.
 *
 * [UserStateTest] covers the same rules from the profile's point of view (folding,
 * merging, conflict resolution); this file covers them from the engine's, and is
 * the one that pins the published constants.
 */
class GamificationEngineTest {

    // --- fixtures -------------------------------------------------------------

    /** UTC+8 with no DST: the app's target market, and the zone the ledger uses. */
    private val kualaLumpur: ZoneId = ZoneId.of("Asia/Kuala_Lumpur")

    /**
     * Fixed offsets rather than named zones, because the shift test is about the
     * offsets themselves: a named zone would drag in DST rules that have nothing
     * to do with what is being asserted.
     */
    private val gmtPlus8: ZoneId = ZoneOffset.ofHours(8)
    private val gmtMinus5: ZoneId = ZoneOffset.ofHours(-5)

    private fun profile(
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

    private fun at(zone: ZoneId, day: Int, hour: Int, minute: Int = 0): Long =
        ZonedDateTime.of(2026, 3, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    // --- streak: day boundaries (SCRUM-53) ------------------------------------

    /**
     * Two minutes apart in absolute time, one calendar day apart on the wall
     * clock. A rule built on "24 hours since the last scan" reports this as the
     * same day and silently costs the user a streak they earned, which is why the
     * engine compares dates in a zone rather than subtracting milliseconds.
     */
    @Test
    fun `a scan at 23-59 and one at 00-01 are consecutive streak days`() {
        val beforeMidnight = at(kualaLumpur, day = 10, hour = 23, minute = 59)
        val afterMidnight = at(kualaLumpur, day = 11, hour = 0, minute = 1)

        val after = profile(streak = 4, longest = 4, lastActive = beforeMidnight)
            .afterScan(WasteCategory.PLASTIC, correctness = null, nowEpochMs = afterMidnight, kualaLumpur)

        // The two instants really are minutes apart, so what follows is about the
        // calendar and cannot be an artefact of elapsed time.
        assertEquals(2 * 60_000L, afterMidnight - beforeMidnight)
        assertEquals(5, after.currentStreak)
        assertEquals(5, after.longestStreak)
    }

    /** The other side of the same coin: one day, many scans, one streak day. */
    @Test
    fun `an afternoon of scanning is still a single streak day`() {
        var state = profile(lastActive = at(kualaLumpur, day = 10, hour = 14))
        repeat(4) {
            state = state.afterScan(WasteCategory.GLASS, null, at(kualaLumpur, day = 10, hour = 15) + it, kualaLumpur)
        }

        assertEquals(1, state.currentStreak)
        assertEquals(4 * UserState.XP_PER_SCAN, state.accumulatedXp)
    }

    /**
     * One skipped day is already a break. The run restarts at 1 rather than
     * continuing, and the record survives -- the number the profile screen shows
     * as "best ever" is a history, not a live counter.
     */
    @Test
    fun `two days of inactivity reset the streak and keep the record`() {
        val after = profile(streak = 6, longest = 9, lastActive = at(kualaLumpur, day = 10, hour = 12))
            .afterScan(WasteCategory.PAPER, null, nowEpochMs = at(kualaLumpur, day = 12, hour = 9), kualaLumpur)

        assertEquals(1, after.currentStreak)
        assertEquals(9, after.longestStreak)
    }

    /** A longer gap must behave identically: the rule is a threshold, not a ladder. */
    @Test
    fun `a week of inactivity also restarts at one`() {
        val after = profile(streak = 12, longest = 12, lastActive = at(kualaLumpur, day = 1, hour = 8))
            .afterScan(WasteCategory.ORGANIC, null, nowEpochMs = at(kualaLumpur, day = 19, hour = 22), kualaLumpur)

        assertEquals(1, after.currentStreak)
        assertEquals(12, after.longestStreak)
    }

    /** Yesterday counts, so the streak is alive until the second missed day. */
    @Test
    fun `scanning yesterday keeps the run going`() {
        val after = profile(streak = 4, longest = 4, lastActive = at(kualaLumpur, day = 10, hour = 23))
            .afterScan(WasteCategory.METAL, null, nowEpochMs = at(kualaLumpur, day = 11, hour = 0), kualaLumpur)

        assertEquals(5, after.currentStreak)
    }

    // --- streak: the read-time grace check ------------------------------------

    /**
     * The stored column only moves when a scan does, so on its own it would keep
     * claiming a run the user has already lost. [UserState.effectiveStreak] is the
     * read-time half of the grace period: today and yesterday are still alive.
     */
    @Test
    fun `the stored streak stays on screen through today and yesterday`() {
        val state = profile(streak = 5, longest = 5, lastActive = at(kualaLumpur, day = 10, hour = 20))

        assertEquals(5, state.effectiveStreak(at(kualaLumpur, day = 10, hour = 23), kualaLumpur))
        assertEquals(5, state.effectiveStreak(at(kualaLumpur, day = 11, hour = 0, minute = 1), kualaLumpur))
        assertEquals(5, state.effectiveStreak(at(kualaLumpur, day = 11, hour = 23), kualaLumpur))
    }

    /**
     * From the second calendar day without a scan the badge reads zero, and the
     * next scan starts a fresh run at 1 -- the same rule seen from the two ends,
     * which is why showing `0` and earning `1` never contradict each other.
     */
    @Test
    fun `the streak reads zero from the second missed day onwards`() {
        val state = profile(streak = 5, longest = 5, lastActive = at(kualaLumpur, day = 10, hour = 20))
        val thirdDay = at(kualaLumpur, day = 12, hour = 8)

        assertEquals(0, state.effectiveStreak(thirdDay, kualaLumpur))
        assertEquals(0, state.effectiveStreak(at(kualaLumpur, day = 19, hour = 12), kualaLumpur))
        assertEquals(1, state.afterScan(WasteCategory.PLASTIC, null, thirdDay, kualaLumpur).currentStreak)
    }

    /** A profile nobody has scanned against has no streak to expire. */
    @Test
    fun `an unused profile reads as no streak rather than an expired one`() {
        val fresh = profile()

        assertEquals(0, fresh.currentStreak)
        assertEquals(0, fresh.effectiveStreak(at(kualaLumpur, day = 10, hour = 9), kualaLumpur))
        assertEquals(1, fresh.afterScan(WasteCategory.PLASTIC, null, at(kualaLumpur, day = 10, hour = 9), kualaLumpur).currentStreak)
    }

    /**
     * A device clock corrected backwards must not read as months of inactivity.
     * Punishing a user for their own phone's timezone fix is not a behaviour worth
     * designing in, on the write side or the read side.
     */
    @Test
    fun `a timestamp in the future neither breaks the run nor expires it`() {
        val state = profile(streak = 3, longest = 5, lastActive = at(kualaLumpur, day = 12, hour = 10))

        assertEquals(3, state.effectiveStreak(at(kualaLumpur, day = 11, hour = 9), kualaLumpur))
        assertEquals(3, state.afterScan(WasteCategory.GLASS, null, at(kualaLumpur, day = 11, hour = 9), kualaLumpur).currentStreak)
    }

    // --- streak: timezone jumps ------------------------------------------------

    /**
     * Flying east to west. The traveller scans at 14:00 in GMT+8, lands, and scans
     * again at 14:00 in GMT-5 -- thirteen hours later in absolute time, but still
     * the *same local day* once they are living under the new offset.
     *
     * Judged in the arrival zone the run holds: it neither breaks (which is what a
     * "same zone forever" rule does when the local date steps backwards) nor hands
     * out a free extra day. Judged in the departure zone the very same two instants
     * are consecutive days, which is the point -- the answer belongs to the zone the
     * user is in, not to the epoch difference.
     */
    @Test
    fun `switching from GMT+8 to GMT-5 on the same day keeps the streak intact`() {
        val departure = ZonedDateTime.of(2026, 3, 10, 14, 0, 0, 0, gmtPlus8).toInstant().toEpochMilli()
        val arrival = ZonedDateTime.of(2026, 3, 10, 14, 0, 0, 0, gmtMinus5).toInstant().toEpochMilli()
        val atHome = profile(streak = 4, longest = 4, lastActive = departure)

        val landed = atHome.afterScan(WasteCategory.METAL, null, arrival, gmtMinus5)
        assertEquals(4, landed.currentStreak)
        assertNotEquals(1, landed.currentStreak)
        assertEquals(4, landed.effectiveStreak(arrival, gmtMinus5))

        // The same pair of instants, judged at home, is the next day.
        assertEquals(5, atHome.afterScan(WasteCategory.METAL, null, arrival, gmtPlus8).currentStreak)

        // And the following local morning in the new zone extends the run once.
        val nextMorning = ZonedDateTime.of(2026, 3, 11, 9, 0, 0, 0, gmtMinus5).toInstant().toEpochMilli()
        assertEquals(5, landed.afterScan(WasteCategory.METAL, null, nextMorning, gmtMinus5).currentStreak)
        assertEquals(4, landed.effectiveStreak(nextMorning, gmtMinus5))
    }

    /**
     * The mirror image. Flying west to east moves the local calendar forward, and
     * once a local day has passed with no scan in it the run is legitimately over:
     * the engine reports a restart in the arrival zone, while the zone the user
     * left would have called the very same two instants consecutive days.
     */
    @Test
    fun `an eastward jump that skips a local day ends the run`() {
        val departure = ZonedDateTime.of(2026, 3, 10, 10, 0, 0, 0, gmtMinus5).toInstant().toEpochMilli()
        val arrival = ZonedDateTime.of(2026, 3, 12, 9, 0, 0, 0, gmtPlus8).toInstant().toEpochMilli()

        val after = profile(streak = 4, longest = 4, lastActive = departure)
            .afterScan(WasteCategory.PAPER, null, arrival, gmtPlus8)

        assertEquals(1, after.currentStreak)
        assertEquals(4, after.longestStreak)
        assertEquals(0, profile(streak = 4, lastActive = departure).effectiveStreak(arrival, gmtPlus8))

        // Same instants, departure zone: the 11th was a day the traveller lived
        // through, so there the run continues.
        assertEquals(
            5,
            profile(streak = 4, longest = 4, lastActive = departure)
                .afterScan(WasteCategory.PAPER, null, arrival, gmtMinus5)
                .currentStreak,
        )
    }

    // --- XP weights (SCRUM-53) --------------------------------------------------

    @Test
    fun `a quick scan is worth ten and a correct guess twenty on top`() {
        assertEquals(10, UserState.XP_PER_SCAN)
        assertEquals(20, UserState.XP_PER_CORRECT_ANSWER)

        val now = at(kualaLumpur, day = 10, hour = 9)
        assertEquals(10, profile().afterScan(WasteCategory.PLASTIC, null, now, kualaLumpur).accumulatedXp)
        assertEquals(30, profile().afterScan(WasteCategory.PLASTIC, true, now, kualaLumpur).accumulatedXp)
        // A wrong guess still earns the scan; only the bonus is withheld.
        assertEquals(10, profile().afterScan(WasteCategory.PLASTIC, false, now, kualaLumpur).accumulatedXp)
    }

    // --- level ladder (SCRUM-62) --------------------------------------------------

    /** The published boundaries, asserted on both sides of every promotion. */
    @Test
    fun `each tier promotes on the xp after its boundary`() {
        assertEquals(1, UserState.levelFor(0))
        assertEquals(1, UserState.levelFor(100))
        assertEquals(2, UserState.levelFor(101))
        assertEquals(2, UserState.levelFor(300))
        assertEquals(3, UserState.levelFor(301))
        assertEquals(3, UserState.levelFor(700))
        assertEquals(4, UserState.levelFor(701))
        assertEquals(4, UserState.levelFor(1500))
        assertEquals(5, UserState.levelFor(1501))
        assertEquals(5, UserState.levelFor(Int.MAX_VALUE))
    }

    /** The titles the ladder publishes, rung by rung. */
    @Test
    fun `the tiers carry the level numbers and bands they were specced with`() {
        assertEquals(
            listOf(1, 2, 3, 4, 5),
            GamificationTier.entries.map { it.level },
        )
        assertEquals(
            listOf(0, 101, 301, 701, 1_501),
            GamificationTier.entries.map { it.minXp },
        )
        assertEquals(
            listOf(100, 300, 700, 1_500, Int.MAX_VALUE),
            GamificationTier.entries.map { it.maxXp },
        )
    }

    /**
     * The bands have to tile the number line. A gap would leave an XP total with no
     * tier, and an overlap would leave one with two -- either would make
     * [GamificationTier.forXp] depend on the order the enum happens to declare.
     */
    @Test
    fun `the tier bands are contiguous ascending and round trip`() {
        GamificationTier.entries.forEachIndexed { index, tier ->
            assertEquals(index + 1, tier.level)
            assertTrue(tier.minXp <= tier.maxXp)
            if (index > 0) {
                assertEquals(GamificationTier.entries[index - 1].maxXp + 1, tier.minXp)
            }
            assertEquals(tier, GamificationTier.forLevel(tier.level))
            assertEquals(tier, GamificationTier.forXp(tier.minXp))
            assertEquals(tier, GamificationTier.forXp(tier.maxXp))
        }
    }

    /** A scan that crosses a boundary has to move the stored level with it. */
    @Test
    fun `a scan that crosses a boundary carries the level column along`() {
        val promoted = profile(xp = GamificationTier.WASTE_WARRIOR.maxXp - UserState.XP_PER_SCAN + 1)
            .afterScan(WasteCategory.METAL, null, at(kualaLumpur, day = 10, hour = 9), kualaLumpur)

        assertEquals(GamificationTier.SUSTAINABILITY_CHAMPION.minXp, promoted.accumulatedXp)
        assertEquals(4, promoted.currentLevel)
        assertEquals(4, promoted.tier.level)
        assertEquals(0, promoted.xpIntoCurrentLevel)
        assertEquals(GamificationTier.SUSTAINABILITY_CHAMPION.xpSpan, promoted.xpToNextLevel)
    }

    /** The bar fills as XP accrues inside a tier and empties on promotion. */
    @Test
    fun `progress tracks the position inside the current tier`() {
        val halfway = profile(xp = 701 + 400)

        assertEquals(GamificationTier.SUSTAINABILITY_CHAMPION, halfway.tier)
        assertEquals(400, halfway.xpIntoCurrentLevel)
        assertEquals(400, halfway.xpToNextLevel)
        assertEquals(0.5f, halfway.levelProgress, TOLERANCE_FLOAT)
        assertEquals(0f, profile(xp = 701).levelProgress, TOLERANCE_FLOAT)
        assertEquals(1f, profile(xp = GamificationTier.GREEN_MASTER.minXp).levelProgress, TOLERANCE_FLOAT)
    }

    /**
     * A row written by an older build carries a level computed on the old linear
     * ladder. Reads derive the tier from XP rather than trusting that column, so
     * the schema can stay at v3 and the ladder can still be retuned underneath it.
     */
    @Test
    fun `a stale stored level is corrected on read`() {
        val stale = UserState(userId = USER, accumulatedXp = 1_100, currentLevel = 3)

        assertEquals(GamificationTier.SUSTAINABILITY_CHAMPION, stale.tier)
        assertEquals(4, stale.tier.level)
    }

    // --- EPA impact translation (SCRUM-63) --------------------------------------

    /** The headline equivalence: one seedling grown ten years sequesters 0.060 t. */
    @Test
    fun `sixty kilograms of avoided co2 is exactly one tree seedling`() {
        assertEquals(60.0, ImpactFactors.CO2_PER_TREE_SEEDLING_KG, TOLERANCE)
        assertEquals(1.0, ImpactFactors.treeSeedlings(60.0), 0.0)
        assertEquals(0.0, ImpactFactors.treeSeedlings(0.0), 0.0)
        assertEquals(0.5, ImpactFactors.treeSeedlings(30.0), TOLERANCE)
        assertEquals(10.0, ImpactFactors.treeSeedlings(600.0), TOLERANCE)
    }

    /** The per-item table the ticket pins, so a retune cannot land silently. */
    @Test
    fun `the per item factors match the published table`() {
        assertEquals(0.030, ImpactFactors.co2Kg(WasteCategory.PLASTIC), TOLERANCE)
        assertEquals(0.135, ImpactFactors.co2Kg(WasteCategory.PAPER), TOLERANCE)
        assertEquals(0.120, ImpactFactors.co2Kg(WasteCategory.METAL), TOLERANCE)
        assertEquals(0.120, ImpactFactors.co2Kg(WasteCategory.GLASS), TOLERANCE)
        assertEquals(0.050, ImpactFactors.co2Kg(WasteCategory.ORGANIC), TOLERANCE)
        assertEquals(0.0, ImpactFactors.co2Kg(WasteCategory.UNKNOWN), TOLERANCE)

        assertEquals(1.2, ImpactFactors.waterLitres(WasteCategory.PLASTIC), TOLERANCE)
        assertEquals(6.0, ImpactFactors.waterLitres(WasteCategory.PAPER), TOLERANCE)
        assertEquals(3.0, ImpactFactors.waterLitres(WasteCategory.METAL), TOLERANCE)
        assertEquals(12.0, ImpactFactors.waterLitres(WasteCategory.GLASS), TOLERANCE)
        assertEquals(2.0, ImpactFactors.waterLitres(WasteCategory.ORGANIC), TOLERANCE)
        assertEquals(0.0, ImpactFactors.waterLitres(WasteCategory.UNKNOWN), TOLERANCE)
    }

    /**
     * Trees saved is a projection of the CO2 column, never a second store: the
     * eight columns the entity has are enough to answer every question the EPA
     * translator asks, which is what keeps the schema at v3.
     */
    @Test
    fun `trees saved is derived from the stored co2 total`() {
        val stored = UserState(
            userId = USER,
            currentStreak = 3,
            longestStreak = 7,
            accumulatedXp = 1_100,
            currentLevel = 4,
            totalCo2Saved = 90.0,
            totalWaterSaved = 18.0,
            lastActiveTimestamp = 1_000L,
        )

        assertEquals(1.5, stored.totalTreesSaved, TOLERANCE)
        // Linear in the CO2 total, so doubling one doubles the other.
        assertEquals(3.0, stored.copy(totalCo2Saved = 180.0).totalTreesSaved, TOLERANCE)
        assertEquals(0.0, stored.copy(totalCo2Saved = 0.0).totalTreesSaved, TOLERANCE)
    }

    /**
     * The whole chain in one go: 500 aluminium cans at 0.120 kg each is 60 kg of
     * avoided CO2, which is exactly the one-seedling equivalence the dashboard
     * headlines. Accumulated in doubles rather than multiplied, so the tolerance
     * is wider than the pure-conversion case above.
     */
    @Test
    fun `a lifetime of scans converts to seedlings through the same path`() {
        val morning = at(kualaLumpur, day = 10, hour = 9)
        var state = profile()
        repeat(500) { index ->
            state = state.afterScan(WasteCategory.METAL, null, morning + index, kualaLumpur)
        }

        assertEquals(60.0, state.totalCo2Saved, ACCUMULATION_TOLERANCE)
        assertEquals(1.0, state.totalTreesSaved, ACCUMULATION_TOLERANCE)
        assertEquals(1_500.0, state.totalWaterSaved, ACCUMULATION_TOLERANCE)
        // 500 scans at 10 XP is the whole Waste Warrior tier and half of the next.
        assertEquals(5_000, state.accumulatedXp)
        assertEquals(GamificationTier.GREEN_MASTER, state.tier)
    }

    // --- backward compatibility --------------------------------------------------

    /**
     * The sync engine's contract, restated against the new ladder: merging stays
     * monotonic (no number ever goes down), commutative (whichever device syncs
     * second reaches the same profile) and idempotent (an at-least-once worker can
     * re-run a pass safely).
     */
    @Test
    fun `merging stays monotonic commutative and idempotent`() {
        val local = profile(streak = 2, longest = 8, xp = 900, lastActive = 2_000L)
        val remote = profile(streak = 5, longest = 6, xp = 1_200, lastActive = 5_000L)

        val merged = local.mergedWith(remote)

        assertEquals(remote.mergedWith(local), merged)
        assertEquals(merged, merged.mergedWith(remote))
        assertEquals(merged, merged.mergedWith(local))
        assertTrue(merged.accumulatedXp >= local.accumulatedXp)
        assertTrue(merged.accumulatedXp >= remote.accumulatedXp)
        assertTrue(merged.longestStreak >= local.longestStreak)
        assertTrue(merged.longestStreak >= remote.longestStreak)
        // The level is recomputed from the merged XP rather than maxed, so the two
        // can never disagree -- and it is recomputed on the tier ladder.
        assertEquals(UserState.levelFor(merged.accumulatedXp), merged.currentLevel)
        assertEquals(GamificationTier.SUSTAINABILITY_CHAMPION, merged.tier)
    }

    /** Merging a profile with itself is a no-op, which is what makes a retry safe. */
    @Test
    fun `merging a profile with itself changes nothing`() {
        val state = profile(streak = 4, longest = 9, xp = 1_234, lastActive = 7_000L)
            .afterScan(WasteCategory.GLASS, true, at(kualaLumpur, day = 10, hour = 9), kualaLumpur)

        assertEquals(state, state.mergedWith(state))
    }

    private companion object {
        const val USER = "uid-1"
        const val TOLERANCE = 1e-9
        const val TOLERANCE_FLOAT = 1e-6f

        /** Wide enough for 500 accumulated doubles, tight enough to catch a wrong factor. */
        const val ACCUMULATION_TOLERANCE = 1e-6
    }
}
