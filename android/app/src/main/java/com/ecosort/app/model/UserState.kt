package com.ecosort.app.model

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * The gamification + impact profile for one user, mirrored locally in
 * `user_state` and in Firestore at `users/{uid}/profile/state`.
 *
 * Room is the source of truth while the app runs; the cloud copy exists so a
 * second device or a reinstall can recover the profile. That is why every
 * field here is a **lifetime cumulative** value: cumulative values can be
 * reconciled with `max` ([mergedWith]) without either device having to know
 * what the other already counted, which a delta-based field could never do.
 *
 * The columns are the eight the schema stores. Everything a screen renders on
 * top of them -- the tier title, the progress-bar fill, the tree-seedling
 * equivalent, whether the streak is still alive *today* -- is derived here as a
 * pure function, so a rule has one home and a retune cannot leave a stored copy
 * behind. Nothing derived is persisted, which is what keeps the schema at v3
 * while the gamification rules move underneath it.
 */
data class UserState(
    /** Firebase UID when signed in, or the device-local guest id. */
    val userId: String,
    val currentStreak: Int = 0,
    val longestStreak: Int = 0,
    val accumulatedXp: Int = 0,
    /** Derived from [accumulatedXp] via [levelFor]; stored so reads never recompute it. */
    val currentLevel: Int = 1,
    val totalCo2Saved: Double = 0.0,
    val totalWaterSaved: Double = 0.0,
    /** Epoch millis of the last scan; `0` until the profile has been used. */
    val lastActiveTimestamp: Long = 0L,
) {

    /**
     * The rung [accumulatedXp] currently sits on.
     *
     * Derived from XP rather than read from [currentLevel]: the stored column is
     * only rewritten when a scan or a sync lands, so a profile persisted under an
     * older ladder would keep its stale number forever if the UI trusted it.
     * Going through XP makes the ladder self-healing on read.
     */
    val tier: GamificationTier get() = GamificationTier.forXp(accumulatedXp)

    /** XP already earned inside [tier], i.e. the progress bar's numerator. */
    val xpIntoCurrentLevel: Int get() = tier.xpInto(accumulatedXp)

    /**
     * XP still missing before the next tier. `0` at [GamificationTier.GREEN_MASTER],
     * where it means "there is no next rung" rather than "one scan away" --
     * callers check [isMaxLevel] before printing it as a countdown.
     */
    val xpToNextLevel: Int get() = tier.xpToNextTier(accumulatedXp)

    /** Progress-bar fill for [tier] in `0f..1f`; always `1f` at the top tier. */
    val levelProgress: Float get() = tier.progress(accumulatedXp)

    /** True once the ladder runs out, so the UI can stop promising a next level. */
    val isMaxLevel: Boolean get() = tier.isMaxTier

    /**
     * Lifetime tree-seedling equivalent of [totalCo2Saved] (EPA 2023: one
     * seedling grown ten years sequesters 60 kg CO2e).
     *
     * Not a column. It is a pure function of a number that *is* stored, so
     * persisting it too would be a second copy free to disagree with the first
     * -- and would have needed a schema migration to add.
     */
    val totalTreesSaved: Double get() = ImpactFactors.treeSeedlings(totalCo2Saved)

    /**
     * Folds one saved scan into the profile: XP, level, lifetime impact and the
     * daily streak.
     *
     * [nowEpochMs] is supplied rather than read from the system clock so the
     * streak rules stay testable across day boundaries; callers pass the moment
     * the scan was persisted. [zone] decides what "yesterday" means, and must
     * be the user's zone for the streak to match what they see on screen.
     */
    fun afterScan(
        category: WasteCategory,
        correctness: Boolean?,
        nowEpochMs: Long,
        zone: ZoneId,
    ): UserState {
        val xp = accumulatedXp + XP_PER_SCAN +
            if (correctness == true) XP_PER_CORRECT_ANSWER else 0
        val streak = streakAfter(lastActiveTimestamp, currentStreak, nowEpochMs, zone)
        return copy(
            currentStreak = streak,
            longestStreak = maxOf(longestStreak, streak),
            accumulatedXp = xp,
            currentLevel = levelFor(xp),
            totalCo2Saved = totalCo2Saved + ImpactFactors.co2Kg(category),
            totalWaterSaved = totalWaterSaved + ImpactFactors.waterLitres(category),
            lastActiveTimestamp = nowEpochMs,
        )
    }

    /**
     * Reverses [afterScan] for the same scan (WBS 2.4.2's 5-second undo).
     *
     * XP and lifetime impact are simple running totals -- [afterScan] only
     * ever adds to them -- so subtracting the exact amount that call added is
     * correct no matter what else has landed on the profile since. [mergedWith]
     * needs `max` because two devices don't know each other's order; this
     * needs nothing like that, because it is undoing one specific addition.
     *
     * The streak fields are different: [streakAfter] is a state machine keyed
     * on calendar days, not a running total, so there is no delta to subtract.
     * [previousStreak], [previousLongestStreak] and [previousLastActiveTimestamp]
     * restore exactly what those three fields were the instant before this
     * scan ran. That is only sound for a same-day, few-seconds-later undo --
     * the only kind the app offers -- because the streak can change on at most
     * the *first* scan of a new calendar day: nothing else could also have
     * changed it inside a five-second window, and every scan after the first
     * on a given day already leaves these three fields untouched regardless of
     * what order the scans landed in.
     *
     * That restoration is guarded, not unconditional: it only happens when
     * [lastActiveTimestamp] on `this` (the *current* profile) still equals
     * [scanCapturedAtEpochMs] -- the undone scan's own timestamp. That equality
     * holds exactly when nothing has touched the profile since this scan, and
     * fails the instant a later scan has, because that later scan would have
     * overwritten [lastActiveTimestamp] with its own. When it fails, the three
     * streak fields are left exactly as they are: some other, still-standing
     * scan is now the reason they hold what they hold, and this undo must not
     * take credit -- or blame -- for that. The cost of that caution is narrow:
     * if this scan was itself the one that crossed a day boundary, and a second
     * scan landed on the same new day before the undo, the streak increment
     * stays credited a little longer than strictly earned. That is a smaller
     * and safer defect than erasing a later scan's legitimate activity, which
     * is what restoring the snapshot unconditionally would do.
     */
    fun afterUndoingScan(
        category: WasteCategory,
        correctness: Boolean?,
        scanCapturedAtEpochMs: Long,
        previousStreak: Int,
        previousLongestStreak: Int,
        previousLastActiveTimestamp: Long,
    ): UserState {
        val xp = accumulatedXp - XP_PER_SCAN -
            if (correctness == true) XP_PER_CORRECT_ANSWER else 0
        val noLaterScanHasLanded = lastActiveTimestamp == scanCapturedAtEpochMs
        return copy(
            currentStreak = if (noLaterScanHasLanded) previousStreak else currentStreak,
            longestStreak = if (noLaterScanHasLanded) previousLongestStreak else longestStreak,
            accumulatedXp = xp,
            currentLevel = levelFor(xp),
            totalCo2Saved = totalCo2Saved - ImpactFactors.co2Kg(category),
            totalWaterSaved = totalWaterSaved - ImpactFactors.waterLitres(category),
            lastActiveTimestamp = if (noLaterScanHasLanded) previousLastActiveTimestamp else lastActiveTimestamp,
        )
    }

    /**
     * Reconciles this local profile with the copy pulled from Firestore.
     *
     * Every field is resolved by maximum: the same scan cannot be counted twice
     * (both devices derive their totals from the same monotonic accumulation),
     * while a device that was offline for a week still contributes the streak
     * and XP it earned. [currentLevel] is *recomputed* from the merged XP
     * instead of taking the higher of the two -- [levelFor] is monotonic, so
     * the result is the same number, and it keeps level and XP from ever
     * disagreeing after a merge.
     */
    fun mergedWith(other: UserState): UserState {
        require(other.userId == userId) {
            "Cannot merge profiles of different users: $userId vs ${other.userId}"
        }
        val xp = maxOf(accumulatedXp, other.accumulatedXp)
        val streak = maxOf(currentStreak, other.currentStreak)
        return copy(
            currentStreak = streak,
            longestStreak = maxOf(longestStreak, other.longestStreak, streak),
            accumulatedXp = xp,
            currentLevel = levelFor(xp),
            totalCo2Saved = maxOf(totalCo2Saved, other.totalCo2Saved),
            totalWaterSaved = maxOf(totalWaterSaved, other.totalWaterSaved),
            lastActiveTimestamp = maxOf(lastActiveTimestamp, other.lastActiveTimestamp),
        )
    }

    /**
     * Takes over what [guest] earned on this device before its owner signed in
     * to this account.
     *
     * The opposite arithmetic to [mergedWith], because it answers the opposite
     * question. Two copies of *one* profile share most of their scans, so they
     * are reconciled by maximum; a guest profile and an account profile share
     * none -- every scan was filed under exactly one of them -- so XP and
     * lifetime impact are **added**.
     *
     * The streak cannot be added: it counts calendar days, and the two runs may
     * cover the same ones. The run that was touched last is the one still
     * alive, so it is the one kept, together with its timestamp -- taking the
     * longer run instead would let a streak that ended a month ago be shown as
     * current because the guest scanned this morning. [longestStreak] is a
     * record, so the higher of the two stands.
     */
    fun absorbing(guest: UserState): UserState {
        val xp = accumulatedXp + guest.accumulatedXp
        val latest = if (guest.lastActiveTimestamp > lastActiveTimestamp) guest else this
        return copy(
            currentStreak = latest.currentStreak,
            longestStreak = maxOf(longestStreak, guest.longestStreak),
            accumulatedXp = xp,
            currentLevel = levelFor(xp),
            totalCo2Saved = totalCo2Saved + guest.totalCo2Saved,
            totalWaterSaved = totalWaterSaved + guest.totalWaterSaved,
            lastActiveTimestamp = latest.lastActiveTimestamp,
        )
    }

    /**
     * The streak as it should be shown *right now*, which is not always the
     * stored [currentStreak] (SCRUM-53).
     *
     * The column is only rewritten when a scan lands, so a profile untouched
     * for a week still carries the run it ended on. Printing that number would
     * be a claim the user can check against a calendar and find false. This is
     * the read-time half of the grace period: activity today or yesterday keeps
     * the streak on screen, and from the second calendar day without a scan the
     * badge reads `0` -- one day of grace for somebody who has not opened the
     * app yet this evening, then honest.
     *
     * It does not write anything. The stored run survives until the next scan,
     * where [streakAfter] decides whether that scan continues it or starts a
     * fresh one; showing `0` here and `1` there is the same rule read from the
     * two ends.
     *
     * A timestamp in the future (a clock corrected backwards after a long
     * flight) reports the stored run rather than zeroing it, matching the
     * write-time rule's refusal to punish a user for their own device.
     */
    fun effectiveStreak(nowEpochMs: Long, zone: ZoneId): Int {
        if (lastActiveTimestamp <= 0L) return currentStreak
        val today = Instant.ofEpochMilli(nowEpochMs).atZone(zone).toLocalDate()
        val lastActiveDay = Instant.ofEpochMilli(lastActiveTimestamp).atZone(zone).toLocalDate()
        // Calendar days, not elapsed hours: a scan at 23:59 and one at 00:01 are
        // one day apart however few minutes separate them, and in [zone] rather
        // than UTC so the boundary is the user's own midnight.
        val daysInactive = ChronoUnit.DAYS.between(lastActiveDay, today)
        return if (daysInactive > STREAK_GRACE_DAYS) 0 else currentStreak
    }

    companion object {

        /** XP for saving any scan, Quick or Learn Mode. */
        const val XP_PER_SCAN = 10

        /**
         * Bonus XP for a correct Learn Mode answer, on top of [XP_PER_SCAN], so
         * a correct quiz scan is worth `10 + 20 = 30`.
         *
         * Weighted double the scan because a guess is an act of recall and a
         * detection is an act of pointing: the mode that teaches has to be the
         * mode that pays better, or the tab nobody visits is the one worth more.
         */
        const val XP_PER_CORRECT_ANSWER = 20

        /**
         * Calendar days of inactivity the streak survives on screen before
         * [effectiveStreak] reports it as gone. One day, so a user who scanned
         * yesterday evening has until midnight tonight to keep the run.
         */
        const val STREAK_GRACE_DAYS = 1L

        fun empty(userId: String): UserState = UserState(userId = userId)

        /**
         * Level for a lifetime XP total, from the [GamificationTier] ladder.
         * Monotonic, which [mergedWith] relies on when it recomputes the level
         * from the merged XP instead of maxing the two stored ones.
         */
        fun levelFor(accumulatedXp: Int): Int = GamificationTier.forXp(accumulatedXp).level
    }
}

