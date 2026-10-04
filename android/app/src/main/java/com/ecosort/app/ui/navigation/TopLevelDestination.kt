package com.ecosort.app.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.ui.graphics.vector.ImageVector
import com.ecosort.app.R

enum class TopLevelDestination(
    val route: String,
    @param:StringRes val labelRes: Int,
    val icon: ImageVector,
) {
    SCAN("scan", R.string.destination_scan, Icons.Filled.PhotoCamera),
    LEARN("learn", R.string.destination_learn, Icons.AutoMirrored.Filled.MenuBook),
    MAP("map", R.string.destination_map, Icons.Filled.Map),
    HISTORY("history", R.string.destination_history, Icons.Filled.History),
    IMPACT("impact", R.string.destination_impact, Icons.Filled.EmojiEvents),
}
