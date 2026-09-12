package com.ecosort.app.data.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The `user_state` queries against real SQLite.
 *
 * `user_id` is the primary key rather than a singleton row, so most of what is
 * worth checking here is that two profiles on one device stay two profiles: a
 * guest who signs in must not have their streak overwritten by the account they
 * just joined, and switching back must find the guest row exactly as it was.
 */
@RunWith(AndroidJUnit4::class)
class UserStateDaoTest {

    private lateinit var database: EcoSortDatabase
    private lateinit var dao: UserStateDao

    @Before
    fun createDb() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            EcoSortDatabase::class.java,
        ).build()
        dao = database.userStateDao()
    }

    @After
    fun closeDb() {
        database.close()
    }

    @Test
    fun upsert_storesEveryFieldOfANewProfile() = runTest {
        dao.upsert(
            UserStateEntity(
                userId = "uid-1",
                currentStreak = 4,
                longestStreak = 7,
                accumulatedXp = 620,
                currentLevel = 2,
                totalCo2Saved = 3.5,
                totalWaterSaved = 41.25,
                lastActiveTimestamp = 1_700_000_000_000L,
            )
        )

        val stored = dao.getUserState("uid-1")!!
        assertEquals(4, stored.currentStreak)
        assertEquals(7, stored.longestStreak)
        assertEquals(620, stored.accumulatedXp)
        assertEquals(2, stored.currentLevel)
        assertEquals(3.5, stored.totalCo2Saved, TOLERANCE)
        // REAL affinity is a double all the way down; no float rounding on the way
        // back out, which is what makes the lifetime impact figures stable.
        assertEquals(41.25, stored.totalWaterSaved, TOLERANCE)
        assertEquals(1_700_000_000_000L, stored.lastActiveTimestamp)
    }

    @Test
    fun upsert_replacesTheProfileOfTheSameUserInsteadOfAddingOne() = runTest {
        dao.upsert(UserStateEntity(userId = "uid-1", accumulatedXp = 100))

        dao.upsert(UserStateEntity(userId = "uid-1", accumulatedXp = 250, currentLevel = 1))

        assertEquals(1, dao.getAll().size)
        assertEquals(250, dao.getUserState("uid-1")!!.accumulatedXp)
    }

    @Test
    fun aGuestProfileAndASignedInProfileCoexist() = runTest {
        dao.upsert(UserStateEntity(userId = "guest-device-1", currentStreak = 9, accumulatedXp = 900))
        dao.upsert(UserStateEntity(userId = "uid-1", currentStreak = 1, accumulatedXp = 10))

        assertEquals(9, dao.getUserState("guest-device-1")!!.currentStreak)
        assertEquals(1, dao.getUserState("uid-1")!!.currentStreak)
        assertEquals(2, dao.getAll().size)
    }

    @Test
    fun getUserState_returnsNullForAUserWhoHasNeverScanned() = runTest {
        assertNull(dao.getUserState("nobody"))
    }

    @Test
    fun observeUserState_emitsNullUntilTheFirstScanCreatesTheRow() = runTest {
        assertNull(dao.observeUserState("uid-1").first())

        dao.upsert(UserStateEntity(userId = "uid-1", currentStreak = 1))

        assertEquals(1, dao.observeUserState("uid-1").first()!!.currentStreak)
    }

    @Test
    fun upsertAll_storesEveryProfileItIsGiven() = runTest {
        dao.upsertAll(
            listOf(
                UserStateEntity(userId = "uid-1", accumulatedXp = 10),
                UserStateEntity(userId = "uid-2", accumulatedXp = 20),
            )
        )

        assertEquals(setOf("uid-1", "uid-2"), dao.getAll().map { it.userId }.toSet())
    }

    @Test
    fun getAll_ordersByMostRecentlyActiveFirst() = runTest {
        dao.upsert(UserStateEntity(userId = "stale", lastActiveTimestamp = 1_000))
        dao.upsert(UserStateEntity(userId = "current", lastActiveTimestamp = 3_000))
        dao.upsert(UserStateEntity(userId = "never", lastActiveTimestamp = 0))

        assertEquals(listOf("current", "stale", "never"), dao.getAll().map { it.userId })
    }

    @Test
    fun deleteAll_emptiesTheTable() = runTest {
        dao.upsert(UserStateEntity(userId = "uid-1"))

        dao.deleteAll()

        assertEquals(emptyList<UserStateEntity>(), dao.getAll())
    }

    private companion object {
        const val TOLERANCE = 1e-9
    }
}
