package com.ecosort.app.model

/**
 * Per-item recycling impact factors used to turn a saved scan into the CO2,
 * water and tree-seedling numbers the Impact screen reports (SCRUM-63).
 *
 * ## Sources
 *
 * - **US EPA Waste Reduction Model (WARM v16)** — the lifecycle greenhouse-gas
 *   deltas for recycling one tonne of a material instead of virgin-producing it.
 * - **US EPA Greenhouse Gas Equivalencies Calculator (2023 update)** — the
 *   "one tree seedling grown for 10 years sequesters 0.060 metric tons of CO2"
 *   equivalence behind [treeSeedlings].
 *
 * ## Why per item and not per kilogram
 *
 * A scan is a detected **item**, not a weighed mass, and the camera cannot weigh
 * anything. Every factor here is therefore
 * `average item mass x material-level saving for recycling instead of virgin
 * production`. Both halves are estimates: the masses are the everyday
 * single-item figures (a PET bottle, an aluminium can, a cardboard box), and the
 * material savings are the WARM deltas. They are good enough to make the
 * feedback loop motivating and to rank categories honestly -- aluminium
 * dominates -- and they are **not** a
 * measurement of any individual user's footprint. That is why the screen labels
 * them "avoided" and "preserved" rather than "you saved".
 *
 * Kept as pure functions of [WasteCategory] so the same numbers drive the local
 * Room aggregation and the cloud-synced profile, and so a retune of the table --
 * or a move from WARM v16 to v17 -- happens in exactly one place.
 */
object ImpactFactors {

    /**
     * Kilograms of CO2-equivalent sequestered by one tree seedling grown for ten
     * years: the EPA 2023 figure of 0.060 metric tons, expressed in the same
     * kilogram unit [co2Kg] accumulates in.
     */
    const val CO2_PER_TREE_SEEDLING_KG = 60.0

    /** Kilograms of CO2-equivalent avoided by recycling one item of [category]. */
    fun co2Kg(category: WasteCategory): Double = when (category) {
        // 20 g PET bottle x ~1.5 kg CO2e saved per kg of recycled PET.
        WasteCategory.PLASTIC -> 0.030
        // 150 g cardboard box x ~0.9 kg CO2e per kg of recovered fibre.
        WasteCategory.PAPER -> 0.135
        // 15 g aluminium can x ~8 kg CO2e per kg -- remelting skips electrolysis.
        WasteCategory.METAL -> 0.120
        // 400 g glass bottle x ~0.3 kg CO2e per kg of cullet.
        WasteCategory.GLASS -> 0.120
        // No sourced per-item figure for a battery, so none is claimed: the
        // scan counts, the impact does not. Returning it to a drop-off keeps
        // it out of landfill, which is the point, but WARM has no battery
        // material to put a number on that.
        WasteCategory.E_WASTE -> 0.0
        // An item the model could not place is not a diverted item.
        WasteCategory.UNKNOWN -> 0.0
    }

    /** Litres of water preserved by recycling one item of [category]. */
    fun waterLitres(category: WasteCategory): Double = when (category) {
        WasteCategory.PLASTIC -> 1.2
        // Pulping virgin fibre is the most water-hungry step in the set.
        WasteCategory.PAPER -> 6.0
        WasteCategory.METAL -> 3.0
        WasteCategory.GLASS -> 12.0
        WasteCategory.E_WASTE -> 0.0
        WasteCategory.UNKNOWN -> 0.0
    }

    /**
     * Tree-seedling equivalents of a lifetime CO2 total: how many seedlings grown
     * for ten years would sequester the same carbon this user's sorting avoided.
     *
     * Derived rather than stored. It is a pure function of [co2Kg] accumulated
     * into `UserState.totalCo2Saved`, so a column for it would be a second copy
     * of a number that could disagree with the first -- after a partial sync, or
     * the day this constant is retuned. `60.0 kg / 60.0` is exactly `1.0` in
     * IEEE-754, so the headline equivalence needs no rounding to be honest.
     */
    fun treeSeedlings(totalCo2AvoidedKg: Double): Double =
        totalCo2AvoidedKg / CO2_PER_TREE_SEEDLING_KG
}
