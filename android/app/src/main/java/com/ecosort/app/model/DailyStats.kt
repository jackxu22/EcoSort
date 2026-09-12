package com.ecosort.app.model

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * One local calendar day of sorting activity, aggregated as scans land.
 *
 * The day is keyed by an ISO-8601 date string ("YYYY-MM-DD") in the *user's*
 * timezone rather than by a UTC epoch bucket: streaks and a "today" card are
 * read in local time, and a UTC bucket would file an evening scan in Malaysia
 * under the wrong day for the user who made it. Strings are used as the primary
 * key because they sort chronologically, which is what every range query in the
 * stats and sync paths needs.
 *
 * Every counter is cumulative for the day, never a delta. That is what makes
 * [mergedWith] safe across devices: two phones that both saw the same scan
 * agree on the row, and the one that saw more wins per field.
 */
data class DailyStats(
    val date: String,
    val plasticCount: Int = 0,
    val paperCount: Int = 0,
    val metalCount: Int = 0,
    val glassCount: Int = 0,
    val organicCount: Int = 0,
    val totalScans: Int = 0,
    /** Learn Mode answers that were right. Zero for a day with no quizzes. */
    val correctCount: Int = 0,
    val incorrectCount: Int = 0,
) {

    /**
     * Folds one saved scan into this day.
     *
     * [correctness] is `null` for Quick Mode auto-scans, which count towards
     * [totalScans] and their category but towards neither quiz counter.
     * An [WasteCategory.UNKNOWN] label still counts as a scan -- the user did
     * sort something -- it just does not land in a material bucket.
     */
    fun afterScan(category: WasteCategory, correctness: Boolean?): DailyStats = copy(
        plasticCount = if (category == WasteCategory.PLASTIC) plasticCount + 1 else plasticCount,
        paperCount = if (category == WasteCategory.PAPER) paperCount + 1 else paperCount,
        metalCount = if (category == WasteCategory.METAL) metalCount + 1 else metalCount,
        glassCount = if (category == WasteCategory.GLASS) glassCount + 1 else glassCount,
        organicCount = if (category == WasteCategory.ORGANIC) organicCount + 1 else organicCount,
        totalScans = totalScans + 1,
        correctCount = if (correctness == true) correctCount + 1 else correctCount,
        incorrectCount = if (correctness == false) incorrectCount + 1 else incorrectCount,
    )

    /**
     * Conflict resolution for the same day written from two devices.
     *
     * Counts are cumulative, so the larger value is the device that had seen
     * more of that day; taking the per-field maximum keeps both devices' work
     * without double-counting the scans they share. Summing would inflate every
     * multi-device day, and last-write-wins would silently drop a day's history
     * whenever the older phone synced second.
     */
    fun mergedWith(other: DailyStats): DailyStats {
        require(other.date == date) {
            "Cannot merge daily stats for different days: $date vs ${other.date}"
        }
        return copy(
            plasticCount = maxOf(plasticCount, other.plasticCount),
            paperCount = maxOf(paperCount, other.paperCount),
            metalCount = maxOf(metalCount, other.metalCount),
            glassCount = maxOf(glassCount, other.glassCount),
            organicCount = maxOf(organicCount, other.organicCount),
            totalScans = maxOf(totalScans, other.totalScans),
            correctCount = maxOf(correctCount, other.correctCount),
            incorrectCount = maxOf(incorrectCount, other.incorrectCount),
        )
    }

    /** Share of answered quizzes that were right, or `null` when none were answered. */
    val quizAccuracy: Double?
        get() {
            val answered = correctCount + incorrectCount
            return if (answered == 0) null else correctCount.toDouble() / answered
        }

    companion object {

        /** A day with nothing recorded yet; the seed row for the first scan. */
        fun empty(date: String): DailyStats = DailyStats(date = date)

        fun dateKey(localDate: LocalDate): String = localDate.format(DateTimeFormatter.ISO_LOCAL_DATE)

        fun dateKey(instant: Instant, zone: ZoneId): String = dateKey(instant.atZone(zone).toLocalDate())

        /**
         * Today's key in [zone]. [clock] is a parameter so a caller that owns a
         * clock -- the sync engine, a ViewModel under test -- can ask what today
         * is without the answer depending on the machine's wall clock.
         */
        fun todayKey(zone: ZoneId = ZoneId.systemDefault(), clock: Clock = Clock.system(zone)): String =
            dateKey(LocalDate.now(clock.withZone(zone)))

        /** The key [days] before [date]; used to bound range queries and the sync window. */
        fun keyDaysBefore(date: String, days: Long): String =
            dateKey(LocalDate.parse(date, DateTimeFormatter.ISO_LOCAL_DATE).minusDays(days))
    }
}
