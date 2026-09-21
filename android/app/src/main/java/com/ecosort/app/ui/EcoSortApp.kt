package com.ecosort.app.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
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

    Scaffold(
        topBar = {
            if (!isAuthScreen) {
                CenterAlignedTopAppBar(
                    title = { Text(stringResource(currentTopLevel?.labelRes ?: R.string.app_name)) },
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
        EcoSortNavHost(
            navController = navController,
            modifier = Modifier.padding(innerPadding),
        )
    }
}
