package com.ecosort.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.ecosort.app.ui.auth.LoginScreen
import com.ecosort.app.ui.auth.RegisterScreen
import com.ecosort.app.ui.history.HistoryScreen
import com.ecosort.app.ui.impact.ImpactScreen
import com.ecosort.app.ui.learn.LearnScreen
import com.ecosort.app.ui.scan.ScanScreen

/**
 * Routes for the authentication screens.
 *
 * Kept separate from [TopLevelDestination] because auth screens are not
 * bottom-bar destinations: they are pushed onto the back stack from the
 * Impact header and pop themselves on success. Giving them their own route
 * constants means the bottom bar never has to filter them out.
 */
object AuthDestinations {
    const val LOGIN = "auth/login"
    const val REGISTER = "auth/register"
}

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
        composable(TopLevelDestination.IMPACT.route) {
            ImpactScreen(
                onNavigateToLogin = { navController.navigate(AuthDestinations.LOGIN) },
            )
        }

        // Soft-gated auth: reachable from the Impact header, never the start
        // destination. On success both screens pop back to wherever the user
        // came from rather than navigating forward, so the back stack stays
        // clean and the bottom bar reappears immediately.
        composable(AuthDestinations.LOGIN) {
            LoginScreen(
                onNavigateToRegister = {
                    navController.navigate(AuthDestinations.REGISTER) {
                        popUpTo(AuthDestinations.LOGIN) { inclusive = true }
                    }
                },
                onAuthSuccess = { navController.popBackStack() },
            )
        }
        composable(AuthDestinations.REGISTER) {
            RegisterScreen(
                onNavigateToLogin = {
                    navController.navigate(AuthDestinations.LOGIN) {
                        popUpTo(AuthDestinations.REGISTER) { inclusive = true }
                    }
                },
                onAuthSuccess = { navController.popBackStack() },
            )
        }
    }
}
