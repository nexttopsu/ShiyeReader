package com.shiye.reader

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.shiye.reader.data.AppEvent
import com.shiye.reader.data.AppMessages
import com.shiye.reader.data.LocalNetworkAccess
import com.shiye.reader.data.Prefs
import com.shiye.reader.data.ThemeMode
import com.shiye.reader.ui.articles.ArticleDetailScreen
import com.shiye.reader.ui.articles.ArticlesScreen
import com.shiye.reader.ui.articles.ArticlesViewModel
import com.shiye.reader.ui.articles.DetailViewModel
import com.shiye.reader.ui.database.DatabaseScreen
import com.shiye.reader.ui.database.DatabaseViewModel
import com.shiye.reader.ui.favorites.FavoritesScreen
import com.shiye.reader.ui.favorites.FavoritesViewModel
import com.shiye.reader.ui.scan.ScanScreen
import com.shiye.reader.ui.settings.SettingsSheet
import com.shiye.reader.ui.theme.ShiyeTheme
import kotlinx.coroutines.flow.StateFlow
import com.shiye.reader.ui.common.ShiyeIcons

private const val ROUTE_ARTICLES = "articles"
private const val ROUTE_FAVORITES = "favorites"
private const val ROUTE_DATABASES = "databases"
private const val ROUTE_DETAIL = "article"
private const val ROUTE_SCAN = "scan"

private data class TabItem(val route: String, val label: String, val icon: ImageVector)

