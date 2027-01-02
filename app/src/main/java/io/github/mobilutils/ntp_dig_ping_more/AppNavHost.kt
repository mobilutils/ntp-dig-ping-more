package io.github.mobilutils.ntp_dig_ping_more

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Http
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WifiFind
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import io.github.mobilutils.ntp_dig_ping_more.deviceinfo.DeviceInfoScreen
import io.github.mobilutils.ntp_dig_ping_more.di.AppContainer
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import io.github.mobilutils.ntp_dig_ping_more.logging.LoggingConfig
import io.github.mobilutils.ntp_dig_ping_more.logging.QuickLogPeekMode
import io.github.mobilutils.ntp_dig_ping_more.logging.QuickLogsBottomSheet
import io.github.mobilutils.ntp_dig_ping_more.navigation.ActivityScreen
import io.github.mobilutils.ntp_dig_ping_more.navigation.ActivitySegment
import io.github.mobilutils.ntp_dig_ping_more.navigation.PendingToolShortcutStore
import io.github.mobilutils.ntp_dig_ping_more.navigation.ToolsHomeScreen
import io.github.mobilutils.ntp_dig_ping_more.presets.LocalNavigateToPresets
import io.github.mobilutils.ntp_dig_ping_more.presets.LocalRunCompiledBulk
import io.github.mobilutils.ntp_dig_ping_more.presets.PendingBulkLaunchStore
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetManagementScreen
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetMgmtTab
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.ProxyConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ContextStrip
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ContextStripWithQuickSheets
import io.github.mobilutils.ntp_dig_ping_more.ui.components.LocalNavEntryKey
import io.github.mobilutils.ntp_dig_ping_more.ui.components.LocalTopBarActionsRegistry
import io.github.mobilutils.ntp_dig_ping_more.ui.components.rememberTopBarActionsRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.lang.ref.WeakReference
import java.net.URLEncoder

// ─────────────────────────────────────────────────────────────────────────────
// Navigation shell test tags & CompositionLocals
// ─────────────────────────────────────────────────────────────────────────────

object NavShellTestTags {
    const val TOP_BAR_BACK_BUTTON = "nav_shell_top_bar_back"
    const val TOP_BAR_HISTORY_BUTTON = "nav_shell_top_bar_history"
    const val TOP_BAR_PRESET_STAR_BUTTON = "nav_shell_top_bar_preset_star"
    const val TOP_BAR_SHARE_BUTTON = "nav_shell_top_bar_share"
    const val TOP_BAR_QUICK_LOGS_BUTTON = "nav_shell_top_bar_quick_logs"
    const val TOOLS_HOME_LIST = "tools_home_list"
    const val ACTIVITY_SCREEN = "activity_screen"

    fun toolTileTag(route: String): String = "tools_home_tile_$route"
}

internal val LocalAppNavController = staticCompositionLocalOf<NavHostController?> { null }

/** Weak holder used by instrumented tests to drive parameterized route navigation on [MainActivity]. */
internal object AppNavTestingHooks {
    @Volatile
    private var controllerRef: WeakReference<NavHostController>? = null

    var navController: NavHostController?
        get() = controllerRef?.get()
        set(value) {
            controllerRef = value?.let { WeakReference(it) }
        }
}

internal const val NAV_ARG_TARGET = "target"
internal const val NAV_ARG_AUTO_RUN = "autoRun"
internal const val NAV_ARG_SUBNET = "subnet"

// ─────────────────────────────────────────────────────────────────────────────
// Navigation destinations
// ─────────────────────────────────────────────────────────────────────────────

sealed class AppScreen(
    val route: String,
    @param:StringRes val labelResId: Int,
    val icon: ImageVector,
    @param:StringRes val tabLabelResId: Int = labelResId,
) {
    object ToolsHome : AppScreen("tools_home", R.string.nav_tools, Icons.Filled.Apps)
    object NtpCheck : AppScreen("ntp_check", R.string.nav_ntp_check, Icons.Filled.NetworkCheck)
    object DigTest : AppScreen("dig_test", R.string.nav_dig_test, Icons.Filled.Dns)
    object Ping : AppScreen("ping", R.string.nav_ping, Icons.Filled.Terminal)
    object Traceroute : AppScreen("traceroute", R.string.nav_traceroute, Icons.Filled.Route)
    object PortScanner : AppScreen("port_scanner", R.string.nav_port_scanner, Icons.Filled.Search)
    object LanScanner : AppScreen("lan_scanner", R.string.nav_lan_scanner, Icons.Filled.WifiFind)
    object GoogleTimeSync : AppScreen("google_time_sync", R.string.nav_google_time_sync, Icons.Filled.AccessTime)
    object HttpsCert : AppScreen("https_cert", R.string.nav_https_cert, Icons.Filled.Lock)
    object Curl : AppScreen("curl", R.string.nav_curl, Icons.Filled.Http)
    object DeviceInfo : AppScreen("device_info", R.string.nav_device_info, Icons.Filled.Info)
    object BulkActions : AppScreen(
        route = "bulk_actions",
        labelResId = R.string.nav_bulk_actions,
        icon = Icons.Filled.Bolt,
        tabLabelResId = R.string.nav_bulk_actions_tab,
    )
    object Activity : AppScreen("activity", R.string.nav_activity, Icons.Filled.History)
    object ShowMdmConfigurations : AppScreen("show_mdm_configurations", R.string.nav_show_mdm_configs, Icons.Filled.AdminPanelSettings)
    object Settings : AppScreen(
        route = "settings",
        labelResId = R.string.nav_manage,
        icon = Icons.Filled.Tune,
        tabLabelResId = R.string.nav_manage,
    )
    object Presets : AppScreen("presets", R.string.nav_presets, Icons.Filled.Bookmarks)
    object AppLogs : AppScreen("app_logs", R.string.nav_app_logs, Icons.Filled.Description)

    companion object {
        /** Alias for the `Manage` primary tab backed by the preserved `"settings"` route. */
        val Manage: AppScreen get() = Settings
    }
}

