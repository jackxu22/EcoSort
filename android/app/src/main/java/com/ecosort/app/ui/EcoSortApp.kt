package com.ecosort.app.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.ecosort.app.R
import com.ecosort.app.ui.navigation.AuthDestinations
import com.ecosort.app.ui.navigation.EcoSortNavHost
import com.ecosort.app.ui.navigation.LearnDestinations
import com.ecosort.app.ui.navigation.TrashpediaDestinations
import com.ecosort.app.ui.navigation.TopLevelDestination

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EcoSortApp() {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    val currentTopLevel = TopLevelDestination.entries.firstOrNull { destination ->
        currentDestination?.hierarchy?.any { it.route == destination.route } == true
    }

    // Auth screens are full-screen flows pushed from the Impact header: the
    // bottom bar and the top-level title would only distract from the form,
    // and hiding them makes the soft-gate feel like a deliberate detour
    // rather than a tab that lost its chrome.
    val isAuthScreen = currentDestination?.route == AuthDestinations.LOGIN ||
        currentDestination?.route == AuthDestinations.REGISTER

    // Neither the Daily Quiz nor its leaderboard is a bottom-bar destination
    // (see LearnDestinations), so currentTopLevel is null on both -- that is
    // also exactly when the top bar needs its own back arrow, since unlike
    // the auth flow this pair keeps the bottom bar (and its lack of a
    // highlighted tab) on screen rather than hiding the chrome.
    val titleRes = when (currentDestination?.route) {
        LearnDestinations.DAILY_QUIZ -> R.string.dailyquiz_entry_title
        LearnDestinations.LEADERBOARD -> R.string.dailyquiz_leaderboard_title
        TrashpediaDestinations.DETAIL_ROUTE -> R.string.trashpedia_detail_title
        else -> R.string.app_name
    }

    // Only pushed screens get a top bar, and it is there for the back arrow.
    // The four tabs draw their own title in the content (ScreenHeader): a bar
    // that repeated the name of the tab just tapped cost 64dp on every screen,
    // most of all on Scan, where the camera needs the room. With no top bar the
    // Scaffold's inner padding carries the status-bar inset instead.
    // `currentDestination != null`: before the graph resolves its start
    // destination on a cold launch, currentTopLevel is null too, and the bar
    // would flash over Scan for a frame.
    val showTopBar = !isAuthScreen && currentDestination != null && currentTopLevel == null

    Scaffold(
        topBar = {
            if (showTopBar) {
                CenterAlignedTopAppBar(
                    title = { Text(stringResource(titleRes)) },
                    navigationIcon = {
                        IconButton(onClick = { navController.popBackStack() }) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.nav_back),
                            )
                        }
                    },
                )
            }
        },
        bottomBar = {
            if (!isAuthScreen) {
                NavigationBar {
                    TopLevelDestination.entries.forEach { destination ->
                        NavigationBarItem(
                            selected = destination == currentTopLevel,
                            onClick = {
                                navController.navigate(destination.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(destination.icon, contentDescription = null) },
                            label = { Text(stringResource(destination.labelRes)) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        // Scan runs its camera up under the status bar, so it takes only the
        // bottom inset; everything else keeps the full inner padding.
        val drawsUnderStatusBar = currentTopLevel == TopLevelDestination.SCAN
        EcoSortNavHost(
            navController = navController,
            modifier = if (drawsUnderStatusBar) {
                Modifier.padding(bottom = innerPadding.calculateBottomPadding())
            } else {
                Modifier.padding(innerPadding)
            },
        )
    }
}
