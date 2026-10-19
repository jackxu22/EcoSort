package com.ecosort.app.data

import com.ecosort.app.data.local.TrashpediaDao
import com.ecosort.app.data.local.TrashpediaItemEntity
import com.ecosort.app.model.ItemPart
import com.ecosort.app.model.PartDestination
import com.ecosort.app.model.Recyclability
import com.ecosort.app.model.StepAction
import com.ecosort.app.model.TrashpediaItem
import com.ecosort.app.model.WasteCategory

/**
 * Offline lookup behind the in-camera guidance screen and the Learn tab's
 * object grid, seeded once from a small hand-curated set adapted from Zero
 * Waste Malaysia's Trashpedia (trashpedia.zerowastemalaysia.org) -- the
 * underlying facts only, rewritten in the app's own words; see
 * [TrashpediaItem]'s doc.
 *
 * [ensureSeeded] writes [SEED_ITEMS] over the table the first time this
 * repository is asked for anything, then never again for the life of the
 * process -- a few dozen rows, cheap enough that no app-startup wiring is
 * needed. Rewriting rather than seeding only an empty table is what lets an
 * edit to the seed reach installs seeded by an older build without a schema
 * bump; rows the seed no longer has are removed.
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
        dao.upsertAll(SEED_ITEMS)
        dao.deleteAllExcept(SEED_ITEMS.map { it.id })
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
                description = "Printed daily papers are still common in Malaysia—roughly 1.3 million copies " +
                    "come off the presses every day—even though most get read in under an hour before being " +
                    "set aside.",
                steps = listOf(
                    "Keep it dry and free of food stains.",
                    "Bundle loose sheets together so they don't scatter.",
                    "Put the bundle in the paper recycling bin.",
                ),
                stepActions = listOf(StepAction.DRY, StepAction.BUNDLE, StepAction.RECYCLING_BIN),
                parts = listOf(
                    ItemPart("Newspaper", "Paper", destination = PartDestination.PAPER_BIN),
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
                description = "Corrugated boxes used for shipping, moving house and general storage—strong, " +
                    "foldable, and one of the easiest paper products to recycle well.",
                steps = listOf(
                    "Peel off all tape, labels and straps. They go in general waste.",
                    "Flatten the box so it lies fully flat.",
                    "Place the flattened cardboard in the paper recycling bin.",
                ),
                stepActions = listOf(StepAction.PEEL, StepAction.FLATTEN, StepAction.RECYCLING_BIN),
                parts = listOf(
                    ItemPart("Box", "Corrugated cardboard", destination = PartDestination.PAPER_BIN),
                    ItemPart(
                        name = "Tape and labels",
                        material = "Plastic film with adhesive",
                        destination = PartDestination.GENERAL_WASTE,
                    ),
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
                note = "Mixed-material item—separate before recycling.",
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
                    "Check your local recycler accepts shredded paper before including it—shredding " +
                        "shortens the fibres, so some won't take it.",
                ),
                note = "Check local acceptance before including it with paper recycling.",
            ),

            // -- PLASTIC ------------------------------------------------------
            item(
                "plastic_bag", "Plastic bag", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                description = "The thin single-use bags handed out for groceries and takeaways—convenient " +
                    "for a few minutes' carrying, and troublesome for a long time afterward.",
                steps = listOf(
                    "Look for the number. An ordinary #4 LDPE bag can be recycled; a bag sold as " +
                        "biodegradable or compostable (#7) can't.",
                    "Shake out crumbs, rinse off any food and let it dry completely.",
                    "Put clean #4 bags in the plastic recycling bin, several stuffed into one so " +
                        "they stay together.",
                ),
                stepActions = listOf(StepAction.CHECK_NUMBER, StepAction.RINSE, StepAction.RECYCLING_BIN),
                parts = listOf(
                    ItemPart(
                        name = "Ordinary carrier bag",
                        material = "Low-density polyethylene film",
                        resinCode = 4,
                        destination = PartDestination.PLASTIC_BIN,
                    ),
                    ItemPart(
                        name = "Biodegradable or compostable bag",
                        material = "Plant-based plastic (PLA)",
                        resinCode = 7,
                        destination = PartDestination.GENERAL_WASTE,
                    ),
                ),
                note = "Bags sold as biodegradable or compostable don't mix with recyclable " +
                    "plastic. Keep them out of the plastic bin.",
                impactFact = "A plastic bag can take up to a thousand years to break down once it's in a " +
                    "landfill, and the average Malaysian gets through around 300 of them a year.",
                reductionTip = "Carrying a tote bag or backpack sturdy enough for heavier shopping means never " +
                    "needing a single-use bag at the till.",
                modelLabel = "plastic_bag",
            ),
            item(
                "plastic_takeaway_container", "Plastic takeaway container", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                description = "Disposable containers used for food delivery and takeaway meals—Malaysia got " +
                    "through about 148,000 tonnes of this kind of food packaging in 2020 alone.",
                steps = listOf(
                    "Find the number on the bottom. Only #5 PP goes in recycling; foam (#6) and " +
                        "plastic-lined paper boxes go in general waste.",
                    "Scrape out leftover food, rinse the container and let it dry.",
                    "Peel off any stick-on label.",
                    "Place #5 containers in the plastic recycling bin.",
                ),
                stepActions = listOf(
                    StepAction.CHECK_NUMBER, StepAction.RINSE, StepAction.PEEL, StepAction.RECYCLING_BIN,
                ),
                parts = listOf(
                    ItemPart(
                        name = "Clear or black tub",
                        material = "Polypropylene",
                        resinCode = 5,
                        destination = PartDestination.PLASTIC_BIN,
                    ),
                    ItemPart(
                        name = "Foam box",
                        material = "Polystyrene foam",
                        resinCode = 6,
                        destination = PartDestination.GENERAL_WASTE,
                    ),
                    ItemPart(
                        name = "Paper box with a plastic lining",
                        material = "Plastic-coated paper",
                        resinCode = 7,
                        destination = PartDestination.GENERAL_WASTE,
                    ),
                ),
                impactFact = "A meal can be fully digested in a day; the container it came in can sit in a " +
                    "landfill for centuries afterward.",
                reductionTip = "Bringing your own container when picking up or ordering takeaway skips the " +
                    "disposable one entirely—some stalls even give a small discount for it.",
                modelLabel = "plastic_food_container",
            ),
            item(
                "plastic_bottled_water", "Plastic bottled water", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                description = "The clear PET bottles used for bottled water and other drinks—lightweight and " +
                    "strong, which is exactly why they're everywhere.",
                steps = listOf(
                    "Empty it and give it a quick rinse.",
                    "Peel off the label. Labels go in general waste.",
                    "Put the bottle and its cap in the plastic recycling bin.",
                ),
                stepActions = listOf(StepAction.RINSE, StepAction.PEEL, StepAction.RECYCLING_BIN),
                parts = listOf(
                    ItemPart(
                        name = "Cap",
                        material = "Polypropylene",
                        resinCode = 5,
                        destination = PartDestination.PLASTIC_BIN,
                    ),
                    ItemPart(
                        name = "Bottle",
                        material = "Polyethylene terephthalate",
                        resinCode = 1,
                        destination = PartDestination.PLASTIC_BIN,
                    ),
                    ItemPart(
                        name = "Label",
                        material = "PVC or PET film",
                        resinCode = 3,
                        destination = PartDestination.GENERAL_WASTE,
                    ),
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
                // CONDITIONAL rather than NOT_RECYCLABLE (team decision, 2026-10):
                // Zero Waste Malaysia files it under general waste, but a few
                // soft-plastic collection points do take foil-lined film.
                "snack_packaging", "Snack packaging", WasteCategory.PLASTIC, Recyclability.CONDITIONAL,
                description = "The foil-lined wrappers and bags that chips, crackers and other snacks come in" +
                    "—built to stay sealed on a shelf for months, then used for minutes before being thrown " +
                    "away.",
                steps = listOf(
                    "Empty out any crumbs and wipe it clean.",
                    "Usually it goes in general waste: the plastic and foil layers are fused together, " +
                        "so most recyclers can't separate them.",
                    "If a soft-plastic collection point near you takes foil-lined film, drop it off " +
                        "there clean and dry instead.",
                ),
                stepActions = listOf(StepAction.EMPTY, StepAction.GENERAL_WASTE, StepAction.DROP_OFF),
                parts = listOf(
                    ItemPart(
                        name = "Wrapper",
                        material = "Plastic layers fused to aluminium foil",
                        destination = PartDestination.GENERAL_WASTE,
                    ),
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
                note = "Can have sharp edges—handle carefully when discarding.",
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
                description = "A sealed plastic cup, straw and film lid sold together as one drink—three " +
                    "different pieces that need separating before any of them can be recycled.",
                steps = listOf(
                    "Pull apart the cup, straw and sealing film.",
                    "Rinse the cup.",
                    "Sort each piece separately into the bin it belongs in.",
                ),
                note = "Multi-material item—must be separated before recycling.",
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
                steps = listOf("Not accepted by standard recycling programs—put it in general waste."),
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
                description = "Drink and food cans made of aluminium—one of the most reliably recycled " +
                    "materials there is.",
                steps = listOf(
                    "Empty the can and rinse it out.",
                    "Let it dry, then crush or flatten it to save space.",
                    "Place it in the metal recycling bin.",
                ),
                stepActions = listOf(StepAction.RINSE, StepAction.FLATTEN, StepAction.RECYCLING_BIN),
                parts = listOf(
                    ItemPart("Can", "Aluminium", destination = PartDestination.METAL_BIN),
                ),
                note = "Aluminium or steel? A magnet sticks to a steel can but not to an " +
                    "aluminium one. Both go in the metal bin.",
                impactFact = "Around three-quarters of all the aluminium ever made into cans is reportedly " +
                    "still in circulation today, because the metal can be melted down and reused indefinitely " +
                    "without losing quality.",
                reductionTip = "Shopping from a list helps avoid impulse buys that add extra cans—and extra " +
                    "packaging—you hadn't planned for.",
                modelLabel = "aluminum_can",
            ),
            item(
                "tin_can", "Tin can", WasteCategory.METAL, Recyclability.RECYCLABLE,
                description = "Steel-based food cans—soup, condensed milk and similar tinned goods—which " +
                    "hold up well and recycle just as well.",
                steps = listOf(
                    "Empty and rinse the can.",
                    "Peel off the paper label. A clean one can go in the paper bin.",
                    "Put the can in the metal recycling bin with the lid tucked inside, so its " +
                        "edge can't cut anyone.",
                ),
                stepActions = listOf(StepAction.RINSE, StepAction.PEEL, StepAction.RECYCLING_BIN),
                parts = listOf(
                    ItemPart("Lid", "Tin-coated steel", destination = PartDestination.METAL_BIN),
                    ItemPart("Can", "Tin-coated steel", destination = PartDestination.METAL_BIN),
                    ItemPart("Label", "Paper", destination = PartDestination.PAPER_BIN),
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
                note = "Sharp—handle and store carefully.",
            ),

            // -- GLASS --------------------------------------------------------
            item(
                // Was "glass_container" / "Glass container" until 2026-10: the
                // model label is glass_bottle and the detector is trained on
                // bottles, so the entry it opens is named for a bottle.
                "glass_bottle", "Glass bottle", WasteCategory.GLASS, Recyclability.RECYCLABLE,
                description = "Glass bottles for drinks, sauces and condiments—durable, reusable, and still a " +
                    "long-lived waste item once it's actually discarded.",
                steps = listOf(
                    "Take off the cap. A metal cap goes in the metal bin, a plastic one in the " +
                        "plastic bin.",
                    "Remove the label if it comes off easily.",
                    "Rinse and dry the bottle.",
                    "Place it in the glass recycling bin.",
                ),
                stepActions = listOf(StepAction.SEPARATE, StepAction.PEEL, StepAction.RINSE, StepAction.RECYCLING_BIN),
                parts = listOf(
                    ItemPart("Metal cap", "Metal", destination = PartDestination.METAL_BIN),
                    ItemPart("Plastic cap", "Plastic", destination = PartDestination.PLASTIC_BIN),
                    ItemPart("Bottle", "Glass", destination = PartDestination.GLASS_BIN),
                    ItemPart("Label", "Plastic film or paper", destination = PartDestination.GENERAL_WASTE),
                ),
                impactFact = "A glass bottle can take up to a million years to break down in the environment, " +
                    "and even longer once it's buried in a landfill.",
                reductionTip = "Looking for refill options, or reusing the bottle itself for storage, keeps it " +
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
                note = "Sharp shards can injure waste collectors—never put loose in a regular bin.",
            ),

            // -- E_WASTE --------------------------------------------------------
            item(
                "dry_cell_battery", "Dry cell battery", WasteCategory.E_WASTE, Recyclability.RECYCLABLE,
                description = "Standard single-use household batteries—AA, AAA and similar—that power " +
                    "most small electronics.",
                steps = listOf(
                    "Tape the terminals, or collect several batteries together in a small box so they can't " +
                        "short against each other.",
                    "Drop them at a battery or e-waste collection point rather than a household bin.",
                ),
                stepActions = listOf(StepAction.TAPE, StepAction.DROP_OFF),
                parts = listOf(
                    ItemPart(
                        name = "Battery",
                        material = "Zinc, carbon and manganese dioxide",
                        destination = PartDestination.DROP_OFF,
                    ),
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
                note = "Contains lead and sulfuric acid—hazardous, needs certified handling.",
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
            parts: List<ItemPart> = emptyList(),
            stepActions: List<StepAction> = emptyList(),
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
            parts = parts.takeIf { it.isNotEmpty() }?.let(::encodeParts),
            stepActions = stepActions.takeIf { it.isNotEmpty() }?.joinToString(",") { it.name },
        )

        /** `name|material|resinCode|DESTINATION` per part, one per line; see [TrashpediaItemEntity.parts]. */
        internal fun encodeParts(parts: List<ItemPart>): String = parts.joinToString("\n") { part ->
            listOf(part.name, part.material, part.resinCode?.toString().orEmpty(), part.destination.name)
                .joinToString(PART_FIELD_SEPARATOR)
        }

        internal fun decodeParts(encoded: String?): List<ItemPart> =
            encoded?.split("\n")?.filter { it.isNotBlank() }?.mapNotNull { line ->
                val fields = line.split(PART_FIELD_SEPARATOR)
                if (fields.size != 4) return@mapNotNull null
                val destination = PartDestination.entries.firstOrNull { it.name == fields[3] } ?: return@mapNotNull null
                runCatching {
                    ItemPart(fields[0], fields[1], fields[2].toIntOrNull(), destination)
                }.getOrNull()
            }.orEmpty()

        internal fun decodeStepActions(encoded: String?): List<StepAction> =
            encoded?.split(",")?.mapNotNull { name -> StepAction.entries.firstOrNull { it.name == name } }.orEmpty()

        internal const val PART_FIELD_SEPARATOR = "|"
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
    parts = RoomTrashpediaRepository.decodeParts(parts),
    stepActions = RoomTrashpediaRepository.decodeStepActions(stepActions),
)
