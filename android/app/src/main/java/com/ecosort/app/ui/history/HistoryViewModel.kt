package com.ecosort.app.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ecosort.app.EcoSortApplication
import com.ecosort.app.data.ScanHistoryRepository
import com.ecosort.app.model.ScanRecord
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class HistoryViewModel(private val repository: ScanHistoryRepository) : ViewModel() {

    /**
     * Persisted scans, or `null` while the first read is still in flight.
     *
     * Nullable rather than starting at `emptyList()`. The empty list is a real
     * answer -- "you have not scanned anything" -- and using it as the
     * placeholder made the screen state that as fact for the fraction of a
     * second before Room replied. A user who opened History and glanced away
     * was told, confidently and wrongly, that their history was empty.
     *
     * Null means "no answer yet" and nothing else; every caller has to decide
     * what to show for it, which is the point.
     */
    val records: StateFlow<List<ScanRecord>?> = repository.records
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null,
        )

    fun delete(id: Long) {
        viewModelScope.launch { repository.delete(id) }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as EcoSortApplication
                HistoryViewModel(app.container.scanHistoryRepository)
            }
        }
    }
}
