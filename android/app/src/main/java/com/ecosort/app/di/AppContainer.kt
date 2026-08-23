package com.ecosort.app.di

import android.content.Context
import com.ecosort.app.data.RoomScanHistoryRepository
import com.ecosort.app.data.ScanHistoryRepository
import com.ecosort.app.data.local.EcoSortDatabase
import com.ecosort.app.ml.StubWasteDetector
import com.ecosort.app.ml.WasteDetector

/**
 * Hand-rolled dependency container; ViewModels reach it through
 * [com.ecosort.app.EcoSortApplication] in their `Factory`.
 */
interface AppContainer {
    val scanHistoryRepository: ScanHistoryRepository
    val wasteDetector: WasteDetector
}

class DefaultAppContainer(context: Context) : AppContainer {

    private val appContext = context.applicationContext

    private val database: EcoSortDatabase by lazy { EcoSortDatabase.getInstance(appContext) }

    override val scanHistoryRepository: ScanHistoryRepository by lazy {
        RoomScanHistoryRepository(database.scanRecordDao())
    }

    // Swap for the LiteRT-backed implementation once a model version ships.
    override val wasteDetector: WasteDetector by lazy { StubWasteDetector() }
}
