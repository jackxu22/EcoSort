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
    /** What the item is made of, part by part, and where each part goes. Empty when not curated. */
    val parts: List<ItemPart> = emptyList(),
    /** One per entry of [steps] when curated, picking each step's picture; empty otherwise. */
    val stepActions: List<StepAction> = emptyList(),
) {
    /** [steps] paired with their [stepActions]; a step with no action gets a plain numbered card. */
    val disposalSteps: List<DisposalStep>
        get() = steps.mapIndexed { index, text -> DisposalStep(stepActions.getOrNull(index), text) }
}

data class DisposalStep(val action: StepAction?, val text: String)

/**
 * What a disposal step asks the user to do. It only chooses the step's
 * picture; the instruction itself is always the step's own text.
 */
enum class StepAction {
    /** Read the recycling number moulded or printed on the item. */
    CHECK_NUMBER,
    EMPTY,
    RINSE,
    DRY,
    /** Peel off a label, tape or sticker. */
    PEEL,
    /** Take parts of different materials apart (a cap off a bottle). */
    SEPARATE,
    FLATTEN,
    BUNDLE,
    /** Tape over a battery's terminals. */
    TAPE,
    /** Into the item's own recycling bin. */
    RECYCLING_BIN,
    /** To a collection point rather than any household bin. */
    DROP_OFF,
    GENERAL_WASTE,
}

/** Where one part of an item goes once it has been taken apart. */
enum class PartDestination { PAPER_BIN, PLASTIC_BIN, METAL_BIN, GLASS_BIN, DROP_OFF, GENERAL_WASTE }

/**
 * One part of an item: "Cap", "#5 PP", plastic bin. [resinCode] is the 1-7
 * resin identification code moulded into plastics, null for everything else.
 * For an item that comes in several kinds (a takeaway box can be PP, foam or
 * coated paper), each kind is a part, named for how to tell it apart.
 */
data class ItemPart(
    val name: String,
    val material: String,
    val resinCode: Int? = null,
    val destination: PartDestination,
) {
    init {
        require(resinCode == null || resinCode in 1..7) { "resin code must be 1-7: $resinCode" }
    }
}

/**
 * The plastic resin codes and which ones Malaysian collectors take, per Zero
 * Waste Malaysia's Trashpedia: #1 PET, #2 HDPE, #4 LDPE and #5 PP go in the
 * plastic bin; #3 PVC, #6 PS and #7 "other" (including "biodegradable" PLA)
 * go in general waste. Trashpedia names no region of its own; collectors
 * differ by area, which the screen says.
 */
object PlasticCodes {
    val names: Map<Int, String> = linkedMapOf(
        1 to "PET",
        2 to "HDPE",
        3 to "PVC",
        4 to "LDPE",
        5 to "PP",
        6 to "PS",
        7 to "Other",
    )

    val recyclable: Set<Int> = setOf(1, 2, 4, 5)

    fun isRecyclable(code: Int): Boolean = code in recyclable
}
