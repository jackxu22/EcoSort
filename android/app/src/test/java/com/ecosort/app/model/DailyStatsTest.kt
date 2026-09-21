package com.ecosort.app.model

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The daily aggregate rules (SCRUM-52): what one scan contributes to a day, how
 * two devices' copies of the same day reconcile, and how the local-day key is
 * derived -- the last of which is what keeps a streak and a "today" card
 * agreeing with the date on the user's wall.
 */
class DailyStatsTest {

    private val zone = ZoneId.of("Asia/Kuala_Lumpur")

    @Test
    fun `a scan increments only its own category bucket`() {
        val after = DailyStats.empty("2026-03-10").afterScan(WasteCategory.METAL, correctness = null)

        assertEquals(1, after.metalCount)
        assertEquals(0, after.plasticCount)
        assertEquals(0, after.paperCount)
        assertEquals(0, after.glassCount)
        assertEquals(0, after.organicCount)
        assertEquals(1, after.totalScans)
    }

    @Test
    fun `a model label resolves to its bucket before it is counted`() {
        // The ledger resolves through WasteCategory.fromLabel, so a fine-grained
        // detector label must land in the coarse bucket the row reports.
        val category = WasteCategory.fromLabel("aluminum_can")

        val after = DailyStats.empty("2026-03-10").afterScan(category, correctness = null)

        assertEquals(WasteCategory.METAL, category)
        assertEquals(1, after.metalCount)
    }

    @Test
    fun `a quick mode scan moves no quiz counter`() {
        val after = DailyStats.empty("2026-03-10").afterScan(WasteCategory.GLASS, correctness = null)

        assertEquals(1, after.totalScans)
        assertEquals(0, after.correctCount)
        assertEquals(0, after.incorrectCount)
        assertNull(after.quizAccuracy)
    }

    @Test
    fun `correct and incorrect answers accumulate separately`() {
        var day = DailyStats.empty("2026-03-10").afterScan(WasteCategory.PAPER, correctness = true)
        day = day.afterScan(WasteCategory.PAPER, correctness = false)
        day = day.afterScan(WasteCategory.PAPER, correctness = true)

        assertEquals(2, day.correctCount)
        assertEquals(1, day.incorrectCount)
        assertEquals(3, day.totalScans)
        assertEquals(2.0 / 3.0, day.quizAccuracy!!, TOLERANCE)
    }

    /** An item the model could not place is still an item the user sorted. */
    @Test
    fun `an unknown label counts as a scan without a bucket`() {
        val after = DailyStats.empty("2026-03-10").afterScan(WasteCategory.UNKNOWN, correctness = null)

        assertEquals(1, after.totalScans)
        assertEquals(0, after.plasticCount + after.paperCount + after.metalCount +
            after.glassCount + after.organicCount)
    }

    @Test
    fun `repeated scans stack up in one day`() {
        var day = DailyStats.empty("2026-03-10")
        repeat(3) { day = day.afterScan(WasteCategory.PLASTIC, correctness = null) }
        day = day.afterScan(WasteCategory.ORGANIC, correctness = null)

        assertEquals(3, day.plasticCount)
        assertEquals(1, day.organicCount)
        assertEquals(4, day.totalScans)
    }

    // --- conflict resolution (SCRUM-98) --------------------------------------

    @Test
    fun `merge takes the per field maximum rather than summing`() {
        val local = DailyStats(
            date = "2026-03-10",
            plasticCount = 4,
            paperCount = 1,
            metalCount = 0,
            glassCount = 2,
            organicCount = 0,
            totalScans = 7,
            correctCount = 3,
            incorrectCount = 1,
        )
        val remote = DailyStats(
            date = "2026-03-10",
            plasticCount = 2,
            paperCount = 5,
            metalCount = 1,
            glassCount = 2,
            organicCount = 0,
            totalScans = 10,
            correctCount = 2,
            incorrectCount = 4,
        )

        val merged = local.mergedWith(remote)

        assertEquals(4, merged.plasticCount)
        assertEquals(5, merged.paperCount)
        assertEquals(1, merged.metalCount)
        assertEquals(2, merged.glassCount)
        assertEquals(10, merged.totalScans)
        assertEquals(3, merged.correctCount)
        assertEquals(4, merged.incorrectCount)
    }

    @Test
    fun `merge does not depend on which side is local`() {
        val a = DailyStats(date = "2026-03-10", plasticCount = 4, totalScans = 7, correctCount = 3)
        val b = DailyStats(date = "2026-03-10", plasticCount = 2, totalScans = 10, incorrectCount = 4)

        assertEquals(a.mergedWith(b), b.mergedWith(a))
    }

    @Test
    fun `merge is idempotent`() {
        val local = DailyStats(date = "2026-03-10", plasticCount = 4, totalScans = 7)
        val remote = DailyStats(date = "2026-03-10", paperCount = 2, totalScans = 10)

        val once = local.mergedWith(remote)

        assertEquals(once, once.mergedWith(remote))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `merging two different days is refused`() {
        DailyStats.empty("2026-03-10").mergedWith(DailyStats.empty("2026-03-11"))
    }

    // --- local day keys ------------------------------------------------------

    @Test
    fun `the day key is the local date, not the utc one`() {
        // 20:00Z is already the 11th in UTC+8. Bucketing on UTC would file an
        // evening scan under a day the user had not reached yet.
        val instant = Instant.parse("2026-03-10T20:00:00Z")

        assertEquals("2026-03-11", DailyStats.dateKey(instant, zone))
        assertEquals("2026-03-10", DailyStats.dateKey(instant, ZoneId.of("UTC")))
    }

    @Test
    fun `date keys are zero padded iso dates`() {
        assertEquals("2026-03-05", DailyStats.dateKey(LocalDate.of(2026, 3, 5)))
    }

    @Test
    fun `keyDaysBefore crosses month and year boundaries`() {
        assertEquals("2026-02-27", DailyStats.keyDaysBefore("2026-03-01", 2))
        assertEquals("2025-12-31", DailyStats.keyDaysBefore("2026-01-01", 1))
        assertEquals("2026-03-01", DailyStats.keyDaysBefore("2026-03-01", 0))
    }

    private companion object {
        const val TOLERANCE = 1e-9
    }
}