enum class SettingsSection {
    PRESETS,
    NETWORK,
    CUSTOM_DNS,
    PROXY,
    BULK_ACTIONS,
    LOGGING,
    GENERAL,
    MDM,
}

internal val toolAppScreens = listOf(
    AppScreen.NtpCheck,
    AppScreen.DigTest,
    AppScreen.Ping,
    AppScreen.Traceroute,
    AppScreen.PortScanner,
    AppScreen.LanScanner,
    AppScreen.GoogleTimeSync,
    AppScreen.HttpsCert,
    AppScreen.Curl,
    AppScreen.DeviceInfo,
)

internal val hostTargetToolScreens = setOf(
    AppScreen.NtpCheck,
    AppScreen.DigTest,
    AppScreen.Ping,
    AppScreen.Traceroute,
    AppScreen.PortScanner,
    AppScreen.HttpsCert,
    AppScreen.Curl,
)

internal val allAppScreens = listOf(
    AppScreen.ToolsHome,
    AppScreen.NtpCheck,
    AppScreen.DigTest,
    AppScreen.Ping,
    AppScreen.Traceroute,
    AppScreen.PortScanner,
    AppScreen.LanScanner,
    AppScreen.GoogleTimeSync,
    AppScreen.HttpsCert,
    AppScreen.Curl,
    AppScreen.DeviceInfo,
    AppScreen.BulkActions,
    AppScreen.Activity,
    AppScreen.ShowMdmConfigurations,
    AppScreen.Settings,
    AppScreen.Presets,
    AppScreen.AppLogs,
)

internal val primaryNavItems = listOf(
    AppScreen.ToolsHome,
    AppScreen.BulkActions,
    AppScreen.Activity,
    AppScreen.Manage,
)

internal const val SETTINGS_ROUTE_PATTERN = "settings?section={section}"
internal const val PRESETS_ROUTE_PATTERN = "presets?tab={tab}"
internal const val APP_LOGS_ROUTE_PATTERN = "app_logs?category={category}"

// ─────────────────────────────────────────────────────────────────────────────
// Pure Route Builders & 4-Tab Hierarchy Helpers
// ─────────────────────────────────────────────────────────────────────────────

internal fun encodeNavQueryParam(raw: String): String =
    URLEncoder.encode(raw, Charsets.UTF_8.name()).replace("+", "%20")

internal fun baseRouteOf(routePatternOrUri: String?): String? =
    routePatternOrUri?.substringBefore('?')?.trim()?.takeIf { it.isNotEmpty() }

internal fun resolveAppScreenForRoute(route: String?): AppScreen? {
    val base = baseRouteOf(route) ?: return null
    return allAppScreens.firstOrNull { it.route == base }
}

internal fun primaryTabForRoute(route: String?): AppScreen {
    val screen = resolveAppScreenForRoute(route) ?: return AppScreen.ToolsHome
    return when (screen) {
        AppScreen.ToolsHome -> AppScreen.ToolsHome
        in toolAppScreens -> AppScreen.ToolsHome
        AppScreen.BulkActions -> AppScreen.BulkActions
        AppScreen.Activity,
        AppScreen.AppLogs -> AppScreen.Activity
        AppScreen.Settings,
        AppScreen.Presets,
        AppScreen.ShowMdmConfigurations -> AppScreen.Manage
        else -> AppScreen.ToolsHome
    }
}

internal fun isPrimaryTabSelected(tab: AppScreen, currentRoute: String?): Boolean =
    primaryTabForRoute(currentRoute) == tab

internal fun isChildDestinationRoute(route: String?): Boolean {
    val screen = resolveAppScreenForRoute(route) ?: return false
    return screen in toolAppScreens ||
        screen == AppScreen.Presets ||
        screen == AppScreen.ShowMdmConfigurations ||
        screen == AppScreen.AppLogs
}

internal fun shouldShowContextStrip(screen: AppScreen): Boolean =
    screen == AppScreen.ToolsHome ||
        screen == AppScreen.BulkActions ||
        screen in toolAppScreens

internal fun shouldShowProxyChipInContextStrip(screen: AppScreen): Boolean =
    screen in setOf(
        AppScreen.ToolsHome,
        AppScreen.Curl,
        AppScreen.HttpsCert,
        AppScreen.GoogleTimeSync,
        AppScreen.BulkActions,
    )

internal fun rootRoutePatternForTab(tab: AppScreen): String = when (tab) {
    AppScreen.Settings -> SETTINGS_ROUTE_PATTERN
    else -> tab.route
}

internal fun settingsRoute(section: SettingsSection? = null): String =
    if (section == null) AppScreen.Settings.route else "${AppScreen.Settings.route}?section=${section.name}"

internal fun parseSettingsSection(raw: String?): SettingsSection? =
    raw?.let { value -> SettingsSection.entries.firstOrNull { it.name == value } }

internal fun appLogsRoute(category: LogCategory? = null): String =
    if (category == null) AppScreen.AppLogs.route else "${AppScreen.AppLogs.route}?category=${category.name}"

internal fun presetsRoute(tab: PresetMgmtTab? = null): String =
    if (tab == null) AppScreen.Presets.route else "${AppScreen.Presets.route}?tab=${tab.name}"

