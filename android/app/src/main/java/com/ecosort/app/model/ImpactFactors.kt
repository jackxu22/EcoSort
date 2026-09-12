package com.ecosort.app.model

/**
 * Per-item recycling impact factors used to turn a saved scan into the CO2 and
 * water numbers the Impact screen reports.
 *
 * A scan is a detected **item**, not a weighed mass, so every factor here is
 * `average item mass x material-level saving for recycling instead of
 * virgin production`. Both halves are estimates: the masses are the everyday
 * single-item figures (a PET bottle, an aluminium can, a cardboard box), and the
 * material savings are the widely-cited lifecycle deltas. They are good enough
 * to make the feedback loop motivating and to rank categories honestly --
 * aluminium dominates, organics barely move the needle -- and they are not a
 * measurement of any individual user's footprint.
 *
 * Kept as a pure function of [WasteCategory] so the same numbers drive the
 * local Room aggregation and the cloud-synced profile, and so a future ticket
 * can retune the table in exactly one place.
 */
object ImpactFactors {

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
        // 200 g food waste composted instead of landfilled (methane avoided).
        WasteCategory.ORGANIC -> 0.050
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
        WasteCategory.ORGANIC -> 2.0
        WasteCategory.UNKNOWN -> 0.0
    }
}
