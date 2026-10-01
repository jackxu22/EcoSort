package com.ecosort.app.model

/**
 * How confidently an item can be put in a recycling bin as-is (the Trashpedia
 * guidance screen).
 *
 * [CONDITIONAL] is the common case for real household items -- most things
 * are recyclable only after a prep step (rinsed, dried, label removed) or only
 * through a specific stream that not every kerbside bin runs. Collapsing that
 * into a plain yes/no would misinform on exactly the items that need the
 * guidance most.
 */
enum class Recyclability { RECYCLABLE, NOT_RECYCLABLE, CONDITIONAL }

/**
 * One entry in the offline Trashpedia lookup: a specific household item, not
 * a [WasteCategory] -- "plastic bottled water" and "plastic straw" are both
 * PLASTIC but need different instructions.
 *
 * [modelLabel] is set only for the entries that answer one of
 * [WasteCategory.modelLabels] directly -- see `RoomTrashpediaRepository`'s
 * seed data, which covers all ten. That is what lets a live detection resolve
 * straight to a specific item instead of only a category, and what the Learn
 * tab's object grid lists one tile per. Entries with no [modelLabel] exist for
 * a future browsable Trashpedia list and are not reachable from the app today.
 *
 * Content is adapted, in the app's own words, from Zero Waste Malaysia's
 * Trashpedia (trashpedia.zerowastemalaysia.org) -- the underlying facts only,
 * never their text -- and credited via [com.ecosort.app.R.string.trashpedia_source_attribution]
 * wherever an entry is shown. [description], [impactFact] and [reductionTip]
 * are filled in with real detail only for the ten [modelLabel] entries, the
 * ones the detail screen can actually be opened for; the rest carry a short
 * placeholder until a browsable list needs them too.
 */
data class TrashpediaItem(
    val id: String,
    val name: String,
    val category: WasteCategory,
    val recyclability: Recyclability,
    val description: String,
    val steps: List<String>,
    val impactFact: String?,
    val reductionTip: String?,
    val note: String?,
    val modelLabel: String?,
)
