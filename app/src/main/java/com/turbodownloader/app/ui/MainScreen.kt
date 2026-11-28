package com.turbodownloader.app.ui

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.turbodownloader.app.TurboApp
import com.turbodownloader.app.data.AppSettings
import com.turbodownloader.app.ui.browser.BrowserScreen
import com.turbodownloader.app.ui.downloads.DownloadsScreen
import com.turbodownloader.app.ui.home.HomeScreen
import com.turbodownloader.app.ui.home.HomeViewModel
import com.turbodownloader.app.ui.library.LibraryScreen
import com.turbodownloader.app.ui.settings.SettingsScreen
import kotlinx.coroutines.launch

enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    HOME("home", "Home", Icons.Filled.Home),
    BROWSER("browser", "Browser", Icons.Filled.Language),
    DOWNLOADS("downloads", "Downloads", Icons.Filled.CloudDownload),
    LIBRARY("library", "Library", Icons.Filled.VideoLibrary),
    SETTINGS("settings", "Settings", Icons.Filled.Settings),
}

fun NavHostController.openTab(tab: Tab) {
    navigate(tab.route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
fun MainScreen(home: HomeViewModel, nav: NavHostController = rememberNavController(), startTab: Pair<String, Long>?) {
    val c = TurboApp.container
    val snackbar = remember { SnackbarHostState() }
    val homeState by home.state.collectAsStateWithLifecycle()
    val summary by c.engine.summary.collectAsStateWithLifecycle()
    val settings by c.settings.settings.collectAsStateWithLifecycle(initialValue = AppSettings(clipboardConsentAsked = true))
    val scope = rememberCoroutineScope()
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination?.route

    LaunchedEffect(startTab) {
        Tab.entries.firstOrNull { it.route == startTab?.first }?.let { nav.openTab(it) }
    }

    LaunchedEffect(homeState.message) {
        val msg = homeState.message ?: return@LaunchedEffect
        val queued = homeState.queuedTitle != null
        home.consumeMessage()
        val r = snackbar.showSnackbar(
            message = msg,
            actionLabel = if (queued) "View" else null,
            duration = SnackbarDuration.Short,
        )
        if (r == SnackbarResult.ActionPerformed) nav.openTab(Tab.DOWNLOADS)
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                Tab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = current == tab.route,
                        onClick = { nav.openTab(tab) },
                        icon = {
                            if (tab == Tab.DOWNLOADS && summary.activeCount > 0) {
                                BadgedBox(badge = { Badge { Text("${summary.activeCount}") } }) {
                                    Icon(tab.icon, contentDescription = tab.label)
                                }
                            } else {
                                Icon(tab.icon, contentDescription = tab.label)
                            }
                        },
                        label = { Text(tab.label, maxLines = 1) },
                    )
                }
            }
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            NavHost(navController = nav, startDestination = Tab.HOME.route) {
                composable(Tab.HOME.route) {
                    HomeScreen(home, needsLegacyStorage = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && settings.customFolderUri == null)
                }
                composable(Tab.BROWSER.route) {
                    BrowserScreen(onSendToDownloader = { url ->
                        home.analyzeShared(url)
                        nav.openTab(Tab.HOME)
                    })
                }
                composable(Tab.DOWNLOADS.route) { DownloadsScreen() }
                composable(Tab.LIBRARY.route) { LibraryScreen() }
                composable(Tab.SETTINGS.route) { SettingsScreen() }
            }
        }
    }

    // One-time consent for reading the clipboard.
    if (!settings.clipboardConsentAsked) {
        AlertDialog(
            onDismissRequest = { scope.launch { c.settings.setClipboardDetection(false) } },
            title = { Text("Detect copied links?") },
            text = {
                Text(
                    "Turbo Downloader can check your clipboard when you open the app and offer to analyze a " +
                        "link you copied. The clipboard is only read on this device and never uploaded. " +
                        "You can change this anytime in Settings."
                )
            },
            confirmButton = { TextButton(onClick = { scope.launch { c.settings.setClipboardDetection(true) } }) { Text("Allow") } },
            dismissButton = { TextButton(onClick = { scope.launch { c.settings.setClipboardDetection(false) } }) { Text("No thanks") } },
        )
    }
}
