package io.github.mobilutils.ntp_dig_ping_more

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Http
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.WifiFind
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import io.github.mobilutils.ntp_dig_ping_more.deviceinfo.DeviceInfoScreen
import io.github.mobilutils.ntp_dig_ping_more.di.AppContainer
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogsScreen
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import io.github.mobilutils.ntp_dig_ping_more.logging.LoggingConfig
import io.github.mobilutils.ntp_dig_ping_more.logging.QuickLogPeekMode
import io.github.mobilutils.ntp_dig_ping_more.logging.QuickLogsBottomSheet
import io.github.mobilutils.ntp_dig_ping_more.presets.EnvironmentContextSubBar
import io.github.mobilutils.ntp_dig_ping_more.presets.LocalNavigateToPresets
import io.github.mobilutils.ntp_dig_ping_more.presets.LocalRunCompiledBulk
import io.github.mobilutils.ntp_dig_ping_more.presets.PendingBulkLaunchStore
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetManagementScreen
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetMgmtTab
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.ProxyConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File

// ─────────────────────────────────────────────────────────────────────────────
// Navigation destinations
// ─────────────────────────────────────────────────────────────────────────────

sealed class AppScreen(
    val route: String,
    @androidx.annotation.StringRes val labelResId: Int,
    val icon: ImageVector,
) {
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
    object BulkActions : AppScreen("bulk_actions", R.string.nav_bulk_actions, Icons.Filled.Dns)
    object ShowMdmConfigurations : AppScreen("show_mdm_configurations", R.string.nav_show_mdm_configs, Icons.Filled.AdminPanelSettings)
    object Settings : AppScreen("settings", R.string.nav_settings, Icons.Filled.Settings)
    object Presets : AppScreen("presets", R.string.nav_presets, Icons.Filled.Bookmarks)
    object AppLogs : AppScreen("app_logs", R.string.nav_app_logs, Icons.Filled.Description)
    object MoreTools : AppScreen("more_tools", R.string.nav_more, Icons.Filled.MoreHoriz)
}

private val environmentBarScreens = setOf(
    AppScreen.NtpCheck,
    AppScreen.DigTest,
    AppScreen.Ping,
    AppScreen.PortScanner,
    AppScreen.HttpsCert,
    AppScreen.Curl,
    AppScreen.Traceroute,
    AppScreen.Presets,
)

enum class SettingsSection {
    NETWORK,
    CUSTOM_DNS,
    PROXY,
}

internal fun settingsRoute(section: SettingsSection? = null): String =
    if (section == null) AppScreen.Settings.route else "${AppScreen.Settings.route}?section=${section.name}"

internal fun parseSettingsSection(raw: String?): SettingsSection? =
    raw?.let { value -> SettingsSection.entries.firstOrNull { it.name == value } }

internal fun isProxyBadgeActive(proxyConfig: ProxyConfig): Boolean =
    proxyConfig.enabled && proxyConfig.pacUrl.isNotBlank()

internal fun isMoreToolsRoute(route: String?): Boolean =
    route in listOf(
        AppScreen.Traceroute.route,
        AppScreen.PortScanner.route,
        AppScreen.LanScanner.route,
        AppScreen.GoogleTimeSync.route,
        AppScreen.HttpsCert.route,
        AppScreen.Curl.route,
        AppScreen.DeviceInfo.route,
        AppScreen.BulkActions.route,
        AppScreen.ShowMdmConfigurations.route,
        AppScreen.MoreTools.route,
    ) || route?.startsWith(AppScreen.Settings.route) == true ||
        route?.startsWith(AppScreen.Presets.route) == true ||
        route?.startsWith(AppScreen.AppLogs.route) == true

private fun appLogsRoute(category: LogCategory? = null): String =
    if (category == null) AppScreen.AppLogs.route else "${AppScreen.AppLogs.route}?category=${category.name}"

private fun presetsRoute(tab: PresetMgmtTab? = null): String =
    if (tab == null) AppScreen.Presets.route else "${AppScreen.Presets.route}?tab=${tab.name}"

