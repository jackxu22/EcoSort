package com.ecosort.app.ui.learn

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

/**
 * Backs the Learn tab's object grid (WBS 2.6.x): the ten items the detector
 * can actually recognise, each a tile that opens its own Trashpedia detail
 * screen. Loaded once from the offline lookup -- the same table a live scan's
 * "Learn more" button reads -- rather than hand-listed in the UI, so the grid
 * can never drift from what `RoomTrashpediaRepository`'s seed data covers.
 */
class LearnViewModel(
    private val trashpediaRepository: TrashpediaRepository,
) : ViewModel() {

    private val _detectableItems = MutableStateFlow<List<TrashpediaItem>>(emptyList())
    val detectableItems: StateFlow<List<TrashpediaItem>> = _detectableItems.asStateFlow()

    init {
        viewModelScope.launch {
            _detectableItems.value = trashpediaRepository.findAllDetectable()
        }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as EcoSortApplication
                LearnViewModel(trashpediaRepository = app.container.trashpediaRepository)
            }
        }
    }
}
