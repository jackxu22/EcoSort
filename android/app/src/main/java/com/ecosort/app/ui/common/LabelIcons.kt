package com.ecosort.app.ui.common

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import com.ecosort.app.R
import com.ecosort.app.model.WasteCategory
import java.util.Locale

/**
 * One glyph per model label (SCRUM-68, WBS 2.7.4) -- what the item *is*, where
 * [WasteCategory.icon] can only say what it is made of.
 *
 * Keyed on the label string, like every other per-item decision (see the
 * `beverage_carton` note in [WasteCategory]); `labels.txt` is the authority on
 * which labels exist. A label missing here is not an error: it falls back to
 * its category's glyph, which is also what rows written before the LiteRT swap
 * get, since they carry a category name ("plastic") rather than a model label.
 *
 * The drawables are original work, masters in `docs/icons/labels/`; licensing
 * is recorded in `docs/icons/README.md`.
 */
val LabelIconRes: Map<String, Int> = linkedMapOf(
    "plastic_bottle" to R.drawable.ic_label_plastic_bottle,
    "plastic_bag" to R.drawable.ic_label_plastic_bag,
    "plastic_food_container" to R.drawable.ic_label_plastic_food_container,
    "snack_bag" to R.drawable.ic_label_snack_bag,
    "aluminum_can" to R.drawable.ic_label_aluminum_can,
    "food_can" to R.drawable.ic_label_food_can,
    "glass_bottle" to R.drawable.ic_label_glass_bottle,
    "cardboard_box" to R.drawable.ic_label_cardboard_box,
    "paper_sheet" to R.drawable.ic_label_paper_sheet,
    "battery" to R.drawable.ic_label_battery,
)

/** The label's own drawable, or `null` when it has none. */
@DrawableRes
fun labelIconRes(label: String): Int? = LabelIconRes[label.normalisedLabel()]

/** The label's glyph, falling back to [category]'s. */
@Composable
fun labelIcon(label: String, category: WasteCategory): ImageVector =
    labelIconRes(label)?.let { ImageVector.vectorResource(it) } ?: category.icon()

/** The same normalisation [WasteCategory.fromLabel] applies. */
internal fun String.normalisedLabel(): String = trim().lowercase(Locale.ROOT)
