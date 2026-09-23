package com.ecosort.app.ui.scan

import com.ecosort.app.model.Detection
import com.ecosort.app.model.NormalizedBox
import com.ecosort.app.model.ScanMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [ModeRouter] on its own, with no ViewModel, Context or real DataStore in
 * the way -- it only needs a [kotlinx.coroutines.CoroutineScope] and two fake
 * consumer lambdas to prove SCRUM-54's routing contract.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ModeRouterTest {

    private fun detection(label: String = "plastic") = Detection(
        label = label,
        confidence = 0.9f,
        boundingBox = NormalizedBox(0.25f, 0.25f, 0.75f, 0.75f),
    )

    @Test
    fun startsOnQuickByDefaultAndRoutesThere() = runTest {
        val router = ModeRouter(scope = this, initialMode = ScanMode.QUICK)
        var quickCalls = 0
        var learnCalls = 0

        router.route(
            detections = listOf(detection()),
            frameWidth = 640,
            frameHeight = 480,
            onQuick = { _, _, _ -> quickCalls++ },
            onLearn = { _, _, _ -> learnCalls++ },
        )

        assertEquals(1, quickCalls)
        assertEquals(0, learnCalls)
    }

    @Test
    fun setMode_switchesWhichConsumerTheVeryNextFrameReaches() = runTest {
        val router = ModeRouter(scope = this, initialMode = ScanMode.QUICK)
        var quickCalls = 0
        var learnCalls = 0
        val consume = {
            router.route(
                detections = listOf(detection()),
                frameWidth = 640,
                frameHeight = 480,
                onQuick = { _, _, _ -> quickCalls++ },
                onLearn = { _, _, _ -> learnCalls++ },
            )
        }

        consume()
        router.setMode(ScanMode.LEARN)
        consume()

        assertEquals(1, quickCalls)
        assertEquals(1, learnCalls)
        assertEquals(ScanMode.LEARN, router.mode.value)
    }

    @Test
    fun setMode_persistsTheNewMode() = runTest {
        val persisted = mutableListOf<ScanMode>()
        val router = ModeRouter(
            scope = this,
            initialMode = ScanMode.QUICK,
            persist = { mode -> persisted += mode },
        )

        router.setMode(ScanMode.LEARN)
        // setMode launches the persist call on `scope` rather than awaiting it
        // inline (a slow DataStore write must not block routing the next
        // frame); runTest's scheduler needs an explicit nudge to actually run
        // that launched coroutine before this asserts on its effect.
        advanceUntilIdle()

        assertEquals(listOf(ScanMode.LEARN), persisted)
    }

    @Test
    fun setMode_toTheCurrentModeIsANoOpAndDoesNotPersist() = runTest {
        val persisted = mutableListOf<ScanMode>()
        val router = ModeRouter(
            scope = this,
            initialMode = ScanMode.QUICK,
            persist = { mode -> persisted += mode },
        )

        router.setMode(ScanMode.QUICK)

        assertTrue(persisted.isEmpty())
    }

    @Test
    fun restore_setsTheModeWithoutPersistingIt() = runTest {
        val persisted = mutableListOf<ScanMode>()
        val router = ModeRouter(
            scope = this,
            initialMode = ScanMode.QUICK,
            persist = { mode -> persisted += mode },
        )

        router.restore(ScanMode.LEARN)

        assertEquals(ScanMode.LEARN, router.mode.value)
        assertFalse(persisted.contains(ScanMode.LEARN))
    }
}
