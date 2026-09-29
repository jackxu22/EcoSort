package com.ecosort.app.data

import com.ecosort.app.model.TrashpediaItem
import com.ecosort.app.model.WasteCategory

/**
 * The offline Trashpedia lookup behind the in-camera guidance popup.
 *
 * Entirely local -- no Firestore, no network -- since the point of the popup
 * is disposal guidance that still works with the phone in airplane mode,
 * standing in front of the bins.
 */
interface TrashpediaRepository {
    /**
     * The best entry for a live detection: an exact [modelLabel] match if the
     * seed data has one, else the first entry filed under [category], else
     * null if nothing is seeded for that category at all.
     */
    suspend fun findForDetection(modelLabel: String, category: WasteCategory): TrashpediaItem?
}