@Composable
fun ShiyeReaderApp(
    incoming: StateFlow<Uri?>,
    onIncomingConsumed: () -> Unit
) {
    val settings by Prefs.settings.collectAsStateWithLifecycle()

    ShiyeTheme(themeMode = settings.themeMode) {
        val navController = rememberNavController()
        val articlesViewModel: ArticlesViewModel = viewModel()
        val favoritesViewModel: FavoritesViewModel = viewModel()
        val databaseViewModel: DatabaseViewModel = viewModel()
        val databaseState by databaseViewModel.state.collectAsStateWithLifecycle()
        val snackbarHostState = remember { SnackbarHostState() }

        var settingsOpen by remember { mutableStateOf(false) }
        // 上次停留的 tab 现在按路由记（早前存下标，加了「收藏」后 1 的含义会变）
        val startRoute = remember {
            val saved = Prefs.lastTabRoute()
            if (saved == ROUTE_FAVORITES || saved == ROUTE_DATABASES) saved else ROUTE_ARTICLES
        }

        // Android 17 起访问内网（扫码导入的 192.168.x.x）要 ACCESS_LOCAL_NETWORK，
        // 没有时系统直接掐断连接、只表现为超时，所以扫码和手动输链接都先过这道闸。
        val context = LocalContext.current
        var pendingImportUrl by remember { mutableStateOf<String?>(null) }
        val localNetworkLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            val url = pendingImportUrl
            pendingImportUrl = null
            when {
                url == null -> Unit
                granted -> databaseViewModel.importFromUrl(url)
                else -> AppMessages.message(LocalNetworkAccess.DENIED_HINT)
            }
        }
        val importFromUrl: (String) -> Unit = { url ->
            if (LocalNetworkAccess.granted(context)) {
                databaseViewModel.importFromUrl(url)
            } else {
                pendingImportUrl = url
                localNetworkLauncher.launch(LocalNetworkAccess.PERMISSION)
            }
        }

        val backStackEntry by navController.currentBackStackEntryAsState()
        val currentRoute = backStackEntry?.destination?.route
        val showBottomBar = currentRoute == ROUTE_ARTICLES ||
            currentRoute == ROUTE_FAVORITES ||
            currentRoute == ROUTE_DATABASES

        // 全局提示（导入结果、切换询问、删除结果）
        LaunchedEffect(Unit) {
            AppMessages.events.collect { event ->
                when (event) {
                    is AppEvent.Message -> snackbarHostState.showSnackbar(event.text)
                    is AppEvent.AskSwitch -> {
                        val result = snackbarHostState.showSnackbar(
                            message = if (event.alreadyImported) {
                                "「${event.entry.displayName}」已经导入过了，是否切换？"
                            } else {
                                "已导入「${event.entry.displayName}」，共 ${event.entry.articleCount} 篇，是否切换？"
                            },
                            actionLabel = "切换",
                            withDismissAction = true,
                            duration = SnackbarDuration.Long
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            databaseViewModel.switchTo(event.entry.id)
                        }
                    }
                }
            }
        }

        // 文件关联：content:// 或 file:// 进来后走与「添加」完全一致的导入流程
        val uri by incoming.collectAsStateWithLifecycle()
        LaunchedEffect(uri) {
            val target = uri ?: return@LaunchedEffect
            onIncomingConsumed()
            if (target.scheme == "file") {
                val path = target.path
                if (path.isNullOrBlank()) {
                    AppMessages.message("无法读取该文件")
                } else {
                    databaseViewModel.importFromFile(java.io.File(path))
                }
            } else {
                databaseViewModel.importFromUri(target)
            }
        }

        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (showBottomBar) {
                    val tabs = listOf(
                        TabItem(ROUTE_ARTICLES, "文章", ShiyeIcons.MenuBook),
                        TabItem(ROUTE_FAVORITES, "收藏", ShiyeIcons.Bookmark),
                        TabItem(ROUTE_DATABASES, "数据库", ShiyeIcons.Storage)
                    )
                    NavigationBar {
                        tabs.forEach { tab ->
                            NavigationBarItem(
                                selected = currentRoute == tab.route,
                                onClick = {
                                    Prefs.setLastTabRoute(tab.route)
                                    if (currentRoute != tab.route) {
                                        navController.navigate(tab.route) {
                                            popUpTo(navController.graph.findStartDestination().id) {
                                                saveState = true
                                            }
                                            launchSingleTop = true
                                            restoreState = false
                                        }
                                    }
                                },
                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                label = { Text(tab.label) }
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                NavHost(
                    navController = navController,
                    startDestination = startRoute,
                    modifier = Modifier.fillMaxSize()
                ) {
                    composable(ROUTE_ARTICLES) {
                        ArticlesScreen(
                            viewModel = articlesViewModel,
                            fontScale = settings.fontScale,
                            onOpenArticle = { id -> navController.navigate("$ROUTE_DETAIL/$id") },
                            onOpenSettings = { settingsOpen = true },
                            onGoToDatabases = {
                                Prefs.setLastTabRoute(ROUTE_DATABASES)
                                navController.navigate(ROUTE_DATABASES) {
                                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                }
                            }
                        )
                    }

                    composable(ROUTE_FAVORITES) {
                        FavoritesScreen(
                            viewModel = favoritesViewModel,
                            onOpenArticle = { id -> navController.navigate("$ROUTE_DETAIL/$id") },
                            onGoToDatabases = {
                                Prefs.setLastTabRoute(ROUTE_DATABASES)
                                navController.navigate(ROUTE_DATABASES) {
                                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                }
                            }
                        )
                    }

                    composable(
                        route = "$ROUTE_DETAIL/{id}",
                        arguments = listOf(navArgument("id") { type = NavType.LongType })
                    ) {
                        val detailViewModel: DetailViewModel = viewModel()
                        ArticleDetailScreen(
                            viewModel = detailViewModel,
                            onBack = { navController.popBackStack() },
                            onRemoved = { ids ->
                                articlesViewModel.removeLocally(ids)
                                navController.popBackStack()
                            }
                        )
                    }

                    composable(ROUTE_DATABASES) {
                        DatabaseScreen(
                            viewModel = databaseViewModel,
                            onScan = { navController.navigate(ROUTE_SCAN) },
                            onImportUrl = importFromUrl
                        )
                    }

                    composable(ROUTE_SCAN) {
                        ScanScreen(
                            onBack = { navController.popBackStack() },
                            onImportUrl = { url ->
                                navController.popBackStack()
                                importFromUrl(url)
                            }
                        )
                    }
                }

                if (databaseState.importing || databaseState.download != null) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter),
                        color = androidx.compose.material3.MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        if (settingsOpen) {
            SettingsSheet(onDismiss = { settingsOpen = false })
        }
    }
}
