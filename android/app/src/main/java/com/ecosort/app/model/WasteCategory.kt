package com.ecosort.app.model

import java.util.Locale

/**
 * Display metadata for the labels the model can emit.
 *
 * The authoritative class list ships with the model as
 * `models/<version>/labels.txt` (generated from `ai/configs/classes.yaml`).
 * This enum only maps a label *string* to UI metadata; it must never be used
 * as a class-index table.
 *
 * Two vocabularies reach [fromLabel], and both have to keep resolving:
 *
 * - the **model labels** in [modelLabels] -- the ten fine-grained names the
 *   detector emits since classes.yaml 0.9.0, e.g. `plastic_bottle`;
 * - the **category labels** in [label] -- the five coarse names, which is what
 *   `StubWasteDetector` emits and what every `scan_records` row written before
 *   the LiteRT swap already contains. Dropping them would not fail a build; it
 *   would quietly turn existing History and Stats rows into "Unknown".
 *
 * That last point was accepted once, deliberately: `organic` rows resolve to
 * [UNKNOWN] since ORGANIC was removed with classes.yaml 0.9.0, which set the
 * organic classes aside and added `battery` under [E_WASTE].
 */
enum class WasteCategory(val label: String, val modelLabels: Set<String>) {
    PAPER(
        "paper",
        setOf(
            "cardboard_box",
            "paper_sheet",
            // paper_cup and beverage_carton were here until classes.yaml
            // 0.6.0 deleted them. beverage_carton is worth remembering for
            // whatever replaces it: aseptic cartons are majority paperboard by
            // mass, so the material bucket said PAPER, while Malaysian mills
            // reject them and they go through the CAREton take-back network
            // instead. Right bucket, wrong disposal advice -- and this enum
            // cannot tell the two apart.
        ),
    ),
    PLASTIC(
        "plastic",
        setOf(
            "plastic_bottle",
            "plastic_bag",
            // plastic_cup, plastic_bottle_cap, plastic_cutlery and straw were
            // here until classes.yaml 0.7.0 deleted them; this set outlived
            // that by a release and WasteCategoryTest said so.
            // --- classes.yaml 0.5.0 ---------------------------------------
            // These four name their material, so the bucket is not a judgement
            // call. What goes in the bucket says nothing about disposal, and
            // for two of them classes.yaml is explicit that it must not be
            // read that way:
            //
            // - snack_bag is kept out of plastic_bag on appearance and
            //   construction, printed and often metallised multi-layer film
            //   against single-layer carrier bag. Whether local recyclers
            //   treat the two differently is NOT verified, so nothing here may
            //   imply they do.
            // - plastic_food_container is PP and PET, which Trashpedia lists
            //   as locally accepted. It shared this category with
            //   foam_food_container, polystyrene and not accepted -- one
            //   bucket, opposite advice. 0.6.0 deleted that class unfed, but
            //   the point holds for anything else that lands here: disposal
            //   copy keys off the model label, never off this enum.
            "plastic_food_container",
            "snack_bag",
        ),
    ),
    METAL("metal", setOf("aluminum_can", "food_can")),
    GLASS("glass", setOf("glass_bottle")),
    // Batteries of every kind -- dry cells, button cells, phone and laptop
    // packs -- are one model label, and none of them belongs in recycling or
    // in general waste. Added with classes.yaml 0.9.0 in place of ORGANIC.
    E_WASTE("e_waste", setOf("battery")),
    UNKNOWN("", emptySet());

    companion object {
        val detectable: List<WasteCategory> = entries.filterNot { it == UNKNOWN }

        /**
         * Resolves a model label, or a category label, to its category.
         * Anything else is [UNKNOWN] -- a label the app has never heard of is
         * not a crash, it is an item it cannot advise on.
         */
        fun fromLabel(label: String): WasteCategory {
            val key = label.trim().lowercase(Locale.ROOT)
            if (key.isEmpty()) return UNKNOWN
            return detectable.firstOrNull { key in it.modelLabels }
                ?: detectable.firstOrNull { it.label == key }
                ?: UNKNOWN
        }
    }
}
