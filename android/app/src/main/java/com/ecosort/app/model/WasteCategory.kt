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
 * - the **model labels** in [modelLabels] -- the thirteen fine-grained names
 *   the detector emits, e.g. `plastic_bottle`;
 * - the **category labels** in [label] -- the five coarse names, which is what
 *   `StubWasteDetector` emits and what every `scan_records` row written before
 *   the LiteRT swap already contains. Dropping them would not fail a build; it
 *   would quietly turn existing History and Stats rows into "Unknown".
 */
enum class WasteCategory(val label: String, val modelLabels: Set<String>) {
    PAPER(
        "paper",
        setOf(
            "cardboard_box",
            "paper_cup",
            "paper_sheet",
            // Composite: paperboard + polyethylene + foil, and majority
            // paperboard by mass, which is why it sits here. Read
            // ai/configs/classes.yaml before treating that as settled --
            // Malaysian mills reject aseptic cartons, and they are collected
            // through the CAREton take-back network rather than the paper
            // stream. So the material bucket is right and the *disposal advice*
            // it implies is wrong, and this enum cannot tell the two apart.
            // Whatever eventually renders "put this in ..." must key off the
            // model label, not off the category.
            "beverage_carton",
        ),
    ),
    PLASTIC(
        "plastic",
        setOf(
            "plastic_bottle",
            "plastic_cup",
            "plastic_bag",
            // Expanded polystyrene: a plastic by material, whatever the local
            // kerbside scheme does with it.
            "foam_food_container",
        ),
    ),
    METAL("metal", setOf("aluminum_can", "food_can")),
    GLASS("glass", setOf("glass_bottle")),
    ORGANIC("organic", setOf("fruit", "food_waste")),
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