private fun contextualCategoriesFor(screen: AppScreen): Set<LogCategory> = when (screen) {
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

private val allAppScreens = listOf(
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
    AppScreen.ShowMdmConfigurations,
    AppScreen.Settings,
    AppScreen.Presets,
    AppScreen.AppLogs,
    AppScreen.MoreTools,
)

private val bottomNavItems = listOf(
    AppScreen.NtpCheck,
    AppScreen.DigTest,
    AppScreen.Ping,
    AppScreen.MoreTools,
)

// ─────────────────────────────────────────────────────────────────────────────
// Root composable with NavHost + bottom bar / NavigationRail
// ─────────────────────────────────────────────────────────────────────────────

@Preview
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot() {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = navBackStackEntry?.destination
    val context = LocalContext.current
    val isInspectionMode = LocalInspectionMode.current

    fun navigateToBulkActionsOnce() {
        if (navController.currentDestination?.route != AppScreen.BulkActions.route) {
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
    val appManagedConfig by (appManagedConfigRepo?.configFlow ?: fallbackManagedConfigFlow).collectAsState()

    // Navigate to BulkActions once per incoming Bulk Actions intent (cold start or onNewIntent),
    // or once per MDM bulk_actions_auto_run policy revision/session when no explicit launch is pending.
    // Wait until NavHost has attached its graph (currentDest != null) before consuming or navigating.
    val pendingBulkNavId by PendingBulkIntentLaunchStore.pendingNavigation.collectAsState()
    val pendingBulkIntentLaunch by PendingBulkIntentLaunchStore.pendingLaunch.collectAsState()
    val pendingCompiledBulk by PendingBulkLaunchStore.pending.collectAsState()
    val pendingMdmNavId by PendingMdmBulkAutoRunStore.pendingNavigationId.collectAsState()
    val isNavGraphReady = currentDest != null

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

    // Derive the current screen for the top bar title
    val currentScreen = allAppScreens.firstOrNull { screen ->
        currentDest?.hierarchy?.any {
            it.route == screen.route ||
                (screen == AppScreen.Settings && it.route?.startsWith(AppScreen.Settings.route) == true) ||
                (screen == AppScreen.AppLogs && it.route?.startsWith(AppScreen.AppLogs.route) == true) ||
                (screen == AppScreen.Presets && it.route?.startsWith(AppScreen.Presets.route) == true)
        } == true
    } ?: AppScreen.NtpCheck

    val settingsRepository = remember { SettingsRepository(context) }
    val appLogger = remember {
        AppLogger.getInstance(File(context.applicationContext.filesDir, "app-logs.log"))
    }
    val proxyConfig by settingsRepository.proxyConfigFlow.collectAsState(
        initial = ProxyConfig()
    )
    val ipv6DnsResolution by settingsRepository.ipv6DnsResolutionFlow.collectAsState(
        initial = false
    )
    val ipv4DnsResolution by settingsRepository.ipv4DnsResolutionFlow.collectAsState(
        initial = false
    )
    val customDnsServer by settingsRepository.effectiveDnsServerFlow.collectAsState(
        initial = ""
    )
    val activeCustomDnsSpec = remember(customDnsServer) {
        DnsServerSpec.parse(customDnsServer, DnsServerSource.APP_SETTINGS)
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

    val showQuickPeekIcon = currentScreen != AppScreen.AppLogs && when (loggingConfig.quickPeekMode) {
        QuickLogPeekMode.OFF -> false
        QuickLogPeekMode.ALWAYS -> true
        QuickLogPeekMode.SMART -> hasUnreadErrors || loggingConfig.verboseEnabled
    }
    val snackbarHostState = remember { SnackbarHostState() }

    CompositionLocalProvider(
        LocalAppSnackbarHostState provides snackbarHostState,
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
        fun isPrimaryNavSelected(screen: AppScreen): Boolean {
            val currentRoute = currentDest?.route
            val isMoreToolsSelected = screen == AppScreen.MoreTools && isMoreToolsRoute(currentRoute)
            return currentDest?.hierarchy?.any { it.route == screen.route } == true || isMoreToolsSelected
        }

        fun onSelectPrimaryNav(screen: AppScreen) {
            val currentRoute = currentDest?.route
            val selected = isPrimaryNavSelected(screen)
            val poppedToSelf = if (currentDest?.route == screen.route) {
                false
            } else {
                navController.popBackStack(screen.route, inclusive = false)
            }
            if (selected) {
                // If clicking the already selected tab, act like a "pop to root" of that tab.
                // When navigated directly to a nested destination (e.g. Settings via a TopAppBar
                // badge) without screen.route on the back stack, fall back to navigating there
                // without saving the badge target onto the start tab's back stack.
                if (!poppedToSelf && currentDest?.route != screen.route) {
                    navController.navigate(screen.route) {
                        popUpTo(navController.graph.findStartDestination().id) {
                            saveState = false
                        }
                        launchSingleTop = true
                    }
                }
            } else if (poppedToSelf) {
                // Already popped directly back to screen (e.g. NTP -> IPv6 badge -> Settings -> NTP,
                // or DIG -> DNS badge -> Settings -> DIG). Avoids NavController's saveState/restoreState
                // trap where popUpTo(startDestination) { saveState = true } + restoreState = true
                // saves Settings under startDestination and immediately re-restores it.
            } else {
                // Never save a direct More overlay (e.g. Settings opened via a TopAppBar badge)
                // onto another tab's saved back stack.
                val hasMoreOnBackStack = runCatching {
                    navController.getBackStackEntry(AppScreen.MoreTools.route)
                }.isSuccess
                val isDirectMoreOverlay = isMoreToolsRoute(currentRoute) &&
                    currentRoute != AppScreen.MoreTools.route &&
                    !hasMoreOnBackStack
                navController.navigate(screen.route) {
                    popUpTo(navController.graph.findStartDestination().id) {
                        saveState = !isDirectMoreOverlay
                    }
                    launchSingleTop = true
                    restoreState = screen != AppScreen.NtpCheck
                }
            }
        }

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavRail = maxWidth >= 840.dp || maxHeight < 480.dp
            val capContentWidth = maxWidth >= 600.dp
            val isTallViewport = maxHeight >= 480.dp

            Scaffold(
                snackbarHost = { SnackbarHost(snackbarHostState) },
                topBar = {
                    TopAppBar(
                        title = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = currentScreen.icon,
                                    contentDescription = null,
                                    modifier = Modifier.size(24.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = stringResource(currentScreen.labelResId),
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        },
                        actions = {
                            fun navigateToSettings(section: SettingsSection) {
                                navController.navigate(settingsRoute(section)) {
                                    launchSingleTop = true
                                }
                            }
                            val isDnsUsingScreen = currentScreen in listOf(
                                AppScreen.NtpCheck,
                                AppScreen.DigTest,
                                AppScreen.Ping,
                                AppScreen.Traceroute,
                                AppScreen.PortScanner,
                                AppScreen.LanScanner,
                                AppScreen.GoogleTimeSync,
                                AppScreen.HttpsCert,
                                AppScreen.Curl,
                                AppScreen.BulkActions,
                            )
                            if (isDnsUsingScreen && activeCustomDnsSpec != null) {
                                DnsBadge(
                                    dnsServer = activeCustomDnsSpec.displayString,
                                    onClick = { navigateToSettings(SettingsSection.CUSTOM_DNS) },
                                    modifier = Modifier.padding(end = 8.dp),
                                )
                            }
                            val isDnsFamilyTool = currentScreen in listOf(
                                AppScreen.NtpCheck,
                                AppScreen.Ping,
                                AppScreen.PortScanner,
                                AppScreen.GoogleTimeSync,
                                AppScreen.HttpsCert,
                                AppScreen.Curl,
                                AppScreen.Traceroute,
                            )
                            if (isDnsFamilyTool && ipv6DnsResolution) {
                                Ipv6Badge(
                                    onClick = { navigateToSettings(SettingsSection.NETWORK) },
                                    modifier = Modifier.padding(end = 8.dp),
                                )
                            } else if (isDnsFamilyTool && ipv4DnsResolution) {
                                Ipv4Badge(
                                    onClick = { navigateToSettings(SettingsSection.NETWORK) },
                                    modifier = Modifier.padding(end = 8.dp),
                                )
                            }
                            if (isProxyBadgeActive(proxyConfig) && currentScreen in listOf(
                                    AppScreen.GoogleTimeSync,
                                    AppScreen.HttpsCert,
                                    AppScreen.Curl,
                                )
                            ) {
                                ProxyBadge(
                                    onClick = { navigateToSettings(SettingsSection.PROXY) },
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    size = 24.dp,
                                    contentDescriptionText = stringResource(R.string.cd_proxy_active),
                                    modifier = Modifier.padding(end = 8.dp),
                                )
                            }
                            if (currentScreen == AppScreen.DeviceInfo) {
                                IconButton(onClick = { deviceInfoRefreshTrigger++ }) {
                                    Icon(
                                        imageVector = Icons.Filled.Refresh,
                                        contentDescription = stringResource(R.string.common_cd_refresh),
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                }
                            }
                            if (showQuickPeekIcon) {
                                IconButton(onClick = { showQuickLogsSheet = true }) {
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
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        )
                                    }
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                    )
                },
                bottomBar = {
                    if (!useNavRail) {
                        NavigationBar {
                            bottomNavItems.forEach { screen ->
                                NavigationBarItem(
                                    icon = {
                                        Icon(
                                            imageVector = screen.icon,
                                            contentDescription = null,
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = stringResource(screen.labelResId),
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
                                bottomNavItems.forEach { screen ->
                                    NavigationRailItem(
                                        icon = {
                                            Icon(
                                                imageVector = screen.icon,
                                                contentDescription = null,
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = stringResource(screen.labelResId),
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
                                .then(if (capContentWidth) Modifier.widthIn(max = 720.dp) else Modifier)
                                .fillMaxSize(),
                        ) {
                            if (currentScreen in environmentBarScreens && presetCatalog.environments.isNotEmpty()) {
                                EnvironmentContextSubBar(
                                    catalog = presetCatalog,
                                    onSelectEnvironment = { ref, forceReapply ->
                                        rootCoroutineScope.launch {
                                            presetRepository.selectEnvironment(ref, forceReapply = forceReapply)
                                        }
                                    },
                                    onManageEnvironments = {
                                        navController.navigate(presetsRoute(PresetMgmtTab.ENVIRONMENTS)) {
                                            if (currentScreen == AppScreen.Presets) {
                                                popUpTo(AppScreen.Presets.route) { inclusive = true }
                                            }
                                            launchSingleTop = true
                                        }
                                    },
                                )
                            }
                            NavHost(
                                navController = navController,
                                startDestination = AppScreen.NtpCheck.route,
                                modifier = Modifier.weight(1f),
                            ) {
                                composable(AppScreen.NtpCheck.route) {
                                    NtpCheckScreen()
                                }
                                composable(AppScreen.DigTest.route) {
                                    DigScreen()
                                }
                                composable(AppScreen.Ping.route) {
                                    PingScreen()
                                }
                                composable(AppScreen.Traceroute.route) {
                                    TracerouteScreen()
                                }
                                composable(AppScreen.PortScanner.route) {
                                    PortScannerScreen()
                                }
                                composable(AppScreen.LanScanner.route) {
                                    LanScannerScreen()
                                }
                                composable(AppScreen.GoogleTimeSync.route) {
                                    GoogleTimeSyncScreen()
                                }
                                composable(AppScreen.HttpsCert.route) {
                                    HttpsCertScreen()
                                }
                                composable(AppScreen.Curl.route) {
                                    CurlScreen()
                                }
                                composable(AppScreen.DeviceInfo.route) {
                                    DeviceInfoScreen(refreshTrigger = deviceInfoRefreshTrigger)
                                }
                                composable(
                                    route = "${AppScreen.Settings.route}?section={section}",
                                    arguments = listOf(
                                        navArgument("section") {
                                            type = NavType.StringType
                                            nullable = true
                                            defaultValue = null
                                        }
                                    ),
                                ) { backStackEntry ->
                                    val initialSection = parseSettingsSection(backStackEntry.arguments?.getString("section"))
                                    SettingsScreen(
                                        initialSection = initialSection,
                                        onNavigateToLogs = { category ->
                                            navController.navigate(appLogsRoute(category))
                                        },
                                        onNavigateToPresets = {
                                            navController.navigate(AppScreen.Presets.route) {
                                                launchSingleTop = true
                                            }
                                        },
                                    )
                                }
                                composable(
                                    route = "${AppScreen.Presets.route}?tab={tab}",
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
                                    PresetManagementScreen(initialTab = initialTab)
                                }
                                composable(
                                    route = "${AppScreen.AppLogs.route}?category={category}",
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
                                    AppLogsScreen(initialCategory = initialCategory)
                                }
                                composable(AppScreen.MoreTools.route) {
                                    MoreToolsScreen(
                                        onNavigate = { route ->
                                            navController.navigate(route) {
                                                popUpTo(AppScreen.MoreTools.route) {}
                                            }
                                        }
                                    )
                                }
                                composable(AppScreen.BulkActions.route) {
                                    BulkActionsScreen()
                                }
                                composable(AppScreen.ShowMdmConfigurations.route) {
                                    ShowMDMConfigurationsScreen()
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
