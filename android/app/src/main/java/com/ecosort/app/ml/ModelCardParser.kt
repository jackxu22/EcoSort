package com.ecosort.app.ml

import org.json.JSONArray
import org.json.JSONObject

/**
 * Reads `model_card.json` into a [ModelCard].
 *
 * Every default here is chosen to *fail* [ModelCard.disagreements] rather than
 * to pass it. A card missing `output.coords` is a card that does not say where
 * its boxes are, and treating that as "pixels, presumably" is how you ship an
 * app that draws every box in the wrong place.
 */
object ModelCardParser {

    fun parse(json: String): ModelCard {
        val root = JSONObject(json)
        val input = root.optJSONObject("input") ?: JSONObject()
        val output = root.optJSONObject("output") ?: JSONObject()
        return ModelCard(
            version = root.optString("version", ""),
            classesVersion = root.optString("classes_version", ""),
            input = ModelCard.Input(
                shape = input.optJSONArray("shape").toIntList(),
                layout = input.optString("layout", ""),
                dtype = input.optString("dtype", ""),
                normalize = input.optString("normalize", ""),
            ),
            output = ModelCard.Output(
                shape = output.optJSONArray("shape").toIntList(),
                format = output.optString("format", ""),
                coords = output.optString("coords", ""),
                // Absent means unknown, and unknown means the app must not
                // assume the export fused NMS for it.
                nmsRequired = output.optBoolean("nms_required", true),
                confThreshold = output.optDouble("conf_threshold", Double.NaN).toFloat(),
                nmsIou = output.optDouble("nms_iou", Double.NaN).toFloat(),
            ),
            classes = root.optJSONArray("classes").toStringList(),
        )
    }

    private fun JSONArray?.toIntList(): List<Int> =
        if (this == null) emptyList() else List(length()) { optInt(it) }

    private fun JSONArray?.toStringList(): List<String> =
        if (this == null) emptyList() else List(length()) { optString(it) }
}
