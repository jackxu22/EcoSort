package com.ecosort.app.ui.stats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ecosort.app.EcoSortApplication
import com.ecosort.app.data.ScanHistoryRepository
import com.ecosort.app.model.WasteCategory
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class CategoryStat(
    val category: WasteCategory,
    val label: String,
    val count: Int,
)

data class StatsUiState(
    val totalScans: Int = 0,
    val perCategory: List<CategoryStat> = emptyList(),
)

class StatsViewModel(repository: ScanHistoryRepository) : ViewModel() {

    val uiState: StateFlow<StatsUiState> = repository.labelCounts
        .map { counts ->
            StatsUiState(
                totalScans = counts.values.sum(),
                perCategory = counts.entries
                    .sortedByDescending { it.value }
                    .map { (label, count) ->
                        CategoryStat(WasteCategory.fromLabel(label), label, count)
                    },
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = StatsUiState(),
        )

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as EcoSortApplication
                StatsViewModel(app.container.scanHistoryRepository)
            }
        }
    }
}
