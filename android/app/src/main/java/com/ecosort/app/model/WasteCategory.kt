package com.ecosort.app.model

/**
 * Display metadata for the labels the model can emit.
 *
 * The authoritative class list ships with the model as
 * `models/<version>/labels.txt` (generated from `ai/configs/classes.yaml`).
 * This enum only maps a label *string* to UI metadata; it must never be used
 * as a class-index table.
 */
enum class WasteCategory(val label: String) {
    PAPER("paper"),
    PLASTIC("plastic"),
    METAL("metal"),
    GLASS("glass"),
    ORGANIC("organic"),
    UNKNOWN("");

    companion object {
        val detectable: List<WasteCategory> = entries.filterNot { it == UNKNOWN }

        fun fromLabel(label: String): WasteCategory =
            detectable.firstOrNull { it.label.equals(label, ignoreCase = true) } ?: UNKNOWN
    }
}
