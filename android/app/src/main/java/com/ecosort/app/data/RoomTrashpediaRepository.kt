package com.ecosort.app.data

import com.ecosort.app.data.local.TrashpediaDao
import com.ecosort.app.data.local.TrashpediaItemEntity
import com.ecosort.app.model.Recyclability
import com.ecosort.app.model.TrashpediaItem
import com.ecosort.app.model.WasteCategory

/**
 * Offline lookup behind the in-camera guidance popup, seeded once from a
 * small hand-curated set adapted from Zero Waste Malaysia's Trashpedia
 * (trashpedia.zerowastemalaysia.org) -- the underlying facts only, rewritten
 * in the app's own words; see [TrashpediaItem]'s doc.
 *
 * [ensureSeeded] runs a `COUNT(*)` the first time this repository is asked
 * for anything, then never again for the life of the process -- cheap enough
 * that no app-startup wiring is needed. [TrashpediaDao.insertAll] is
 * conflict-ignoring, so a second process (or a test) racing to seed an
 * already-seeded table is a no-op rather than a primary-key crash.
 */
class RoomTrashpediaRepository(
    private val dao: TrashpediaDao,
) : TrashpediaRepository {

    @Volatile
    private var seeded = false

    override suspend fun findForDetection(modelLabel: String, category: WasteCategory): TrashpediaItem? {
        ensureSeeded()
        val entity = dao.findByModelLabel(modelLabel) ?: dao.findFirstByCategory(category.name)
        return entity?.toModel()
    }

    private suspend fun ensureSeeded() {
        if (seeded) return
        if (dao.count() == 0) {
            dao.insertAll(SEED_ITEMS)
        }
        seeded = true
    }

    companion object {
        /**
         * ~35 common Malaysian household items across the app's five
         * categories, curated from Zero Waste Malaysia's Trashpedia directory
         * (https://trashpedia.zerowastemalaysia.org/en/101trash/). Not every
         * item on that site maps onto one of [WasteCategory]'s five buckets
         * (food waste, textiles, furniture and similar are left out rather
         * than forced into the wrong bucket); [modelLabel] is set on the ten
         * entries that answer one of [WasteCategory.modelLabels] directly, so
         * every real detection resolves to a specific item rather than only a
         * category-level guess.
         */
        val SEED_ITEMS: List<TrashpediaItemEntity> = listOf(
            // -- PAPER --------------------------------------------------------
            item(
                "newspaper", "Newspaper", WasteCategory.PAPER, Recyclability.RECYCLABLE,
                "Put clean newspaper straight into the paper recycling bin.",
                modelLabel = "paper_sheet",
            ),
            item(
                "magazine", "Magazine", WasteCategory.PAPER, Recyclability.RECYCLABLE,
                "Recycle with paper waste; bundle a stack together with string first.",
            ),
            item(
                "cardboard_boxes", "Cardboard boxes", WasteCategory.PAPER, Recyclability.RECYCLABLE,
                "Peel off all tape, flatten the box, then put it in the paper recycling bin.",
                modelLabel = "cardboard_box",
            ),
            item(
                "pizza_box", "Pizza box", WasteCategory.PAPER, Recyclability.CONDITIONAL,
                "Tear off any grease-soaked sections into general waste; the clean, dry parts can be recycled with paper.",
                note = "Grease contamination blocks recycling of the affected part.",
            ),
            item(
                "advertisement_flyers", "Advertisement flyers", WasteCategory.PAPER, Recyclability.RECYCLABLE,
                "Drop flyers into the paper recycling bin as-is.",
            ),
            item(
                "envelope_with_window", "Envelope with window", WasteCategory.PAPER, Recyclability.CONDITIONAL,
                "Tear out the plastic window and bin it as plastic waste, then recycle the paper part.",
                note = "Mixed-material item -- separate before recycling.",
            ),
            item(
                "receipt", "Receipt", WasteCategory.PAPER, Recyclability.CONDITIONAL,
                "Most receipts are printed on coated thermal paper and belong in general waste; only plain, non-thermal receipts can go with paper recycling.",
                note = "Thermal paper coating contains BPA.",
            ),
            item(
                "shredded_paper", "Shredded paper", WasteCategory.PAPER, Recyclability.CONDITIONAL,
                "Bag it and sort by colour/type before recycling -- shredding shortens the fibres, so some recyclers won't take it.",
                note = "Check local acceptance before including it with paper recycling.",
            ),

            // -- PLASTIC ------------------------------------------------------
            item(
                "plastic_bag", "Plastic bag", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                "Rinse and fully dry the bag, then recycle it only if a soft-plastic/film collection point accepts it; otherwise it's general waste.",
                modelLabel = "plastic_bag",
            ),
            item(
                "plastic_takeaway_container", "Plastic takeaway container", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                "Peel off any label, rinse out food residue, and dry it before recycling.",
                modelLabel = "plastic_food_container",
            ),
            item(
                "plastic_bottled_water", "Plastic bottled water", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                "Remove the label, rinse and dry the bottle, then recycle it with the cap screwed back on.",
                modelLabel = "plastic_bottle",
            ),
            item(
                "plastic_straw", "Plastic straw", WasteCategory.PLASTIC, Recyclability.NOT_RECYCLABLE,
                "Too small and light for sorting machinery to handle -- put used straws in general waste.",
            ),
            item(
                "snack_packaging", "Snack packaging", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                "Check the packaging material; if your recycler doesn't accept it, it goes to general waste.",
                modelLabel = "snack_bag",
            ),
            item(
                "shampoo_soap_bottle", "Shampoo/soap bottle", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                "Remove the label, rinse and dry, then recycle with the cap or pump left attached.",
            ),
            item(
                "polystyrene_box", "Polystyrene box", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                "Make sure it's clean and dry before recycling; if no polystyrene stream is available locally, treat it as general waste.",
            ),
            item(
                "clamshell_packaging", "Clamshell packaging", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                "Most facilities can't sort this moulded plastic, so it usually goes to general waste.",
                note = "Can have sharp edges -- handle carefully when discarding.",
            ),
            item(
                "plastic_egg_carton", "Plastic egg carton", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                "Rinse off any residue and recycle it if your local collector accepts this plastic type.",
            ),
            item(
                "bubble_tea_cup", "Bubble tea cup", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                "Pull apart the cup, straw and sealing film, rinse the cup, and sort each piece separately.",
                note = "Multi-material item -- must be separated before recycling.",
            ),
            item(
                "bubble_wrap", "Bubble wrap", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                "Peel off stickers or tape, then recycle it if soft-plastic/film recycling is available; otherwise it's general waste.",
            ),
            item(
                "cling_wrap", "Cling wrap", WasteCategory.PLASTIC, Recyclability.NOT_RECYCLABLE,
                "Not accepted by standard recycling programs -- put it in general waste.",
            ),
            item(
                "mouthwash_bottle", "Mouthwash bottle", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                "Peel off the label if you can, rinse and dry the bottle, and recycle with the cap on.",
            ),

            // -- METAL --------------------------------------------------------
            item(
                "aluminium_can", "Aluminium can", WasteCategory.METAL, Recyclability.RECYCLABLE,
                "Rinse the can, flatten it if you can, and put it in the metal recycling bin.",
                modelLabel = "aluminum_can",
            ),
            item(
                "tin_can", "Tin can", WasteCategory.METAL, Recyclability.RECYCLABLE,
                "Rinse the can and its lid, then recycle both together.",
                modelLabel = "food_can",
            ),
            item(
                "aluminium_foil", "Aluminium foil", WasteCategory.METAL, Recyclability.CONDITIONAL,
                "Wipe or rinse off food residue and dry it completely before recycling; greasy foil goes to general waste.",
            ),
            item(
                "aluminium_cream_tube", "Aluminium cream tube", WasteCategory.METAL, Recyclability.RECYCLABLE,
                "Recycle the tube with its cap still on.",
            ),
            item(
                "key", "Key", WasteCategory.METAL, Recyclability.CONDITIONAL,
                "Old metal keys can usually go in metal recycling -- pop off any plastic or rubber cover first.",
            ),
            item(
                "staples", "Staples", WasteCategory.METAL, Recyclability.CONDITIONAL,
                "Test with a magnet: magnetic staples can go to a metal recycling point, plastic-coated ones go to general waste.",
                note = "Sharp -- handle and store carefully.",
            ),

            // -- GLASS --------------------------------------------------------
            item(
                "glass_container", "Glass container", WasteCategory.GLASS, Recyclability.RECYCLABLE,
                "Remove the label, rinse and dry the jar or bottle, then recycle it whole.",
                modelLabel = "glass_bottle",
            ),
            item(
                "broken_glass_household_jar", "Broken glass (household jar)", WasteCategory.GLASS, Recyclability.RECYCLABLE,
                "Collect the pieces in a clear container, label it \"broken glass,\" and put it out with recycling so handlers know to take care.",
                note = "Sharp shards can injure waste collectors -- never put loose in a regular bin.",
            ),

            // -- E_WASTE --------------------------------------------------------
            item(
                "dry_cell_battery", "Dry cell battery", WasteCategory.E_WASTE, Recyclability.RECYCLABLE,
                "Collect used batteries and drop them at a battery/e-waste collection point -- never in household bins.",
                note = "Contains heavy metals that can leach into soil and water.",
                modelLabel = "battery",
            ),
            item(
                "light_bulb", "Light bulb", WasteCategory.E_WASTE, Recyclability.CONDITIONAL,
                "Wrap it in newspaper, label it \"light bulb,\" and take it to an e-waste or bulb recycling drop-off point.",
                note = "May contain a small amount of mercury.",
            ),
            item(
                "computer_laptop", "Computer/laptop", WasteCategory.E_WASTE, Recyclability.RECYCLABLE,
                "Wipe or factory-reset the device first, then hand it in at an e-waste recycling drop-off.",
            ),
            item(
                "old_car_battery", "Old car battery", WasteCategory.E_WASTE, Recyclability.RECYCLABLE,
                "Take it to a certified e-waste/battery drop-off point rather than household trash.",
                note = "Contains lead and sulfuric acid -- hazardous, needs certified handling.",
            ),
            item(
                "printer_ink_cartridge", "Printer ink cartridge", WasteCategory.E_WASTE, Recyclability.CONDITIONAL,
                "Look for a manufacturer take-back program or an e-waste drop-off point rather than binning it.",
            ),
            item(
                "charging_cable", "Charging cable", WasteCategory.E_WASTE, Recyclability.CONDITIONAL,
                "Bring old cables to an e-waste collection point rather than general waste.",
            ),
            item(
                "earphones", "Earphones", WasteCategory.E_WASTE, Recyclability.CONDITIONAL,
                "Drop old earphones off at an e-waste collection point instead of household trash.",
            ),
        )

        private fun item(
            id: String,
            name: String,
            category: WasteCategory,
            recyclability: Recyclability,
            instructions: String,
            note: String? = null,
            modelLabel: String? = null,
        ) = TrashpediaItemEntity(
            id = id,
            name = name,
            category = category.name,
            recyclability = recyclability.name,
            instructions = instructions,
            note = note,
            modelLabel = modelLabel,
        )
    }
}

private fun TrashpediaItemEntity.toModel(): TrashpediaItem = TrashpediaItem(
    id = id,
    name = name,
    category = WasteCategory.valueOf(category),
    recyclability = Recyclability.valueOf(recyclability),
    instructions = instructions,
    note = note,
    modelLabel = modelLabel,
)
