package com.ecosort.app.data

import com.ecosort.app.model.TrashpediaItem
import com.ecosort.app.model.WasteCategory

/**
 * The offline Trashpedia lookup behind the in-camera guidance screen and the
 * Learn tab's object grid.
 *
 * Entirely local -- no Firestore, no network -- since the point of the
 * guidance is disposal detail that still works with the phone in airplane
 * mode, standing in front of the bins.
 */
interface TrashpediaRepository {
    /**
     * The best entry for a live detection: an exact [modelLabel] match if the
     * seed data has one, else the first entry filed under [category], else
     * null if nothing is seeded for that category at all.
     */
    suspend fun findForDetection(modelLabel: String, category: WasteCategory): TrashpediaItem?

    /** One entry by its own [id] -- how the detail screen loads what it was navigated to. */
    suspend fun findById(id: String): TrashpediaItem?

    /** Every entry the detector can actually recognise, for the Learn tab's object grid. */
    suspend fun findAllDetectable(): List<TrashpediaItem>
}
