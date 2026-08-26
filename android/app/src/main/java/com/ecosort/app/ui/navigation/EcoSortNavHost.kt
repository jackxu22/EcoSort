package com.ecosort.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.ecosort.app.ui.history.HistoryScreen
import com.ecosort.app.ui.impact.ImpactScreen
import com.ecosort.app.ui.learn.LearnScreen
import com.ecosort.app.ui.scan.ScanScreen

@Composable
fun EcoSortNavHost(
    navController: NavHostController,
    modifier: Modifier = Modifier,
) {
    NavHost(
        navController = navController,
        startDestination = TopLevelDestination.SCAN.route,
        modifier = modifier,
    ) {
        composable(TopLevelDestination.SCAN.route) { ScanScreen() }
        composable(TopLevelDestination.LEARN.route) { LearnScreen() }
        composable(TopLevelDestination.HISTORY.route) { HistoryScreen() }
        composable(TopLevelDestination.IMPACT.route) { ImpactScreen() }
    }
}
