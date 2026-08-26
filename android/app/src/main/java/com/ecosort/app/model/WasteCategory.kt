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
 * - the **model labels** in [modelLabels] -- the eighteen fine-grained names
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
            //   as locally accepted, while foam_food_container above is
            //   polystyrene, which it does not. Same category, opposite
            //   advice -- another reason disposal copy must key off the model
            //   label rather than off this enum.
            "plastic_food_container",
            "snack_bag",
            "plastic_bottle_cap",
            "plastic_cutlery",
            // straw is the one guess in this block. Unlike its four
            // neighbours the class name does not state a material, and paper
            // straws are now common in the target market -- Malaysia has been
            // phasing plastic ones out. PLASTIC is the reading the source
            // supports: the class comes from a plastics-heavy recycling
            // dataset and sits beside plastic_cutlery and plastic_bottle_cap
            // in it. Getting it wrong misfiles a paper straw, and the model
            // scores 0.016 on straws with 11 held-out instances, so it will
            // rarely fire either way. Revisit if the class ever becomes
            // measurable, or split it by material at the classes.yaml level.
            "straw",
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