internal fun toolRoute(
    screen: AppScreen,
    target: String? = null,
    autoRun: Boolean = false,
): String {
    val cleanTarget = target?.trim()?.takeIf { it.isNotEmpty() }
    val supportsTarget = screen in hostTargetToolScreens
    val params = buildList {
        if (supportsTarget && cleanTarget != null) {
            add("$NAV_ARG_TARGET=${encodeNavQueryParam(cleanTarget)}")
        }
        if (autoRun && (supportsTarget || screen == AppScreen.GoogleTimeSync || screen == AppScreen.LanScanner)) {
            add("$NAV_ARG_AUTO_RUN=true")
        }
    }
    return if (params.isEmpty()) screen.route else "${screen.route}?${params.joinToString("&")}"
}

internal fun lanScannerRoute(
    subnet: String? = null,
    autoRun: Boolean = false,
): String {
    val cleanSubnet = subnet?.trim()?.takeIf { it.isNotEmpty() }
    val params = buildList {
        if (cleanSubnet != null) {
            add("$NAV_ARG_SUBNET=${encodeNavQueryParam(cleanSubnet)}")
        }
        if (autoRun) {
            add("$NAV_ARG_AUTO_RUN=true")
        }
    }
    return if (params.isEmpty()) {
        AppScreen.LanScanner.route
    } else {
        "${AppScreen.LanScanner.route}?${params.joinToString("&")}"
    }
}

internal fun isProxyBadgeActive(proxyConfig: ProxyConfig): Boolean =
    proxyConfig.enabled && proxyConfig.pacUrl.isNotBlank()

internal fun hostTargetRoutePattern(screen: AppScreen): String =
    "${screen.route}?$NAV_ARG_TARGET={$NAV_ARG_TARGET}&$NAV_ARG_AUTO_RUN={$NAV_ARG_AUTO_RUN}"

private fun hostTargetNavArguments(): List<NamedNavArgument> = listOf(
    navArgument(NAV_ARG_TARGET) {
        type = NavType.StringType
        nullable = true
        defaultValue = null
    },
    navArgument(NAV_ARG_AUTO_RUN) {
        type = NavType.BoolType
        defaultValue = false
    },
)

/**
 * Ensures parameterized navigation launch arguments (`?target=...&autoRun=true` or
 * `?subnet=...&autoRun=true`) execute at most once per unique `NavBackStackEntry.id`, surviving
 * screen rotation (`Activity.recreate()`) without re-triggering [onConsume].
 */
@Composable
internal fun ConsumeNavLaunchArgsOnce(
    navEntryId: String?,
    hasLaunchPayload: Boolean,
    onConsume: () -> Unit,
) {
    if (!hasLaunchPayload) return
    val saveKey = navEntryId ?: "standalone_entry"
    var consumed by rememberSaveable(saveKey) { mutableStateOf(false) }
    LaunchedEffect(saveKey) {
        if (!consumed) {
            consumed = true
            onConsume()
        }
    }
}

private fun contextualCategoriesFor(screen: AppScreen): Set<LogCategory> = when (screen) {
    AppScreen.ToolsHome -> setOf(LogCategory.DNS, LogCategory.PROXY, LogCategory.MDM, LogCategory.APP)
    AppScreen.NtpCheck -> setOf(LogCategory.NTP, LogCategory.DNS)
    AppScreen.DigTest -> setOf(LogCategory.DNS)
    AppScreen.Ping -> setOf(LogCategory.PING, LogCategory.DNS)
    AppScreen.Traceroute -> setOf(LogCategory.TRACEROUTE, LogCategory.DNS)
    AppScreen.PortScanner -> setOf(LogCategory.PORT_SCAN, LogCategory.DNS)
    AppScreen.LanScanner -> setOf(LogCategory.LAN_SCAN)
    AppScreen.GoogleTimeSync -> setOf(LogCategory.TIME_SYNC, LogCategory.PROXY, LogCategory.DNS)
    AppScreen.HttpsCert -> setOf(LogCategory.HTTPS_CERT, LogCategory.PROXY, LogCategory.DNS)
    AppScreen.Curl -> setOf(LogCategory.CURL, LogCategory.PROXY, LogCategory.DNS)
    AppScreen.BulkActions -> setOf(LogCategory.BULK, LogCategory.PROXY, LogCategory.DNS, LogCategory.MDM)
    AppScreen.ShowMdmConfigurations -> setOf(LogCategory.MDM)
    AppScreen.Settings -> setOf(LogCategory.DNS, LogCategory.PROXY, LogCategory.MDM, LogCategory.APP)
    AppScreen.Presets -> setOf(LogCategory.MDM, LogCategory.APP)
    else -> emptySet()
}

// ─────────────────────────────────────────────────────────────────────────────
// Root composable with 4-Tab NavHost + bottom bar / NavigationRail
// ─────────────────────────────────────────────────────────────────────────────

