package com.yantja.app.navigation

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.consumeWindowInsets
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
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.dialog
import androidx.navigation.compose.rememberNavController
import com.yantja.app.R
import com.yantja.app.feature.backup.BackupRoute as BackupScreenRoute
import com.yantja.app.feature.calendar.CalendarRoute as CalendarScreenRoute
import com.yantja.app.feature.calendar.OnThisDayRoute as OnThisDayScreenRoute
import com.yantja.app.feature.entry.EntryRoute as EntryScreenRoute
import com.yantja.app.feature.export.ExportRoute as ExportScreenRoute
import com.yantja.app.feature.export.share.ShareRoute as ShareDialogRoute
import com.yantja.app.feature.importer.ImportRoute as ImportScreenRoute
import com.yantja.app.feature.journals.JournalsRoute as JournalsScreenRoute
import com.yantja.app.feature.map.MapRoute as MapScreenRoute
import com.yantja.app.feature.search.SearchRoute as SearchScreenRoute
import com.yantja.app.feature.settings.SettingsRoute as SettingsScreenRoute
import com.yantja.app.feature.tags.TagsRoute as TagsScreenRoute
import com.yantja.app.feature.timeline.TimelineRoute as TimelineScreenRoute
import com.yantja.app.feature.trash.TrashRoute as TrashScreenRoute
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
    // The entry, search, tags, journals, trash, import and On This Day screens are full-screen; only top-level
    // destinations show the bar.
    val showBottomBar = currentDestination == null ||
        TopLevelDestination.entries.any { currentDestination.isOn(it) }

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    TopLevelDestination.entries.forEach { destination ->
                        NavigationBarItem(
                            selected = currentDestination?.isOn(destination) == true,
                            onClick = { navController.navigateToTopLevel(destination) },
                            // The label already names the item for TalkBack, so the icon is decorative.
                            icon = { Icon(destination.icon, contentDescription = null) },
                            label = { Text(stringResource(destination.label)) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = TimelineRoute,
            // Screens draw their own top bars, so only the bottom inset is applied here.
            modifier = Modifier
                .padding(bottom = innerPadding.calculateBottomPadding())
                .consumeWindowInsets(innerPadding),
        ) {
            composable<TimelineRoute> {
                TimelineScreenRoute(
                    onOpenEntry = { navController.navigate(EntryRoute(entryId = it)) },
                    onNewEntry = { journalId -> navController.navigate(EntryRoute(journalId = journalId)) },
                    onManageJournals = { navController.navigate(JournalsRoute) },
                    onOpenOnThisDay = { navController.navigate(OnThisDayRoute) },
                    onSearch = { navController.navigate(SearchRoute()) },
                )
            }
            composable<SearchRoute> {
                SearchScreenRoute(
                    onBack = { navController.popBackStack() },
                    onOpenEntry = { navController.navigate(EntryRoute(entryId = it)) },
                    onBrowseTags = { navController.navigate(TagsRoute) },
                )
            }
            composable<TagsRoute> {
                TagsScreenRoute(
                    onBack = { navController.popBackStack() },
                    onOpenTag = { navController.navigate(SearchRoute(tagId = it)) },
                )
            }
            composable<CalendarRoute> {
                CalendarScreenRoute(
                    onOpenEntry = { navController.navigate(EntryRoute(entryId = it)) },
                    onNewEntryOn = { navController.navigate(EntryRoute(date = it.toString())) },
                )
            }
            composable<OnThisDayRoute> {
                OnThisDayScreenRoute(
                    onBack = { navController.popBackStack() },
                    onOpenEntry = { navController.navigate(EntryRoute(entryId = it)) },
                )
            }
            composable<MapRoute> { MapScreenRoute(onOpenEntry = { navController.navigate(EntryRoute(entryId = it)) }) }
            composable<SettingsRoute> {
                SettingsScreenRoute(
                    onOpenJournals = { navController.navigate(JournalsRoute) },
                    onOpenTrash = { navController.navigate(TrashRoute) },
                    onOpenImport = { navController.navigate(ImportRoute) },
                    onOpenTags = { navController.navigate(TagsRoute) },
                    onOpenExport = { navController.navigate(ExportRoute()) },
                    onOpenBackup = { navController.navigate(BackupRoute) },
                )
            }
            composable<BackupRoute> { BackupScreenRoute(onBack = { navController.popBackStack() }) }
            composable<ExportRoute> { ExportScreenRoute(onBack = { navController.popBackStack() }) }
            composable<ImportRoute> {
                ImportScreenRoute(
                    onBack = { navController.popBackStack() },
                    onOpenEntry = { navController.navigate(EntryRoute(entryId = it)) },
                )
            }
            composable<EntryRoute> {
                EntryScreenRoute(
                    onBack = { navController.popBackStack() },
                    onOpenEntry = { navController.navigate(EntryRoute(entryId = it)) },
                    onExportEntry = { navController.navigate(ExportRoute(entryId = it)) },
                    onShareEntry = { navController.navigate(ShareRoute(entryId = it)) },
                )
            }
            dialog<ShareRoute> { ShareDialogRoute(onDismiss = { navController.popBackStack() }) }
            composable<JournalsRoute> { JournalsScreenRoute(onBack = { navController.popBackStack() }) }
            composable<TrashRoute> { TrashScreenRoute(onBack = { navController.popBackStack() }) }
        }
    }
}

private fun NavDestination.isOn(destination: TopLevelDestination) =
    hierarchy.any { it.hasRoute(destination.routeClass) }

private fun NavHostController.navigateToTopLevel(destination: TopLevelDestination) {
    navigate(destination.route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
