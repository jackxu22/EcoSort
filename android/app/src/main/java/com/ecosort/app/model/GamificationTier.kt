package com.ecosort.app.model

import androidx.annotation.StringRes
import com.ecosort.app.R

/**
 * The five rungs of the progression ladder (SCRUM-62).
 *
 * An explicit table rather than the `xp / 500 + 1` formula it replaces. The
 * formula made every level cost the same, so level 1 -- reached by anybody who
 * scanned fifty items -- felt as earned as level 10, and the early levels took
 * long enough to reach that the feedback loop the gamification exists for never
 * closed. Widening the bands as they climb keeps the first promotion a few
 * sessions away and the last one a season:
 *
 * | Level | Title                   | XP        |
 * |-------|-------------------------|-----------|
 * | 1     | Eco Novice              | 0 - 100   |
 * | 2     | Recycling Scout         | 101 - 300 |
 * | 3     | Waste Warrior           | 301 - 700 |
 * | 4     | Sustainability Champion | 701 - 1500|
 * | 5     | Green Master            | 1501+     |
 *
 * Both bounds are inclusive, so `maxXp + 1` is always the next tier's `minXp`
 * and [forXp] has exactly one answer for every XP total.
 *
 * The titles live here rather than in a `ui/` mapping because they are part of
 * what a tier *is*: the celebration dialog, the Impact header and any future
 * badge all need the same word for the same rung, and a second `when` over
 * level numbers is a second place to forget a rung. [titleRes] is a resource id
 * -- a compile-time `Int` -- so this stays a plain Kotlin type that the JVM
 * tests can exercise without Android.
 */
enum class GamificationTier(
    /** 1-based level number persisted in `user_state.current_level`. */
    val level: Int,
    @param:StringRes val titleRes: Int,
    /** Lowest lifetime XP total that sits in this tier, inclusive. */
    val minXp: Int,
    /**
     * Highest lifetime XP total that sits in this tier, inclusive.
     * [Int.MAX_VALUE] for [GREEN_MASTER], which is open-ended: there is no
     * level above it to reach.
     */
    val maxXp: Int,
) {
    ECO_NOVICE(
        level = 1,
        titleRes = R.string.tier_eco_novice,
        minXp = 0,
        maxXp = 100,
    ),
    RECYCLING_SCOUT(
        level = 2,
        titleRes = R.string.tier_recycling_scout,
        minXp = 101,
        maxXp = 300,
    ),
    WASTE_WARRIOR(
        level = 3,
        titleRes = R.string.tier_waste_warrior,
        minXp = 301,
        maxXp = 700,
    ),
    SUSTAINABILITY_CHAMPION(
        level = 4,
        titleRes = R.string.tier_sustainability_champion,
        minXp = 701,
        maxXp = 1_500,
    ),
    GREEN_MASTER(
        level = 5,
        titleRes = R.string.tier_green_master,
        minXp = 1_501,
        maxXp = Int.MAX_VALUE,
    );

    /** True for the rung with nothing above it, where "XP to next" is meaningless. */
    val isMaxTier: Boolean get() = maxXp == Int.MAX_VALUE

    /**
     * How many distinct XP totals this tier spans -- the progress bar's
     * denominator. `0` for [GREEN_MASTER], which has no band left to fill;
     * callers go through [progress] rather than dividing by this.
     */
    val xpSpan: Int get() = if (isMaxTier) 0 else maxXp - minXp + 1

    /** XP earned since entering this tier; never negative for a pre-tier total. */
    fun xpInto(xp: Int): Int = (xp - minXp).coerceAtLeast(0)

    /**
     * XP still to earn before the next tier, or `0` at [GREEN_MASTER]. `0` here
     * means "there is no next rung", which is why the UI branches on [isMaxTier]
     * instead of printing it as a countdown.
     */
    fun xpToNextTier(xp: Int): Int = if (isMaxTier) 0 else (maxXp + 1 - xp).coerceAtLeast(0)

    /** Fill of this tier's progress bar in `0f..1f`; always complete at the top. */
    fun progress(xp: Int): Float =
        if (xpSpan == 0) 1f else (xpInto(xp).toFloat() / xpSpan).coerceIn(0f, 1f)

    companion object {

        /**
         * The tier a lifetime XP total sits in.
         *
         * Monotonic in [accumulatedXp], which is what lets `UserState.mergedWith`
         * recompute the level from the merged XP and get the same answer both
         * devices would have reached on their own.
         */
        fun forXp(accumulatedXp: Int): GamificationTier =
            entries.firstOrNull { accumulatedXp <= it.maxXp } ?: GREEN_MASTER

        /** The tier behind a stored level number; [GREEN_MASTER] for anything off the ladder. */
        fun forLevel(level: Int): GamificationTier =
            entries.firstOrNull { it.level == level } ?: GREEN_MASTER
    }
}
