package com.ecosort.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.ecosort.app.ui.auth.LoginScreen
import com.ecosort.app.ui.auth.RegisterScreen
import com.ecosort.app.ui.dailyquiz.DailyQuizLeaderboardScreen
import com.ecosort.app.ui.dailyquiz.DailyQuizScreen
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

/**
 * Routes for the Daily Quiz and its leaderboard (WBS 2.4.4, SCRUM-60).
 *
 * Pushed from the Learn tab rather than given their own bottom-bar spot, for
 * the same reason [AuthDestinations] is separate: neither is a place a user
 * lands on cold start, and giving the bottom bar a route it never needs to
 * filter out keeps [TopLevelDestination] exactly the four tabs it is. Route
 * names are kept under the "learn" prefix rather than renamed to a
 * "dailyquiz" one -- the destination is still reached from the Learn tab,
 * and nothing outside this file depends on the literal route string.
 */
object LearnDestinations {
    const val DAILY_QUIZ = "learn/daily-quiz"
    const val LEADERBOARD = "learn/leaderboard"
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
        composable(TopLevelDestination.LEARN.route) {
            LearnScreen(
                onNavigateToDailyQuiz = { navController.navigate(LearnDestinations.DAILY_QUIZ) },
                onNavigateToLeaderboard = { navController.navigate(LearnDestinations.LEADERBOARD) },
            )
        }
        composable(TopLevelDestination.HISTORY.route) { HistoryScreen() }

        // Pushed from LearnScreen's Daily Quiz entry card; both pop back to
        // Learn rather than navigating forward, same as the auth pair below.
        composable(LearnDestinations.DAILY_QUIZ) {
            DailyQuizScreen(
                onNavigateToLeaderboard = {
                    navController.navigate(LearnDestinations.LEADERBOARD) {
                        popUpTo(TopLevelDestination.LEARN.route)
                    }
                },
            )
        }
        composable(LearnDestinations.LEADERBOARD) { DailyQuizLeaderboardScreen() }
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
