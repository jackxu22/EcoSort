package com.ecosort.app.ui.trashpedia

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ecosort.app.EcoSortApplication
import com.ecosort.app.data.TrashpediaRepository
import com.ecosort.app.model.TrashpediaItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the Trashpedia detail screen has to show for the id it was opened with. */
sealed interface TrashpediaDetailUiState {
    data object Loading : TrashpediaDetailUiState
    data class Loaded(val item: TrashpediaItem) : TrashpediaDetailUiState

    /** The id didn't resolve to a seeded entry -- shouldn't happen from either entry point, but is not a crash. */
    data object NotFound : TrashpediaDetailUiState
}

/**
 * Backs the Trashpedia detail screen (WBS 2.6.x), reached from a Scan
 * detection's "Learn more" button or a tile on the Learn tab's object grid.
 *
 * Takes the item id the nav graph was opened with rather than the resolved
 * [TrashpediaItem] itself -- see [com.ecosort.app.ui.scan.ScanViewModel]'s
 * navigation channel doc -- and loads its own copy from the repository.
 */
class TrashpediaDetailViewModel(
    private val itemId: String,
    private val repository: TrashpediaRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow<TrashpediaDetailUiState>(TrashpediaDetailUiState.Loading)
    val uiState: StateFlow<TrashpediaDetailUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val item = repository.findById(itemId)
            _uiState.value = if (item != null) {
                TrashpediaDetailUiState.Loaded(item)
            } else {
                TrashpediaDetailUiState.NotFound
            }
        }
    }

    companion object {
        fun factory(itemId: String): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as EcoSortApplication
                TrashpediaDetailViewModel(
                    itemId = itemId,
                    repository = app.container.trashpediaRepository,
                )
            }
        }
    }
}