@Preview
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AppRoot() {
    val navController = rememberNavController()
    androidx.compose.runtime.DisposableEffect(navController) {
        AppNavTestingHooks.navController = navController
        onDispose {
            if (AppNavTestingHooks.navController === navController) {
                AppNavTestingHooks.navController = null
            }
        }
    }
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = navBackStackEntry?.destination
    val currentEntryId = navBackStackEntry?.id
    val context = LocalContext.current
    val isInspectionMode = LocalInspectionMode.current

    fun navigateToBulkActionsOnce() {
        if (baseRouteOf(navController.currentDestination?.route) != AppScreen.BulkActions.route) {
            val poppedToExisting = navController.popBackStack(
                route = AppScreen.BulkActions.route,
                inclusive = false,
            )
            if (!poppedToExisting) {
                navController.navigate(AppScreen.BulkActions.route) {
                    popUpTo(navController.graph.findStartDestination().id) { inclusive = true }
                    launchSingleTop = true
                }
            }
        }
    }

    val appManagedConfigRepo = remember(context, isInspectionMode) {
        if (isInspectionMode) null else AppContainer.getInstance(context).managedConfigRepository
    }
    val fallbackManagedConfigFlow = remember { MutableStateFlow(ManagedConfig()) }
    val fallbackHasMdmFlow = remember { MutableStateFlow(false) }
    val appManagedConfig by (appManagedConfigRepo?.configFlow ?: fallbackManagedConfigFlow).collectAsState()
    val hasMdmConfig by (appManagedConfigRepo?.isAppManagedFlow ?: fallbackHasMdmFlow).collectAsState()

    // Navigate to BulkActions once per incoming Bulk Actions intent (cold start or onNewIntent),
    // or once per MDM bulk_actions_auto_run policy revision/session when no explicit launch is pending.
    // Wait until NavHost has attached its graph (currentDest != null) before consuming or navigating.
    val pendingBulkNavId by PendingBulkIntentLaunchStore.pendingNavigation.collectAsState()
    val pendingBulkIntentLaunch by PendingBulkIntentLaunchStore.pendingLaunch.collectAsState()
    val pendingCompiledBulk by PendingBulkLaunchStore.pending.collectAsState()
    val pendingMdmNavId by PendingMdmBulkAutoRunStore.pendingNavigationId.collectAsState()
    val pendingShortcutRoute by PendingToolShortcutStore.pendingRoute.collectAsState()
    val isNavGraphReady = currentDest != null

    LaunchedEffect(pendingShortcutRoute, pendingBulkNavId, pendingMdmNavId, isNavGraphReady) {
        if (pendingShortcutRoute == null || !isNavGraphReady) return@LaunchedEffect
        if (pendingBulkNavId != null || pendingMdmNavId != null) return@LaunchedEffect
        val route = PendingToolShortcutStore.consume() ?: return@LaunchedEffect
        navController.navigate(route) {
            launchSingleTop = true
        }
    }

    LaunchedEffect(
        appManagedConfig.bulkActionsJson,
        appManagedConfig.bulkActionsAutoRun,
        pendingBulkNavId,
        pendingBulkIntentLaunch,
        pendingCompiledBulk,
    ) {
        if (pendingBulkNavId != null || pendingBulkIntentLaunch != null || pendingCompiledBulk != null) {
            PendingMdmBulkAutoRunStore.suppressCurrentRevision(
                bulkActionsJson = appManagedConfig.bulkActionsJson,
                bulkActionsAutoRun = appManagedConfig.bulkActionsAutoRun,
            )
        } else {
            PendingMdmBulkAutoRunStore.onPolicyObserved(
                bulkActionsJson = appManagedConfig.bulkActionsJson,
                bulkActionsAutoRun = appManagedConfig.bulkActionsAutoRun,
            )
        }
    }

    LaunchedEffect(pendingBulkNavId, isNavGraphReady) {
        val requestId = pendingBulkNavId ?: return@LaunchedEffect
        if (!isNavGraphReady) return@LaunchedEffect
        if (PendingBulkIntentLaunchStore.consumeNavigation(requestId)) {
            navigateToBulkActionsOnce()
        }
    }

    LaunchedEffect(pendingMdmNavId, pendingBulkNavId, isNavGraphReady) {
        val revisionId = pendingMdmNavId ?: return@LaunchedEffect
        if (!isNavGraphReady) return@LaunchedEffect
        if (pendingBulkNavId != null || PendingBulkIntentLaunchStore.pendingLaunch.value != null) {
            return@LaunchedEffect
        }
        if (PendingMdmBulkAutoRunStore.consumeNavigation(revisionId)) {
            navigateToBulkActionsOnce()
        }
    }

    val currentScreen = resolveAppScreenForRoute(currentDest?.route) ?: AppScreen.ToolsHome
    val showBackButton = isChildDestinationRoute(currentDest?.route)

    val settingsRepository = remember { SettingsRepository(context) }
    val settingsViewModel: SettingsViewModel? = if (isInspectionMode) {
        null
    } else {
        viewModel(factory = SettingsViewModel.factory(context))
    }
    val appLogger = remember {
        AppLogger.getInstance(File(context.applicationContext.filesDir, "app-logs.log"))
    }
    val loggingConfig by settingsRepository.loggingConfigFlow.collectAsState(
        initial = LoggingConfig()
    )
    val hasUnreadErrors by appLogger.hasUnreadErrorFlow.collectAsState()
    var showQuickLogsSheet by remember { mutableStateOf(false) }
    var deviceInfoRefreshTrigger by remember { mutableIntStateOf(0) }
    val presetRepository = remember { PresetRepository.getInstance(context) }
    val presetCatalog by presetRepository.catalog.collectAsState()
    val rootCoroutineScope = rememberCoroutineScope()

    val showQuickPeekIcon = currentScreen != AppScreen.AppLogs &&
        currentScreen != AppScreen.Activity &&
        when (loggingConfig.quickPeekMode) {
            QuickLogPeekMode.OFF -> false
            QuickLogPeekMode.ALWAYS -> true
            QuickLogPeekMode.SMART -> hasUnreadErrors || loggingConfig.verboseEnabled
        }
    val snackbarHostState = remember { SnackbarHostState() }
    val topBarActionsRegistry = rememberTopBarActionsRegistry()
    val activeTopBarActions = topBarActionsRegistry[currentEntryId]

    CompositionLocalProvider(
        LocalAppNavController provides navController,
        LocalAppSnackbarHostState provides snackbarHostState,
        LocalTopBarActionsRegistry provides topBarActionsRegistry,
        LocalNavigateToPresets provides {
            navController.navigate(AppScreen.Presets.route) {
                launchSingleTop = true
            }
        },
        LocalRunCompiledBulk provides { launch ->
            PendingBulkLaunchStore.post(launch)
            navController.navigate(AppScreen.BulkActions.route) {
                launchSingleTop = true
            }
        },
    ) {
        fun isPrimaryNavSelected(screen: AppScreen): Boolean =
            isPrimaryTabSelected(screen, currentDest?.route)

        fun onSelectPrimaryNav(screen: AppScreen) {
            val currentRoute = currentDest?.route
            val selected = isPrimaryNavSelected(screen)
            val isAtTabRoot = baseRouteOf(currentRoute) == screen.route
            val targetRootPattern = rootRoutePatternForTab(screen)

            if (selected) {
                if (isAtTabRoot) return
                val poppedToRoot = navController.popBackStack(targetRootPattern, inclusive = false)
                if (!poppedToRoot) {
                    navController.navigate(screen.route) {
                        popUpTo(navController.graph.findStartDestination().id) {
                            saveState = false
                        }
                        launchSingleTop = true
                    }
                }
                return
            }

            val poppedToExisting = navController.popBackStack(targetRootPattern, inclusive = false)
            if (!poppedToExisting) {
                navController.navigate(screen.route) {
                    popUpTo(navController.graph.findStartDestination().id) {
                        saveState = false
                    }
                    launchSingleTop = true
                }
            }
        }

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavRail = maxWidth >= 840.dp || maxHeight < 480.dp
            val capContentWidth = maxWidth >= 600.dp
            val isTallViewport = maxHeight >= 480.dp
            val density = LocalDensity.current
            val isImeVisible = WindowInsets.isImeVisible && WindowInsets.ime.getBottom(density) > 0

            Scaffold(
                snackbarHost = { SnackbarHost(snackbarHostState) },
                topBar = {
                    TopAppBar(
                        navigationIcon = {
                            if (showBackButton) {
                                IconButton(
                                    onClick = {
                                        if (!navController.popBackStack()) {
                                            val fallbackTab = primaryTabForRoute(currentDest?.route)
                                            navController.navigate(fallbackTab.route) {
                                                popUpTo(navController.graph.findStartDestination().id) {
                                                    saveState = false
                                                }
                                                launchSingleTop = true
                                            }
                                        }
                                    },
                                    modifier = Modifier.testTag(NavShellTestTags.TOP_BAR_BACK_BUTTON),
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = stringResource(R.string.nav_cd_back),
                                    )
                                }
                            }
                        },
                        title = {
                            Text(
                                text = stringResource(currentScreen.labelResId),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        actions = {
                            activeTopBarActions?.onHistoryClick?.let { onHistory ->
                                IconButton(
                                    onClick = onHistory,
                                    modifier = Modifier.testTag(NavShellTestTags.TOP_BAR_HISTORY_BUTTON),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.History,
                                        contentDescription = stringResource(R.string.cd_top_bar_history),
                                    )
                                }
                            }
                            activeTopBarActions?.onSavePresetClick?.let { onSavePreset ->
                                val isSaved = activeTopBarActions.isSavedAsPreset
                                val isModified = activeTopBarActions.isPresetModified
                                val starCd = when {
                                    isSaved && isModified -> stringResource(R.string.preset_cd_star_modified)
                                    isSaved -> stringResource(R.string.preset_cd_star_active)
                                    else -> stringResource(R.string.preset_cd_star_save)
                                }
                                IconButton(
                                    onClick = onSavePreset,
                                    modifier = Modifier.testTag(NavShellTestTags.TOP_BAR_PRESET_STAR_BUTTON),
                                ) {
                                    BadgedBox(
                                        badge = {
                                            if (isSaved && isModified) {
                                                Badge(containerColor = MaterialTheme.colorScheme.tertiary)
                                            }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = if (isSaved) Icons.Filled.Star else Icons.Outlined.StarBorder,
                                            contentDescription = starCd,
                                            tint = if (isSaved) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                        )
                                    }
                                }
                            }
                            activeTopBarActions?.onShareClick?.let { onShare ->
                                IconButton(
                                    onClick = onShare,
                                    modifier = Modifier.testTag(NavShellTestTags.TOP_BAR_SHARE_BUTTON),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Share,
                                        contentDescription = stringResource(R.string.common_cd_share),
                                    )
                                }
                            }
                            if (currentScreen == AppScreen.DeviceInfo) {
                                IconButton(onClick = { deviceInfoRefreshTrigger++ }) {
                                    Icon(
                                        imageVector = Icons.Filled.Refresh,
                                        contentDescription = stringResource(R.string.common_cd_refresh),
                                    )
                                }
                            }
                            if (showQuickPeekIcon) {
                                IconButton(
                                    onClick = { showQuickLogsSheet = true },
                                    modifier = Modifier.testTag(NavShellTestTags.TOP_BAR_QUICK_LOGS_BUTTON),
                                ) {
                                    BadgedBox(
                                        badge = {
                                            if (hasUnreadErrors) {
                                                Badge(containerColor = MaterialTheme.colorScheme.error)
                                            }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Description,
                                            contentDescription = stringResource(R.string.cd_quick_logs_peek),
                                        )
                                    }
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                            titleContentColor = MaterialTheme.colorScheme.onSurface,
                            navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                            actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                    )
                },
                bottomBar = {
                    if (!useNavRail && !isImeVisible) {
                        NavigationBar {
                            primaryNavItems.forEach { screen ->
                                NavigationBarItem(
                                    icon = {
                                        Icon(
                                            imageVector = screen.icon,
                                            contentDescription = null,
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = stringResource(screen.tabLabelResId),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    selected = isPrimaryNavSelected(screen),
                                    onClick = { onSelectPrimaryNav(screen) },
                                )
                            }
                        }
                    }
                },
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    if (useNavRail) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            windowInsets = WindowInsets(0, 0, 0, 0),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .verticalScroll(rememberScrollState())
                                    .padding(top = if (isTallViewport) 12.dp else 0.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = if (isTallViewport) Arrangement.Top else Arrangement.Center,
                            ) {
                                primaryNavItems.forEach { screen ->
                                    NavigationRailItem(
                                        icon = {
                                            Icon(
                                                imageVector = screen.icon,
                                                contentDescription = null,
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = stringResource(screen.tabLabelResId),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        },
                                        selected = isPrimaryNavSelected(screen),
                                        onClick = { onSelectPrimaryNav(screen) },
                                    )
                                }
                            }
                        }
                        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Column(
                            modifier = Modifier
                                .then(if (capContentWidth) Modifier.widthIn(max = 760.dp) else Modifier)
                                .fillMaxSize(),
                        ) {
                            if (shouldShowContextStrip(currentScreen)) {
                                val showProxyChip = shouldShowProxyChipInContextStrip(currentScreen)
                                if (settingsViewModel != null) {
                                    ContextStripWithQuickSheets(
                                        settingsViewModel = settingsViewModel,
                                        catalog = presetCatalog,
                                        managedConfig = appManagedConfig,
                                        hasMdmConfig = hasMdmConfig,
                                        showProxyChip = showProxyChip,
                                        onSelectEnvironment = { ref, forceReapply ->
                                            rootCoroutineScope.launch {
                                                presetRepository.selectEnvironment(ref, forceReapply = forceReapply)
                                            }
                                        },
                                        onManageEnvironments = {
                                            navController.navigate(presetsRoute(PresetMgmtTab.ENVIRONMENTS)) {
                                                launchSingleTop = true
                                            }
                                        },
                                        onOpenNetworkSettings = {
                                            navController.navigate(settingsRoute(SettingsSection.NETWORK)) {
                                                launchSingleTop = true
                                            }
                                        },
                                        onOpenCustomDnsSettings = {
                                            navController.navigate(settingsRoute(SettingsSection.CUSTOM_DNS)) {
                                                launchSingleTop = true
                                            }
                                        },
                                        onOpenProxySettings = {
                                            navController.navigate(settingsRoute(SettingsSection.PROXY)) {
                                                launchSingleTop = true
                                            }
                                        },
                                        onNavigateToMdmConfigs = {
                                            navController.navigate(AppScreen.ShowMdmConfigurations.route) {
                                                launchSingleTop = true
                                            }
                                        },
                                        modifier = Modifier.padding(bottom = 4.dp),
                                    )
                                } else {
                                    ContextStrip(
                                        activeEnvironmentName = null,
                                        dnsServerEnabled = false,
                                        activeDnsServer = "",
                                        dnsAddressFamily = DnsAddressFamily.SYSTEM,
                                        hasRoutableIpv6 = true,
                                        proxyEnabled = false,
                                        hasMdmConfig = false,
                                        showProxyChip = showProxyChip,
                                        onEnvironmentClick = {},
                                        onCustomDnsClick = {},
                                        onDnsFamilyClick = {},
                                        onProxyClick = {},
                                        onNavigateToMdmConfigs = {},
                                        modifier = Modifier.padding(bottom = 4.dp),
                                    )
                                }
                            }

                            NavHost(
                                navController = navController,
                                startDestination = AppScreen.ToolsHome.route,
                                modifier = Modifier.weight(1f),
                            ) {
                                composable(AppScreen.ToolsHome.route) { backStackEntry ->
                                    CompositionLocalProvider(LocalNavEntryKey provides backStackEntry.id) {
                                        ToolsHomeScreen(
                                            onOpenTool = { screen, target, autoRun ->
                                                navController.navigate(toolRoute(screen, target, autoRun)) {
                                                    launchSingleTop = true
                                                }
                                            },
                                            onOpenBulkActions = {
                                                onSelectPrimaryNav(AppScreen.BulkActions)
                                            },
                                            onOpenActivity = { openLogsTab ->
                                                if (openLogsTab) {
                                                    navController.navigate(appLogsRoute(null)) {
                                                        launchSingleTop = true
                                                    }
                                                } else {
                                                    onSelectPrimaryNav(AppScreen.Activity)
                                                }
                                            },
                                            onOpenManageSection = { section ->
                                                navController.navigate(settingsRoute(section)) {
                                                    launchSingleTop = true
                                                }
                                            },
                                            onRunQuickHealthCheck = { launch ->
                                                PendingBulkLaunchStore.post(launch)
                                                navController.navigate(AppScreen.BulkActions.route) {
                                                    launchSingleTop = true
                                                }
                                            },
                                        )
                                    }
                                }
                                composable(
                                    route = hostTargetRoutePattern(AppScreen.NtpCheck),
                                    arguments = hostTargetNavArguments(),
                                ) { backStackEntry ->
                                    val target = backStackEntry.arguments?.getString(NAV_ARG_TARGET)
                                    val autoRun = backStackEntry.arguments?.getBoolean(NAV_ARG_AUTO_RUN) ?: false
                                    CompositionLocalProvider(LocalNavEntryKey provides backStackEntry.id) {
                                        NtpCheckScreen(
                                            initialTarget = target,
                                            autoRun = autoRun,
                                            navEntryId = backStackEntry.id,
                                            onOpenActivity = { onSelectPrimaryNav(AppScreen.Activity) },
                                        )
                                    }
                                }
                                composable(
                                    route = hostTargetRoutePattern(AppScreen.DigTest),
                                    arguments = hostTargetNavArguments(),
                                ) { backStackEntry ->
                                    val target = backStackEntry.arguments?.getString(NAV_ARG_TARGET)
                                    val autoRun = backStackEntry.arguments?.getBoolean(NAV_ARG_AUTO_RUN) ?: false
                                    CompositionLocalProvider(LocalNavEntryKey provides backStackEntry.id) {
                                        DigScreen(
                                            initialTarget = target,
                                            autoRun = autoRun,
                                            navEntryId = backStackEntry.id,
                                            onOpenActivity = { onSelectPrimaryNav(AppScreen.Activity) },
                                            onOpenDnsSettings = {
                                                navController.navigate(settingsRoute(SettingsSection.CUSTOM_DNS)) {
                                                    launchSingleTop = true
                                                }
                                            },
                                        )
                                    }
                                }
                                composable(
                                    route = hostTargetRoutePattern(AppScreen.Ping),
                                    arguments = hostTargetNavArguments(),
                                ) { backStackEntry ->
                                    val target = backStackEntry.arguments?.getString(NAV_ARG_TARGET)
                                    val autoRun = backStackEntry.arguments?.getBoolean(NAV_ARG_AUTO_RUN) ?: false
                                    CompositionLocalProvider(LocalNavEntryKey provides backStackEntry.id) {
                                        PingScreen(
                                            initialTarget = target,
                                            autoRun = autoRun,
                                            navEntryId = backStackEntry.id,
                                            onOpenActivity = { onSelectPrimaryNav(AppScreen.Activity) },
                                            onOpenNetworkSettings = {
                                                navController.navigate(settingsRoute(SettingsSection.NETWORK)) {
                                                    launchSingleTop = true
                                                }
                                            },
                                        )
                                    }
                                }
                                composable(
                                    route = hostTargetRoutePattern(AppScreen.Traceroute),
                                    arguments = hostTargetNavArguments(),
                                ) { backStackEntry ->
                                    val target = backStackEntry.arguments?.getString(NAV_ARG_TARGET)
                                    val autoRun = backStackEntry.arguments?.getBoolean(NAV_ARG_AUTO_RUN) ?: false
                                    CompositionLocalProvider(LocalNavEntryKey provides backStackEntry.id) {
                                        TracerouteScreen(
                                            initialTarget = target,
                                            autoRun = autoRun,
                                            navEntryId = backStackEntry.id,
                                        )
                                    }
                                }
                                composable(
                                    route = hostTargetRoutePattern(AppScreen.PortScanner),
                                    arguments = hostTargetNavArguments(),
                                ) { backStackEntry ->
                                    val target = backStackEntry.arguments?.getString(NAV_ARG_TARGET)
                                    val autoRun = backStackEntry.arguments?.getBoolean(NAV_ARG_AUTO_RUN) ?: false
                                    CompositionLocalProvider(LocalNavEntryKey provides backStackEntry.id) {
                                        PortScannerScreen(
                                            initialTarget = target,
                                            autoRun = autoRun,
                                            navEntryId = backStackEntry.id,
                                        )
                                    }
                                }
                                composable(
                                    route = "${AppScreen.LanScanner.route}?$NAV_ARG_SUBNET={$NAV_ARG_SUBNET}&$NAV_ARG_AUTO_RUN={$NAV_ARG_AUTO_RUN}",
                                    arguments = listOf(
                                        navArgument(NAV_ARG_SUBNET) {
                                            type = NavType.StringType
                                            nullable = true
                                            defaultValue = null
                                        },
                                        navArgument(NAV_ARG_AUTO_RUN) {
                                            type = NavType.BoolType
                                            defaultValue = false
                                        },
                                    ),
                                ) { backStackEntry ->
                                    val subnet = backStackEntry.arguments?.getString(NAV_ARG_SUBNET)
                                    val autoRun = backStackEntry.arguments?.getBoolean(NAV_ARG_AUTO_RUN) ?: false
                                    CompositionLocalProvider(LocalNavEntryKey provides backStackEntry.id) {
                                        LanScannerScreen(
                                            initialSubnet = subnet,
                                            autoRun = autoRun,
                                            navEntryId = backStackEntry.id,
                                        )
                                    }
                                }
                                composable(
                                    route = "${AppScreen.GoogleTimeSync.route}?$NAV_ARG_AUTO_RUN={$NAV_ARG_AUTO_RUN}",
                                    arguments = listOf(
                                        navArgument(NAV_ARG_AUTO_RUN) {
                                            type = NavType.BoolType
                                            defaultValue = false
                                        },
                                    ),
                                ) { backStackEntry ->
                                    val autoRun = backStackEntry.arguments?.getBoolean(NAV_ARG_AUTO_RUN) ?: false
                                    CompositionLocalProvider(LocalNavEntryKey provides backStackEntry.id) {
                                        GoogleTimeSyncScreen(
                                            autoRun = autoRun,
                                            navEntryId = backStackEntry.id,
                                        )
                                    }
                                }
                                composable(
                                    route = hostTargetRoutePattern(AppScreen.HttpsCert),
                                    arguments = hostTargetNavArguments(),
                                ) { backStackEntry ->
                                    val target = backStackEntry.arguments?.getString(NAV_ARG_TARGET)
                                    val autoRun = backStackEntry.arguments?.getBoolean(NAV_ARG_AUTO_RUN) ?: false
                                    CompositionLocalProvider(LocalNavEntryKey provides backStackEntry.id) {
                                        HttpsCertScreen(
                                            initialTarget = target,
                                            autoRun = autoRun,
                                            navEntryId = backStackEntry.id,
                                        )
                                    }
                                }
                                composable(
                                    route = hostTargetRoutePattern(AppScreen.Curl),
                                    arguments = hostTargetNavArguments(),
                                ) { backStackEntry ->
                                    val target = backStackEntry.arguments?.getString(NAV_ARG_TARGET)
                                    val autoRun = backStackEntry.arguments?.getBoolean(NAV_ARG_AUTO_RUN) ?: false
                                    CompositionLocalProvider(LocalNavEntryKey provides backStackEntry.id) {
                                        CurlScreen(
                                            initialTarget = target,
                                            autoRun = autoRun,
                                            navEntryId = backStackEntry.id,
                                        )
                                    }
                                }
                                composable(AppScreen.DeviceInfo.route) { backStackEntry ->
                                    CompositionLocalProvider(LocalNavEntryKey provides backStackEntry.id) {
                                        DeviceInfoScreen(refreshTrigger = deviceInfoRefreshTrigger)
                                    }
                                }
                                composable(AppScreen.BulkActions.route) { backStackEntry ->
                                    CompositionLocalProvider(LocalNavEntryKey provides backStackEntry.id) {
                                        BulkActionsScreen()
                                    }
                                }
                                composable(AppScreen.Activity.route) { backStackEntry ->
                                    CompositionLocalProvider(LocalNavEntryKey provides backStackEntry.id) {
                                        ActivityScreen(
                                            initialSegment = ActivitySegment.RUNS,
                                            onOpenTool = { screen, target, autoRun ->
                                                navController.navigate(toolRoute(screen, target, autoRun)) {
                                                    launchSingleTop = true
                                                }
                                            },
                                            onOpenBulkActions = {
                                                onSelectPrimaryNav(AppScreen.BulkActions)
                                            },
                                        )
                                    }
                                }
                                composable(
                                    route = SETTINGS_ROUTE_PATTERN,
                                    arguments = listOf(
                                        navArgument("section") {
                                            type = NavType.StringType
                                            nullable = true
                                            defaultValue = null
                                        }
                                    ),
                                ) { backStackEntry ->
                                    val initialSection = parseSettingsSection(backStackEntry.arguments?.getString("section"))
                                    CompositionLocalProvider(LocalNavEntryKey provides backStackEntry.id) {
                                        SettingsScreen(
                                            initialSection = initialSection,
                                            onNavigateToLogs = { category ->
                                                navController.navigate(appLogsRoute(category)) {
                                                    launchSingleTop = true
                                                }
                                            },
                                            onNavigateToPresets = {
                                                navController.navigate(AppScreen.Presets.route) {
                                                    launchSingleTop = true
                                                }
                                            },
                                            hasMdmConfig = hasMdmConfig,
                                            onNavigateToMdmConfigs = {
                                                navController.navigate(AppScreen.ShowMdmConfigurations.route) {
                                                    launchSingleTop = true
                                                }
                                            },
                                            presetCatalog = presetCatalog,
                                            onSelectEnvironment = { ref, forceReapply ->
                                                rootCoroutineScope.launch {
                                                    presetRepository.selectEnvironment(ref, forceReapply = forceReapply)
                                                }
                                            },
                                            onManageEnvironments = {
                                                navController.navigate(presetsRoute(PresetMgmtTab.ENVIRONMENTS)) {
                                                    launchSingleTop = true
                                                }
                                            },
                                            settingsViewModel = settingsViewModel,
                                        )
                                    }
                                }
                                composable(
                                    route = PRESETS_ROUTE_PATTERN,
                                    arguments = listOf(
                                        navArgument("tab") {
                                            type = NavType.StringType
                                            nullable = true
                                            defaultValue = null
                                        }
                                    ),
                                ) { backStackEntry ->
                                    val tabArg = backStackEntry.arguments?.getString("tab")
                                    val initialTab = tabArg?.let { raw -> runCatching { PresetMgmtTab.valueOf(raw) }.getOrNull() }
                                    CompositionLocalProvider(LocalNavEntryKey provides backStackEntry.id) {
                                        PresetManagementScreen(initialTab = initialTab)
                                    }
                                }
                                composable(
                                    route = APP_LOGS_ROUTE_PATTERN,
                                    arguments = listOf(
                                        navArgument("category") {
                                            type = NavType.StringType
                                            nullable = true
                                            defaultValue = null
                                        }
                                    ),
                                ) { backStackEntry ->
                                    val catArg = backStackEntry.arguments?.getString("category")
                                    val initialCategory = catArg?.let { LogCategory.fromTag(it) }
                                    CompositionLocalProvider(LocalNavEntryKey provides backStackEntry.id) {
                                        ActivityScreen(
                                            initialSegment = ActivitySegment.LOGS,
                                            initialLogsCategory = initialCategory,
                                            onOpenTool = { screen, target, autoRun ->
                                                navController.navigate(toolRoute(screen, target, autoRun)) {
                                                    launchSingleTop = true
                                                }
                                            },
                                            onOpenBulkActions = {
                                                onSelectPrimaryNav(AppScreen.BulkActions)
                                            },
                                        )
                                    }
                                }
                                composable(AppScreen.ShowMdmConfigurations.route) { backStackEntry ->
                                    CompositionLocalProvider(LocalNavEntryKey provides backStackEntry.id) {
                                        ShowMDMConfigurationsScreen()
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (showQuickLogsSheet) {
                QuickLogsBottomSheet(
                    contextualCategories = contextualCategoriesFor(currentScreen),
                    onDismiss = { showQuickLogsSheet = false },
                    onOpenFullView = { category ->
                        navController.navigate(appLogsRoute(category)) {
                            launchSingleTop = true
                        }
                    },
                )
            }
        }
    }
}
