package com.ecosort.app.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.ui.graphics.vector.ImageVector
import com.ecosort.app.R

enum class TopLevelDestination(
    val route: String,
    @param:StringRes val labelRes: Int,
    val icon: ImageVector,
) {
    SCAN("scan", R.string.destination_scan, Icons.Filled.PhotoCamera),
    HISTORY("history", R.string.destination_history, Icons.Filled.History),
    STATS("stats", R.string.destination_stats, Icons.Filled.BarChart),
}
