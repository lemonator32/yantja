package com.yantja.app.navigation

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.yantja.app.R
import com.yantja.app.feature.calendar.CalendarScreen
import com.yantja.app.feature.map.MapScreen
import com.yantja.app.feature.settings.SettingsScreen
import com.yantja.app.feature.timeline.TimelineScreen
import kotlin.reflect.KClass

enum class TopLevelDestination(
    val route: Any,
    val routeClass: KClass<*>,
    @StringRes val label: Int,
    val icon: ImageVector,
) {
    Timeline(TimelineRoute, TimelineRoute::class, R.string.destination_timeline, Icons.Filled.Home),
    Calendar(CalendarRoute, CalendarRoute::class, R.string.destination_calendar, Icons.Filled.DateRange),
    Map(MapRoute, MapRoute::class, R.string.destination_map, Icons.Filled.Place),
    Settings(SettingsRoute, SettingsRoute::class, R.string.destination_settings, Icons.Filled.Settings),
}

@Composable
fun YantjaAppShell(navController: NavHostController = rememberNavController()) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    Scaffold(
        bottomBar = {
            NavigationBar {
                TopLevelDestination.entries.forEach { destination ->
                    val selected = currentDestination?.hierarchy?.any { it.hasRoute(destination.routeClass) } == true
                    NavigationBarItem(
                        selected = selected,
                        onClick = { navController.navigateToTopLevel(destination) },
                        // The label already names the item for TalkBack, so the icon is decorative.
                        icon = { Icon(destination.icon, contentDescription = null) },
                        label = { Text(stringResource(destination.label)) },
                    )
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = TimelineRoute,
            modifier = Modifier.padding(innerPadding),
        ) {
            composable<TimelineRoute> { TimelineScreen() }
            composable<CalendarRoute> { CalendarScreen() }
            composable<MapRoute> { MapScreen() }
            composable<SettingsRoute> { SettingsScreen() }
        }
    }
}

private fun NavHostController.navigateToTopLevel(destination: TopLevelDestination) {
    navigate(destination.route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
