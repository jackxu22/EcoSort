package com.ecosort.app.model

import java.time.Instant
import java.time.ZoneId

/**
 * The gamification + impact profile for one user, mirrored locally in
 * `user_state` and in Firestore at `users/{uid}/profile/state`.
 *
 * Room is the source of truth while the app runs; the cloud copy exists so a
 * second device or a reinstall can recover the profile. That is why every
 * field here is a **lifetime cumulative** value: cumulative values can be
 * reconciled with `max` ([mergedWith]) without either device having to know
 * what the other already counted, which a delta-based field could never do.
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

    /** XP already earned inside [currentLevel], i.e. the progress bar's fill. */
    val xpIntoCurrentLevel: Int get() = accumulatedXp.mod(XP_PER_LEVEL)

    /** XP still missing before the level rolls over. Never `0`. */
    val xpToNextLevel: Int get() = XP_PER_LEVEL - xpIntoCurrentLevel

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

    companion object {

        /** XP for saving any scan, Quick or Learn Mode. */
        const val XP_PER_SCAN = 10

        /** Bonus XP for a correct Learn Mode answer, on top of [XP_PER_SCAN]. */
        const val XP_PER_CORRECT_ANSWER = 15

        /** XP span of one level; level 1 covers `0 until XP_PER_LEVEL`. */
        const val XP_PER_LEVEL = 500

        fun empty(userId: String): UserState = UserState(userId = userId)

        /** Level for a lifetime XP total. Monotonic, which [mergedWith] relies on. */
        fun levelFor(accumulatedXp: Int): Int = accumulatedXp / XP_PER_LEVEL + 1
    }
}

/**
 * The streak rule, isolated so the day-boundary cases can be tested without a
 * database in the way.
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
 * point: a scan at 23:50 and one at 00:10 are consecutive days even though they
 * are twenty minutes apart.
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
