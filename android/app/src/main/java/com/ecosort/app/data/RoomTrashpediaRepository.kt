package com.ecosort.app.data

import com.ecosort.app.data.local.TrashpediaDao
import com.ecosort.app.data.local.TrashpediaItemEntity
import com.ecosort.app.model.Recyclability
import com.ecosort.app.model.TrashpediaItem
import com.ecosort.app.model.WasteCategory

/**
 * Offline lookup behind the in-camera guidance screen and the Learn tab's
 * object grid, seeded once from a small hand-curated set adapted from Zero
 * Waste Malaysia's Trashpedia (trashpedia.zerowastemalaysia.org) -- the
 * underlying facts only, rewritten in the app's own words; see
 * [TrashpediaItem]'s doc.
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

    override suspend fun findById(id: String): TrashpediaItem? {
        ensureSeeded()
        return dao.findById(id)?.toModel()
    }

    override suspend fun findAllDetectable(): List<TrashpediaItem> {
        ensureSeeded()
        return dao.findAllDetectable().map { it.toModel() }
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
         * than forced into the wrong bucket); [TrashpediaItemEntity.modelLabel]
         * is set on the ten entries that answer one of [WasteCategory.modelLabels]
         * directly, so every real detection -- and every tile on the Learn
         * tab's object grid -- resolves to a specific item with full detail
         * rather than only a category-level guess. Those ten also carry the
         * fuller [TrashpediaItem.impactFact] / [TrashpediaItem.reductionTip]
         * content, each adapted from that item's own page on the site rather
         * than just the directory's one-line summary; the other entries exist
         * for a future browsable list and keep a short description only.
         */
        val SEED_ITEMS: List<TrashpediaItemEntity> = listOf(
            // -- PAPER --------------------------------------------------------
            item(
                "newspaper", "Newspaper", WasteCategory.PAPER, Recyclability.RECYCLABLE,
                description = "Printed daily papers are still common in Malaysia -- roughly 1.3 million copies " +
                    "come off the presses every day -- even though most get read in under an hour before being " +
                    "set aside.",
                steps = listOf(
                    "Keep it dry and free of food stains.",
                    "Bundle loose sheets together so they don't scatter.",
                    "Put the bundle in the paper recycling bin.",
                ),
                impactFact = "A digital news subscription reaches a reader the moment a story is published, " +
                    "rather than waiting for a print run and a delivery round the next morning.",
                reductionTip = "Switching to a digital subscription for news you'd otherwise get in print " +
                    "removes the newspaper from the waste stream entirely.",
                modelLabel = "paper_sheet",
            ),
            item(
                "magazine", "Magazine", WasteCategory.PAPER, Recyclability.RECYCLABLE,
                description = "Glossy periodicals, usually printed on heavier, coated paper than a newspaper.",
                steps = listOf("Recycle with paper waste; bundle a stack together with string first."),
            ),
            item(
                "cardboard_boxes", "Cardboard boxes", WasteCategory.PAPER, Recyclability.RECYCLABLE,
                description = "Corrugated boxes used for shipping, moving house and general storage -- strong, " +
                    "foldable, and one of the easiest paper products to recycle well.",
                steps = listOf(
                    "Peel off all tape, labels and straps.",
                    "Flatten the box so it lies fully flat.",
                    "Place the flattened cardboard in the paper recycling bin.",
                ),
                impactFact = "Recycling a tonne of cardboard uses around a quarter less energy and about half " +
                    "the water that making the same amount from fresh wood pulp would take. The folding box " +
                    "itself was an accident: a worker at Scottish inventor Robert Gair's factory sliced through " +
                    "a stack of paper bags, and the idea for a pre-scored, foldable box followed from it.",
                reductionTip = "Buying in person rather than online, and choosing sellers with package-free " +
                    "options, cuts down on the boxes arriving in the first place.",
                modelLabel = "cardboard_box",
            ),
            item(
                "pizza_box", "Pizza box", WasteCategory.PAPER, Recyclability.CONDITIONAL,
                description = "A corrugated box sized for a pizza, often marked by grease soaking through the " +
                    "part that sat under the food.",
                steps = listOf(
                    "Tear off any grease-soaked sections into general waste.",
                    "Recycle the clean, dry parts with paper.",
                ),
                note = "Grease contamination blocks recycling of the affected part.",
            ),
            item(
                "advertisement_flyers", "Advertisement flyers", WasteCategory.PAPER, Recyclability.RECYCLABLE,
                description = "Single-sheet promotional paper, usually unaddressed and dropped in bulk.",
                steps = listOf("Drop flyers into the paper recycling bin as-is."),
            ),
            item(
                "envelope_with_window", "Envelope with window", WasteCategory.PAPER, Recyclability.CONDITIONAL,
                description = "A paper envelope with a small plastic film panel so the address underneath " +
                    "shows through.",
                steps = listOf(
                    "Tear out the plastic window and bin it as plastic waste.",
                    "Recycle the paper part with paper waste.",
                ),
                note = "Mixed-material item -- separate before recycling.",
            ),
            item(
                "receipt", "Receipt", WasteCategory.PAPER, Recyclability.CONDITIONAL,
                description = "A short printed slip from a purchase, usually on thin thermal paper.",
                steps = listOf(
                    "Check whether it's plain paper or thermal paper.",
                    "Recycle plain, non-thermal receipts with paper; bin thermal ones as general waste.",
                ),
                note = "Thermal paper coating contains BPA.",
            ),
            item(
                "shredded_paper", "Shredded paper", WasteCategory.PAPER, Recyclability.CONDITIONAL,
                description = "Paper that's been cut into strips or confetti, usually for document security.",
                steps = listOf(
                    "Bag the shredded paper rather than tipping it in loose.",
                    "Check your local recycler accepts shredded paper before including it -- shredding " +
                        "shortens the fibres, so some won't take it.",
                ),
                note = "Check local acceptance before including it with paper recycling.",
            ),

            // -- PLASTIC ------------------------------------------------------
            item(
                "plastic_bag", "Plastic bag", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                description = "The thin single-use bags handed out for groceries and takeaways -- convenient " +
                    "for a few minutes' carrying, and troublesome for a long time afterward.",
                steps = listOf(
                    "Rinse off any food residue and let it dry completely.",
                    "Place the clean, dry bag in a soft-plastic/film collection point if one accepts it, " +
                        "otherwise in general waste.",
                ),
                impactFact = "A plastic bag can take up to a thousand years to break down once it's in a " +
                    "landfill, and the average Malaysian gets through around 300 of them a year.",
                reductionTip = "Carrying a tote bag or backpack sturdy enough for heavier shopping means never " +
                    "needing a single-use bag at the till.",
                modelLabel = "plastic_bag",
            ),
            item(
                "plastic_takeaway_container", "Plastic takeaway container", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                description = "Disposable containers used for food delivery and takeaway meals -- Malaysia got " +
                    "through about 148,000 tonnes of this kind of food packaging in 2020 alone.",
                steps = listOf(
                    "Peel off any stick-on label.",
                    "Rinse the container and let it dry fully.",
                    "Place it in the plastic recycling bin.",
                ),
                impactFact = "A meal can be fully digested in a day; the container it came in can sit in a " +
                    "landfill for centuries afterward.",
                reductionTip = "Bringing your own container when picking up or ordering takeaway skips the " +
                    "disposable one entirely -- some stalls even give a small discount for it.",
                modelLabel = "plastic_food_container",
            ),
            item(
                "plastic_bottled_water", "Plastic bottled water", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                description = "The clear PET bottles used for bottled water and other drinks -- lightweight and " +
                    "strong, which is exactly why they're everywhere.",
                steps = listOf(
                    "Peel off the label.",
                    "Rinse the bottle and let it dry.",
                    "Screw the cap back on and place it in the plastic recycling bin.",
                ),
                impactFact = "Only around 16% of PET bottles used in Malaysia actually make it back into the " +
                    "recycling stream.",
                reductionTip = "Carrying a reusable bottle and topping it up at a refill station avoids buying " +
                    "a new bottle in the first place.",
                modelLabel = "plastic_bottle",
            ),
            item(
                "plastic_straw", "Plastic straw", WasteCategory.PLASTIC, Recyclability.NOT_RECYCLABLE,
                description = "A single-use plastic tube for drinking, too small and light for most sorting " +
                    "machinery to handle.",
                steps = listOf("Put used straws in general waste."),
            ),
            item(
                "snack_packaging", "Snack packaging", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                description = "The foil-lined wrappers and bags that chips, crackers and other snacks come in " +
                    "-- built to stay sealed on a shelf for months, then used for minutes before being thrown " +
                    "away.",
                steps = listOf(
                    "Make sure the wrapper is empty and reasonably clean.",
                    "Place it in the general or soft-plastic bin, depending on what your local collection " +
                        "accepts.",
                ),
                impactFact = "Packaging like this makes up close to half of all the plastic waste generated, " +
                    "precisely because so much of it is used once and discarded immediately.",
                reductionTip = "Buying snacks loose from a bulk shop, making them at home, or choosing brands " +
                    "that use biodegradable wrapping such as rice paper or leaf-based wraps all cut this " +
                    "packaging out.",
                modelLabel = "snack_bag",
            ),
            item(
                "shampoo_soap_bottle", "Shampoo/soap bottle", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                description = "A rigid plastic bottle for a liquid toiletry, usually with a flip-top cap or pump.",
                steps = listOf(
                    "Remove the label.",
                    "Rinse and dry the bottle.",
                    "Recycle it with the cap or pump left attached.",
                ),
            ),
            item(
                "polystyrene_box", "Polystyrene box", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                description = "Lightweight expanded-foam packaging, often used to keep food or fragile items " +
                    "insulated.",
                steps = listOf(
                    "Make sure it's clean and dry.",
                    "Recycle it only if a polystyrene stream is available locally; otherwise treat it as " +
                        "general waste.",
                ),
            ),
            item(
                "clamshell_packaging", "Clamshell packaging", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                description = "A single moulded piece of plastic that folds shut over its contents, common for " +
                    "produce and takeaway salads.",
                steps = listOf("Most facilities can't sort this moulded plastic, so it usually goes to general waste."),
                note = "Can have sharp edges -- handle carefully when discarding.",
            ),
            item(
                "plastic_egg_carton", "Plastic egg carton", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                description = "A moulded plastic tray shaped to hold a dozen or so eggs.",
                steps = listOf(
                    "Rinse off any residue.",
                    "Recycle it if your local collector accepts this plastic type.",
                ),
            ),
            item(
                "bubble_tea_cup", "Bubble tea cup", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                description = "A sealed plastic cup, straw and film lid sold together as one drink -- three " +
                    "different pieces that need separating before any of them can be recycled.",
                steps = listOf(
                    "Pull apart the cup, straw and sealing film.",
                    "Rinse the cup.",
                    "Sort each piece separately into the bin it belongs in.",
                ),
                note = "Multi-material item -- must be separated before recycling.",
            ),
            item(
                "bubble_wrap", "Bubble wrap", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                description = "Cushioning film with air-filled pockets, used to protect items in transit.",
                steps = listOf(
                    "Peel off stickers or tape.",
                    "Recycle it where soft-plastic/film recycling is available; otherwise it's general waste.",
                ),
            ),
            item(
                "cling_wrap", "Cling wrap", WasteCategory.PLASTIC, Recyclability.NOT_RECYCLABLE,
                description = "A thin, clingy plastic film used to cover food.",
                steps = listOf("Not accepted by standard recycling programs -- put it in general waste."),
            ),
            item(
                "mouthwash_bottle", "Mouthwash bottle", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                description = "A rigid PET bottle for liquid mouthwash, usually with a child-resistant cap.",
                steps = listOf(
                    "Peel off the label if you can.",
                    "Rinse and dry the bottle.",
                    "Recycle it with the cap on.",
                ),
            ),

            // -- METAL --------------------------------------------------------
            item(
                "aluminium_can", "Aluminium can", WasteCategory.METAL, Recyclability.RECYCLABLE,
                description = "Drink and food cans made of aluminium -- one of the most reliably recycled " +
                    "materials there is.",
                steps = listOf(
                    "Empty the can and rinse it out.",
                    "Let it dry, then crush or flatten it to save space.",
                    "Place it in the metal recycling bin.",
                ),
                impactFact = "Around three-quarters of all the aluminium ever made into cans is reportedly " +
                    "still in circulation today, because the metal can be melted down and reused indefinitely " +
                    "without losing quality.",
                reductionTip = "Shopping from a list helps avoid impulse buys that add extra cans -- and extra " +
                    "packaging -- you hadn't planned for.",
                modelLabel = "aluminum_can",
            ),
            item(
                "tin_can", "Tin can", WasteCategory.METAL, Recyclability.RECYCLABLE,
                description = "Steel-based food cans -- soup, condensed milk and similar tinned goods -- which " +
                    "hold up well and recycle just as well.",
                steps = listOf(
                    "Empty and rinse the can.",
                    "Separate any plastic lid or sleeve from the metal body.",
                    "Put the lid back on loosely and place it in the metal recycling bin.",
                ),
                impactFact = "Tin and steel packaging can reportedly be recycled over and over without losing " +
                    "quality, while an unrecycled can takes around 50 years to break down on its own.",
                reductionTip = "Buying refills from a package-free shop, or choosing a larger can for things " +
                    "used regularly, means fewer cans overall.",
                modelLabel = "food_can",
            ),
            item(
                "aluminium_foil", "Aluminium foil", WasteCategory.METAL, Recyclability.CONDITIONAL,
                description = "Thin sheet aluminium used to wrap or cover food.",
                steps = listOf(
                    "Wipe or rinse off food residue and dry it completely.",
                    "Recycle it once clean; greasy foil goes to general waste.",
                ),
            ),
            item(
                "aluminium_cream_tube", "Aluminium cream tube", WasteCategory.METAL, Recyclability.RECYCLABLE,
                description = "A squeezable metal tube for a cream or paste, usually with a screw cap.",
                steps = listOf("Recycle the tube with its cap still on."),
            ),
            item(
                "key", "Key", WasteCategory.METAL, Recyclability.CONDITIONAL,
                description = "A small, solid metal key, usually brass or steel.",
                steps = listOf(
                    "Pop off any plastic or rubber cover first.",
                    "Recycle old metal keys with metal waste.",
                ),
            ),
            item(
                "staples", "Staples", WasteCategory.METAL, Recyclability.CONDITIONAL,
                description = "Tiny bent-wire fasteners, some plain metal and some plastic-coated.",
                steps = listOf(
                    "Test with a magnet: magnetic staples can go to a metal recycling point.",
                    "Bin plastic-coated staples as general waste.",
                ),
                note = "Sharp -- handle and store carefully.",
            ),

            // -- GLASS --------------------------------------------------------
            item(
                "glass_container", "Glass container", WasteCategory.GLASS, Recyclability.RECYCLABLE,
                description = "Glass jars and bottles used for condiments, drinks, pickles and similar -- " +
                    "durable, reusable, and still a long-lived waste item once it's actually discarded.",
                steps = listOf(
                    "Remove the label if it comes off easily.",
                    "Rinse and dry the container.",
                    "Place it in the glass recycling bin.",
                ),
                impactFact = "A glass bottle can take up to a million years to break down in the environment, " +
                    "and even longer once it's buried in a landfill.",
                reductionTip = "Looking for refill options, or reusing the jar itself for storage, keeps it " +
                    "out of the bin for a while longer.",
                modelLabel = "glass_bottle",
            ),
            item(
                "broken_glass_household_jar", "Broken glass (household jar)", WasteCategory.GLASS, Recyclability.RECYCLABLE,
                description = "A glass jar or bottle that's shattered or chipped rather than whole.",
                steps = listOf(
                    "Collect the pieces in a clear container.",
                    "Label it \"broken glass\" and put it out with recycling so handlers know to take care.",
                ),
                note = "Sharp shards can injure waste collectors -- never put loose in a regular bin.",
            ),

            // -- E_WASTE --------------------------------------------------------
            item(
                "dry_cell_battery", "Dry cell battery", WasteCategory.E_WASTE, Recyclability.RECYCLABLE,
                description = "Standard single-use household batteries -- AA, AAA and similar -- that power " +
                    "most small electronics.",
                steps = listOf(
                    "Tape the terminals, or collect several batteries together in a small box so they can't " +
                        "short against each other.",
                    "Drop them at a battery or e-waste collection point rather than a household bin.",
                ),
                impactFact = "A battery's casing can take over a century to break down, and the heavy metals " +
                    "inside can leach into groundwater and soil if it ends up in ordinary landfill.",
                reductionTip = "Switching to rechargeable batteries cuts down how many need disposing of in " +
                    "the first place.",
                modelLabel = "battery",
            ),
            item(
                "light_bulb", "Light bulb", WasteCategory.E_WASTE, Recyclability.CONDITIONAL,
                description = "A household light bulb, which may contain a small amount of mercury depending " +
                    "on the type.",
                steps = listOf(
                    "Wrap it in newspaper and label it \"light bulb\".",
                    "Take it to an e-waste or bulb recycling drop-off point.",
                ),
                note = "May contain a small amount of mercury.",
            ),
            item(
                "computer_laptop", "Computer/laptop", WasteCategory.E_WASTE, Recyclability.RECYCLABLE,
                description = "A desktop or laptop computer that's reached the end of its working life.",
                steps = listOf(
                    "Wipe or factory-reset the device first.",
                    "Hand it in at an e-waste recycling drop-off.",
                ),
            ),
            item(
                "old_car_battery", "Old car battery", WasteCategory.E_WASTE, Recyclability.RECYCLABLE,
                description = "A lead-acid vehicle battery, heavy and hazardous if handled carelessly.",
                steps = listOf("Take it to a certified e-waste/battery drop-off point rather than household trash."),
                note = "Contains lead and sulfuric acid -- hazardous, needs certified handling.",
            ),
            item(
                "printer_ink_cartridge", "Printer ink cartridge", WasteCategory.E_WASTE, Recyclability.CONDITIONAL,
                description = "A spent inkjet or toner cartridge from a home or office printer.",
                steps = listOf("Look for a manufacturer take-back program or an e-waste drop-off point rather than binning it."),
            ),
            item(
                "charging_cable", "Charging cable", WasteCategory.E_WASTE, Recyclability.CONDITIONAL,
                description = "A USB or device charging cable that no longer gets used.",
                steps = listOf("Bring old cables to an e-waste collection point rather than general waste."),
            ),
            item(
                "earphones", "Earphones", WasteCategory.E_WASTE, Recyclability.CONDITIONAL,
                description = "Wired or small electronic earphones that have stopped working or been replaced.",
                steps = listOf("Drop old earphones off at an e-waste collection point instead of household trash."),
            ),
        )

        private fun item(
            id: String,
            name: String,
            category: WasteCategory,
            recyclability: Recyclability,
            description: String,
            steps: List<String>,
            impactFact: String? = null,
            reductionTip: String? = null,
            note: String? = null,
            modelLabel: String? = null,
        ) = TrashpediaItemEntity(
            id = id,
            name = name,
            category = category.name,
            recyclability = recyclability.name,
            description = description,
            steps = steps.joinToString("\n"),
            impactFact = impactFact,
            reductionTip = reductionTip,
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
    description = description,
    steps = steps.split("\n"),
    impactFact = impactFact,
    reductionTip = reductionTip,
    note = note,
    modelLabel = modelLabel,
)
