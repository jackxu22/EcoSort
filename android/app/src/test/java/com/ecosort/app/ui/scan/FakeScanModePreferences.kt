package com.ecosort.app.ui.scan

import com.ecosort.app.model.ScanMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * In-memory [ScanModePreferences] for ViewModel unit tests -- no Context and
 * no real DataStore, just the two operations [ModeRouter]/[ScanViewModel]
 * actually use.
 */
class FakeScanModePreferences(initial: ScanMode = ScanMode.QUICK) : ScanModePreferences {

    private val _mode = MutableStateFlow(initial)

    /** What the last [setMode] call stored, readable without collecting [mode]. */
    val stored: StateFlow<ScanMode> = _mode

    override val mode: StateFlow<ScanMode> = _mode

    override suspend fun setMode(mode: ScanMode) {
        _mode.value = mode
    }
}