/**
 * The write-time streak rule, isolated so the day-boundary cases can be tested
 * without a database in the way. [UserState.effectiveStreak] is its read-time
 * counterpart: this decides what a scan *earns*, that one decides what a screen
 * may still *claim*.
 *
 * - first ever activity, or a gap of two days or more: the streak starts at 1;
 * - activity yesterday: the streak continues, `+1`;
 * - activity earlier today: the streak is left alone -- scanning ten times in
 *   one afternoon is still one day;
 * - a timestamp in the future (clock corrected backwards, or a device that was
 *   set wrong): treated as "already active today" rather than as a break, since
 *   punishing a user for their own clock is not a behaviour worth designing in.
 *
 * Comparing calendar dates in [zone] rather than subtracting 24 hours is the
 * point, and it is what makes the rule survive a timezone jump: a scan at 23:50
 * and one at 00:10 are consecutive days even though they are twenty minutes
 * apart, and a traveller who flies GMT+8 to GMT-5 mid-streak is measured
 * against the midnight they are actually living under, so the run neither breaks
 * nor double-counts on the day they land.
 */
internal fun streakAfter(
    lastActiveTimestamp: Long,
    currentStreak: Int,
    nowEpochMs: Long,
    zone: ZoneId,
): Int {
    if (lastActiveTimestamp <= 0L) return maxOf(currentStreak, 1)
    val today = Instant.ofEpochMilli(nowEpochMs).atZone(zone).toLocalDate()
    val lastActiveDay = Instant.ofEpochMilli(lastActiveTimestamp).atZone(zone).toLocalDate()
    return when {
        lastActiveDay.isAfter(today) -> maxOf(currentStreak, 1)
        lastActiveDay == today -> maxOf(currentStreak, 1)
        lastActiveDay == today.minusDays(1) -> currentStreak + 1
        else -> 1
    }
}
