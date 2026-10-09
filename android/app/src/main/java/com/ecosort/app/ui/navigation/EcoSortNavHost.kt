package com.ecosort.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.ecosort.app.model.WasteCategory
import com.ecosort.app.ui.auth.LoginScreen
import com.ecosort.app.ui.auth.RegisterScreen
import com.ecosort.app.ui.dailyquiz.DailyQuizLeaderboardScreen
import com.ecosort.app.ui.dailyquiz.DailyQuizScreen
import com.ecosort.app.ui.history.HistoryScreen
import com.ecosort.app.ui.impact.ImpactScreen
import com.ecosort.app.ui.learn.LearnScreen
import com.ecosort.app.ui.map.RecycleMapScreen
import com.ecosort.app.ui.scan.ScanScreen
import com.ecosort.app.ui.trashpedia.TrashpediaDetailScreen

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
 * filter out keeps [TopLevelDestination] exactly the tabs it is. Route
 * names are kept under the "learn" prefix rather than renamed to a
 * "dailyquiz" one -- the destination is still reached from the Learn tab,
 * and nothing outside this file depends on the literal route string.
 */
object LearnDestinations {
    const val DAILY_QUIZ = "learn/daily-quiz"
    const val LEADERBOARD = "learn/leaderboard"
}

/**
 * The Trashpedia detail screen (WBS 2.6.x): pushed from a Scan detection's
 * "Learn more" button or a tile on the Learn tab's object grid, so it needs
 * one route reachable from two different tabs rather than living under
 * either one's own prefix.
 */
object TrashpediaDestinations {
    private const val BASE = "trashpedia"
    const val ITEM_ID_ARG = "itemId"
    const val DETAIL_ROUTE = "$BASE/{$ITEM_ID_ARG}"

    fun detailRoute(itemId: String) = "$BASE/$itemId"
}

/**
 * Handing a request to the Map tab. The tab's route takes no arguments --
 * one would change the route string the bottom bar matches its tabs on -- so
 * a request travels through the map entry's SavedStateHandle instead, and the
 * screen clears it once applied.
 */
object MapDestinations {
    /** A [com.ecosort.app.model.WasteCategory] to open the map filtered to. */
    const val CATEGORY_REQUEST_KEY = "map/categoryRequest"
}

/**
 * Switches to a tab exactly as tapping it in the bottom bar does: each tab
 * keeps its own back stack, and re-selecting one does not stack a copy.
 */
fun NavController.navigateToTopLevel(destination: TopLevelDestination) {
    navigate(destination.route) {
        popUpTo(graph.findStartDestination().id) {
            saveState = true
        }
        launchSingleTop = true
        restoreState = true
    }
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
        composable(TopLevelDestination.SCAN.route) {
            ScanScreen(
                onNavigateToTrashpedia = { itemId ->
                    navController.navigate(TrashpediaDestinations.detailRoute(itemId))
                },
            )
        }
        composable(TopLevelDestination.LEARN.route) {
            LearnScreen(
                onNavigateToDailyQuiz = { navController.navigate(LearnDestinations.DAILY_QUIZ) },
                onNavigateToLeaderboard = { navController.navigate(LearnDestinations.LEADERBOARD) },
                onNavigateToTrashpedia = { itemId ->
                    navController.navigate(TrashpediaDestinations.detailRoute(itemId))
                },
            )
        }
        composable(TopLevelDestination.MAP.route) { backStackEntry ->
            val savedState = backStackEntry.savedStateHandle
            val requestedCategory by savedState
                .getStateFlow<WasteCategory?>(MapDestinations.CATEGORY_REQUEST_KEY, null)
                .collectAsStateWithLifecycle()
            RecycleMapScreen(
                onNavigateToLogin = { navController.navigate(AuthDestinations.LOGIN) },
                requestedCategory = requestedCategory,
                onCategoryRequestHandled = { savedState[MapDestinations.CATEGORY_REQUEST_KEY] = null },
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

        // Reachable from both Scan ("Learn more") and the Learn tab's object
        // grid; neither owns the route, so it is declared at the top level
        // alongside them rather than nested under either.
        composable(
            route = TrashpediaDestinations.DETAIL_ROUTE,
            arguments = listOf(navArgument(TrashpediaDestinations.ITEM_ID_ARG) { type = NavType.StringType }),
        ) { backStackEntry ->
            val itemId = backStackEntry.arguments?.getString(TrashpediaDestinations.ITEM_ID_ARG)
            if (itemId != null) {
                TrashpediaDetailScreen(
                    itemId = itemId,
                    // A tab switch, not a push: the map the user lands on is
                    // the Map tab itself, highlighted in the bottom bar.
                    onFindWhereToRecycle = { category ->
                        navController.navigateToTopLevel(TopLevelDestination.MAP)
                        navController.getBackStackEntry(TopLevelDestination.MAP.route)
                            .savedStateHandle[MapDestinations.CATEGORY_REQUEST_KEY] = category
                    },
                )
            }
        }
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
