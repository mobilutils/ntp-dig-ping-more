package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.di.AppContainer
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ToolHistoryCard

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import io.github.mobilutils.ntp_dig_ping_more.presets.HistoryRowPresetStarButton
import io.github.mobilutils.ntp_dig_ping_more.presets.LocalNavigateToPresets
import io.github.mobilutils.ntp_dig_ping_more.presets.LocalRunCompiledBulk
import io.github.mobilutils.ntp_dig_ping_more.presets.ManagedPresetProvider
import io.github.mobilutils.ntp_dig_ping_more.presets.NtpPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.PendingBulkLaunchStore
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetManagementScreen
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetMgmtTab
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSelectorBar
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetStarActionButton
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetModalsHost
import io.github.mobilutils.ntp_dig_ping_more.presets.rememberToolPresetModalState
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyPacLogger
import io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguage
import io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguageManager
import io.github.mobilutils.ntp_dig_ping_more.settings.ProxyConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Http
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.WifiFind
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import io.github.mobilutils.ntp_dig_ping_more.presets.EnvironmentContextSubBar
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import kotlinx.coroutines.launch
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import io.github.mobilutils.ntp_dig_ping_more.deviceinfo.DeviceInfoScreen
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogsScreen
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import io.github.mobilutils.ntp_dig_ping_more.logging.LoggingConfig
import io.github.mobilutils.ntp_dig_ping_more.logging.QuickLogPeekMode
import io.github.mobilutils.ntp_dig_ping_more.logging.QuickLogsBottomSheet
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.NtpDigPingMoreTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

// ─────────────────────────────────────────────────────────────────────────────
// Navigation destinations
// ────────────────

sealed class AppScreen(
    val route: String,
    @androidx.annotation.StringRes val labelResId: Int,
    val icon: ImageVector,
) {
    object NtpCheck    : AppScreen("ntp_check",    R.string.nav_ntp_check,        Icons.Filled.NetworkCheck)
    object DigTest     : AppScreen("dig_test",     R.string.nav_dig_test,         Icons.Filled.Dns)
    object Ping        : AppScreen("ping",         R.string.nav_ping,             Icons.Filled.Terminal)
    object Traceroute  : AppScreen("traceroute",   R.string.nav_traceroute,       Icons.Filled.Route)
    object PortScanner : AppScreen("port_scanner", R.string.nav_port_scanner,     Icons.Filled.Search)
    object LanScanner     : AppScreen("lan_scanner",      R.string.nav_lan_scanner,      Icons.Filled.WifiFind)
    object GoogleTimeSync : AppScreen("google_time_sync", R.string.nav_google_time_sync, Icons.Filled.AccessTime)
    object HttpsCert      : AppScreen("https_cert",       R.string.nav_https_cert,       Icons.Filled.Lock)
    object Curl           : AppScreen("curl",             R.string.nav_curl,             Icons.Filled.Http)
    object DeviceInfo     : AppScreen("device_info",      R.string.nav_device_info,      Icons.Filled.Info)
    object BulkActions    : AppScreen("bulk_actions",     R.string.nav_bulk_actions,     Icons.Filled.Dns)
    object ShowMdmConfigurations : AppScreen("show_mdm_configurations", R.string.nav_show_mdm_configs, Icons.Filled.AdminPanelSettings)
    object Settings       : AppScreen("settings",         R.string.nav_settings,         Icons.Filled.Settings)
    object Presets        : AppScreen("presets",          R.string.nav_presets,          Icons.Filled.Bookmarks)
    object AppLogs        : AppScreen("app_logs",         R.string.nav_app_logs,         Icons.Filled.Description)
    object MoreTools      : AppScreen("more_tools",       R.string.nav_more,             Icons.Filled.MoreHoriz)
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
// Activity
// ─────────────────────────────────────────────────────────────────────────────

class MainActivity : ComponentActivity() {
    private var initialIntentHandled = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguageManager.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        initialIntentHandled = savedInstanceState?.getBoolean(
            PendingBulkIntentLaunchStore.STATE_INITIAL_INTENT_HANDLED,
            false,
        ) ?: false

        // Clean up stale .running-tasks marker from a previous crash (cold start only —
        // never delete an active marker on screen rotation or locale recreate()).
        if (savedInstanceState == null) {
            try {
                val runningFile = File(filesDir, ".running-tasks")
                if (runningFile.exists()) {
                    runningFile.delete()
                }
            } catch (_: Exception) {
                // Silently ignore - just ensure stale marker is cleared
            }
        }

        // Bootstrap AppLogger + crash handler and ProxyPacLogger from persisted/MDM settings
        // so diagnostic events are captured on every screen before Settings is ever opened.
        val appLogger = AppLogger.getInstance(
            logFile = File(applicationContext.filesDir, "app-logs.log"),
        )
        appLogger.installCrashHandler()
        // Register initial MDM presets sync guard synchronously before Compose creates ViewModels.
        ManagedPresetProvider.getInstance(applicationContext)

        lifecycleScope.launch {
            val container = AppContainer.getInstance(applicationContext)
            val settingsRepo = container.settingsRepository
            val loggingEnabled = settingsRepo
                .proxyConfigFlow
                .first()
                .loggingEnabled
            container.proxyPacLogger.enabled = loggingEnabled

            val loggingConfig = settingsRepo.loggingConfigFlow.first()
            container.managedConfigRepository.refreshConfig()
            val mdmConfig = container.managedConfigRepository.configFlow.value
            val effectiveEnabled = mdmConfig.appLoggingEnabled ?: loggingConfig.enabled
            val effectiveVerbose = mdmConfig.appVerboseLoggingEnabled ?: loggingConfig.verboseEnabled
            if (mdmConfig.appLoggingEnabled != null && mdmConfig.appLoggingEnabled != loggingConfig.enabled) {
                settingsRepo.updateAppLoggingEnabled(mdmConfig.appLoggingEnabled)
            }
            if (mdmConfig.appVerboseLoggingEnabled != null && mdmConfig.appVerboseLoggingEnabled != loggingConfig.verboseEnabled) {
                settingsRepo.updateVerboseLoggingEnabled(mdmConfig.appVerboseLoggingEnabled)
            }
            if (mdmConfig.bulkActionsKeepScreenOn != null) {
                settingsRepo.updateBulkActionsKeepScreenOn(mdmConfig.bulkActionsKeepScreenOn)
            }
            val mdmIpv6 = mdmConfig.ipv6DnsResolution
            val mdmIpv4 = if (mdmIpv6 == true && mdmConfig.ipv4DnsResolution == true) {
                appLogger.w(
                    LogCategory.MDM,
                    "MDM pushed both ipv6_dns_resolution and ipv4_dns_resolution as true; ipv6_dns_resolution takes precedence",
                )
                false
            } else {
                mdmConfig.ipv4DnsResolution
            }
            if (mdmIpv6 == true) {
                settingsRepo.updateIpv6DnsResolution(true)
            } else if (mdmIpv4 == true) {
                settingsRepo.updateIpv4DnsResolution(true)
            } else {
                if (mdmIpv6 == false) settingsRepo.updateIpv6DnsResolution(false)
                if (mdmIpv4 == false) settingsRepo.updateIpv4DnsResolution(false)
            }
            val validMdmDns = mdmConfig.dnsServer?.let { rawMdmDns ->
                val trimmed = rawMdmDns.trim()
                if (DnsServerSpec.parse(trimmed, DnsServerSource.APP_SETTINGS) != null) {
                    trimmed
                } else {
                    appLogger.w(
                        LogCategory.MDM,
                        "Ignoring invalid MDM dns_server value: \"$trimmed\"",
                    )
                    null
                }
            }
            val targetMdmDnsEnabled = when {
                mdmConfig.dnsServerEnabled != null -> mdmConfig.dnsServerEnabled
                validMdmDns != null -> true
                else -> null
            }
            if (validMdmDns != null || targetMdmDnsEnabled != null) {
                val currentDnsConfig = settingsRepo.customDnsConfigFlow.first()
                val nextServer = validMdmDns ?: currentDnsConfig.server
                val nextEnabled = targetMdmDnsEnabled ?: currentDnsConfig.enabled
                val serverChanged = validMdmDns != null && validMdmDns != currentDnsConfig.server
                if (serverChanged || nextEnabled != currentDnsConfig.enabled) {
                    settingsRepo.saveCustomDnsConfig(
                        currentDnsConfig.copy(
                            enabled = nextEnabled,
                            server = nextServer,
                            lastTested = if (serverChanged) 0L else currentDnsConfig.lastTested,
                            lastTestResult = if (serverChanged) null else currentDnsConfig.lastTestResult,
                        )
                    )
                }
            }
            appLogger.applyConfig(
                loggingConfig.copy(
                    enabled = effectiveEnabled,
                    verboseEnabled = effectiveVerbose,
                )
            )

            val versionName = runCatching {
                packageManager.getPackageInfo(packageName, 0).versionName
            }.getOrNull() ?: "unknown"
            appLogger.i(LogCategory.APP, "Application started (v$versionName)")

            val systemLang = AppLanguageManager.readSystemAppLocale(applicationContext)
            val persistedLang = settingsRepo.appLanguageFlow.first()
            val mdmLang = mdmConfig.appLanguage?.let { AppLanguage.fromStorageValue(it) }
            if (mdmLang != null && mdmLang != persistedLang) {
                val previousEffective = AppLanguageManager.readEffectiveLanguage(applicationContext)
                settingsRepo.updateAppLanguage(mdmLang)
                val handledBySystem = AppLanguageManager.applyLanguage(applicationContext, mdmLang)
                if (!handledBySystem && mdmLang != previousEffective) {
                    recreate()
                }
            } else if (systemLang != null && systemLang != persistedLang) {
                settingsRepo.updateAppLanguage(systemLang)
                AppLanguageManager.applyLanguage(applicationContext, systemLang)
            } else if (systemLang == null) {
                val cachedLang = AppLanguageManager.readCachedLanguage(applicationContext)
                if (persistedLang != cachedLang) {
                    AppLanguageManager.applyLanguage(applicationContext, persistedLang)
                }
            }
        }

        if (!initialIntentHandled) {
            // Keep intent.data intact in onCreate so Intent.filterEquals() callers (e.g. ActivityScenario)
            // still recognize lifecycle transitions; auto_run is stripped and initialIntentHandled is
            // saved in onSaveInstanceState to prevent replay across recreation.
            handleBulkLaunchIntent(intent, sanitizeData = false)
            initialIntentHandled = true
        }

        setContent {
            NtpDigPingMoreTheme {
                AppRoot()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleBulkLaunchIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(
            PendingBulkIntentLaunchStore.STATE_INITIAL_INTENT_HANDLED,
            initialIntentHandled,
        )
    }

    private fun handleBulkLaunchIntent(intent: Intent?, sanitizeData: Boolean = true) {
        val launch = PendingBulkIntentLaunchStore.postFromIntent(intent, sanitizeData = sanitizeData)
        if (launch != null) {
            setIntent(intent)
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Root composable with NavHost + bottom bar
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

// ─────────────────────────────────────────────────────────────────────────────
// Shared Snackbar & badge helpers
// ─────────────────────────────────────────────────────────────────────────────

val LocalAppSnackbarHostState = staticCompositionLocalOf<SnackbarHostState?> { null }

@Composable
fun ObserveSnackbarEvents(events: Flow<UiText>, durationMs: Long? = null) {
    val snackbarHostState = LocalAppSnackbarHostState.current ?: return
    val context = LocalContext.current
    LaunchedEffect(events, snackbarHostState, durationMs) {
        events.collect { uiText ->
            val msg = uiText.resolve(context)
            if (durationMs != null) {
                withTimeoutOrNull(durationMs) {
                    snackbarHostState.showSnackbar(
                        message = msg,
                        duration = SnackbarDuration.Indefinite,
                    )
                }
                snackbarHostState.currentSnackbarData?.dismiss()
            } else {
                snackbarHostState.showSnackbar(
                    message = msg,
                    duration = SnackbarDuration.Short,
                )
            }
        }
    }
}

@Composable
fun Ipv6Badge(
    modifier: Modifier = Modifier,
    contentDescriptionText: String = stringResource(R.string.cd_ipv6_active),
    onClick: (() -> Unit)? = null,
) {
    val badgeContent: @Composable (Modifier) -> Unit = { surfaceModifier ->
        Surface(
            modifier = surfaceModifier,
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.tertiaryContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.35f)),
        ) {
            Text(
                text = stringResource(R.string.badge_ipv6),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
    if (onClick != null) {
        Box(
            modifier = modifier
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(6.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .semantics(mergeDescendants = true) {
                    contentDescription = contentDescriptionText
                },
            contentAlignment = Alignment.Center,
        ) {
            badgeContent(Modifier)
        }
    } else {
        badgeContent(
            modifier.semantics { contentDescription = contentDescriptionText },
        )
    }
}

@Composable
fun Ipv4Badge(
    modifier: Modifier = Modifier,
    contentDescriptionText: String = stringResource(R.string.cd_ipv4_active),
    onClick: (() -> Unit)? = null,
) {
    val badgeContent: @Composable (Modifier) -> Unit = { surfaceModifier ->
        Surface(
            modifier = surfaceModifier,
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.35f)),
        ) {
            Text(
                text = stringResource(R.string.badge_ipv4),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
    if (onClick != null) {
        Box(
            modifier = modifier
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(6.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .semantics(mergeDescendants = true) {
                    contentDescription = contentDescriptionText
                },
            contentAlignment = Alignment.Center,
        ) {
            badgeContent(Modifier)
        }
    } else {
        badgeContent(
            modifier.semantics { contentDescription = contentDescriptionText },
        )
    }
}

@Composable
fun DnsBadge(
    dnsServer: String,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(R.string.cd_dns_active, dnsServer)
    val badgeContent: @Composable (Modifier) -> Unit = { surfaceModifier ->
        Surface(
            modifier = surfaceModifier,
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.primary,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.35f)),
        ) {
            Text(
                text = stringResource(R.string.badge_dns),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
    if (onClick != null) {
        Box(
            modifier = modifier
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(6.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .semantics(mergeDescendants = true) {
                    contentDescription = description
                },
            contentAlignment = Alignment.Center,
        ) {
            badgeContent(Modifier)
        }
    } else {
        badgeContent(
            modifier.semantics { contentDescription = description },
        )
    }
}

@Composable
fun ProxyBadge(
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary,
    size: Dp = 18.dp,
    contentDescriptionText: String = stringResource(R.string.cd_proxy_used),
    onClick: (() -> Unit)? = null,
) {
    if (onClick != null) {
        Box(
            modifier = modifier
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(6.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .semantics(mergeDescendants = true) {
                    contentDescription = contentDescriptionText
                }
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(id = R.drawable.ic_proxy),
                contentDescription = null,
                modifier = Modifier.size(size),
                tint = tint,
            )
        }
    } else {
        Icon(
            painter = painterResource(id = R.drawable.ic_proxy),
            contentDescription = contentDescriptionText,
            modifier = modifier.size(size),
            tint = tint,
        )
    }
}

@Composable
fun HistoryContextBadges(
    isIpv6: Boolean,
    isProxyfied: Boolean = false,
    modifier: Modifier = Modifier,
    isForcedIpv4: Boolean = false,
) {
    val showIpv4 = !isIpv6 && isForcedIpv4
    if (!isIpv6 && !showIpv4 && !isProxyfied) return
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (isIpv6) {
            Ipv6Badge(contentDescriptionText = stringResource(R.string.cd_ipv6_used))
        } else if (showIpv4) {
            Ipv4Badge(contentDescriptionText = stringResource(R.string.cd_ipv4_used))
        }
        if (isProxyfied) {
            ProxyBadge()
        }
    }
    Spacer(Modifier.width(8.dp))
}

// ─────────────────────────────────────────────────────────────────────────────
// NTP Check screen
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun NtpCheckScreen(
    viewModel: SimpleNtpViewModel = viewModel(
        factory = SimpleNtpViewModel.factory(LocalContext.current),
    ),
) {
    val uiState by viewModel.uiState.collectAsState()
    val presetState by viewModel.presetUiState.collectAsState()
    val presetModalState = rememberToolPresetModalState()
    val focusManager = LocalFocusManager.current

    ObserveSnackbarEvents(viewModel.snackbarEvents)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 20.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        PresetSelectorBar(
            presetState = presetState,
            enabled = !uiState.isLoading,
            onChipClick = { preset -> presetModalState.onChipClick(preset, presetState, viewModel.presetController) },
            onOpenPicker = { presetModalState.showPickerSheet = true },
            onDismissRemovedMdmNotice = { viewModel.presetController.dismissRemovedMdmNotice() },
        )

        // ── Server Address + Port Row ─────────────────────────────────
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            OutlinedTextField(
                value = uiState.serverAddress,
                onValueChange = viewModel::onServerAddressChange,
                label = { Text(stringResource(R.string.ntp_label_server_address)) },
                placeholder = { Text(stringResource(R.string.ntp_placeholder_server)) },
                singleLine = true,
                enabled = !uiState.isLoading,
                trailingIcon = {
                    if (uiState.serverAddress.isNotEmpty() && !uiState.isLoading) {
                        IconButton(onClick = { viewModel.onServerAddressChange("") }) {
                            Icon(
                                imageVector = Icons.Filled.Clear,
                                contentDescription = stringResource(R.string.common_btn_clear),
                            )
                        }
                    }
                },
                modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Next,
                ),
                isError = uiState.result is NtpResult.Error ||
                        uiState.result is NtpResult.DnsFailure,
                supportingText = {
                    when (val r = uiState.result) {
                        is NtpResult.DnsFailure ->
                            Text(
                                text = r.detail ?: stringResource(
                                    when {
                                        r.noAaaaRecord -> R.string.error_no_aaaa_record
                                        r.noARecord -> R.string.error_no_a_record
                                        else -> R.string.ntp_error_dns_failure
                                    },
                                    r.host,
                                ),
                                color = MaterialTheme.colorScheme.error,
                            )
                        is NtpResult.Error ->
                            Text(r.uiMessage?.resolve() ?: r.message, color = MaterialTheme.colorScheme.error)
                        else -> {}
                    }
                },
            )
            OutlinedTextField(
                value = uiState.port,
                onValueChange = viewModel::onPortChange,
                label = { Text(stringResource(R.string.common_label_port)) },
                placeholder = { Text(stringResource(R.string.common_placeholder_port_123)) },
                singleLine = true,
                modifier = Modifier.width(90.dp),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(
                    onGo = {
                        focusManager.clearFocus()
                        viewModel.checkReachability()
                    },
                ),
            )
        }

        // ── Check + Save Preset Row ───────────────────────────────────
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = {
                    focusManager.clearFocus()
                    if (uiState.isLoading) viewModel.cancelCheck() else viewModel.checkReachability()
                },
                enabled = uiState.isLoading || uiState.serverAddress.isNotBlank(),
                modifier = Modifier
                    .weight(1f)
                    .height(52.dp),
                shape = RoundedCornerShape(12.dp),
                colors = if (uiState.isLoading) {
                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                } else {
                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                },
            ) {
                if (uiState.isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onError,
                    )
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.Filled.Stop,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.common_btn_stop), fontWeight = FontWeight.Medium)
                } else {
                    Text(stringResource(R.string.ntp_btn_check), fontWeight = FontWeight.Medium)
                }
            }
            PresetStarActionButton(
                presetState = presetState,
                enabled = !uiState.isLoading && (presetState.selectedPreset != null || uiState.serverAddress.isNotBlank()),
                onClick = {
                    presetModalState.onStarButtonClick(
                        presetState = presetState,
                        canSaveCurrentForm = uiState.serverAddress.isNotBlank(),
                    )
                },
            )
        }

        // ── Results Card ─────────────────────────────────────────────
        AnimatedVisibility(
            visible = uiState.result != null,
            enter = fadeIn(tween(300)) + slideInVertically(tween(300)) { it / 3 },
            exit  = fadeOut(tween(200)),
        ) {
            uiState.result?.let { result ->
                ResultCard(
                    result = result,
                    isIpv6 = uiState.resultIsIpv6,
                    isForcedIpv4 = uiState.resultIsForcedIpv4,
                )
            }
        }

        // ── Query History ─────────────────────────────────────────────
        AnimatedVisibility(
            visible = uiState.history.isNotEmpty(),
            enter = fadeIn(tween(400)),
            exit  = fadeOut(tween(200)),
        ) {
            HistorySection(
                entries = uiState.history,
                isEntryMatchedByPreset = { entry ->
                    presetState.matchesPreset(NtpPresetConfig(server = entry.server, port = entry.port))
                },
                onEntryClick = { entry ->
                    focusManager.clearFocus()
                    viewModel.selectHistoryEntry(entry)
                },
                onSavePresetClick = { entry ->
                    presetModalState.openHistorySaveDialog(
                        config = NtpPresetConfig(server = entry.server, port = entry.port),
                        isIpv6 = entry.isIpv6,
                        hostOrTarget = entry.server,
                        isForcedIpv4 = entry.forceIpv4,
                    )
                },
                onClearHistory = viewModel::clearHistory,
            )
        }
    }

    ToolPresetModalsHost(
        controller = viewModel.presetController,
        presetState = presetState,
        currentConfig = viewModel::currentPresetConfiguration,
        canSaveCurrentForm = uiState.serverAddress.isNotBlank(),
        modalState = presetModalState,
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// Result card
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun ResultCard(
    result: NtpResult,
    isIpv6: Boolean = false,
    isForcedIpv4: Boolean = false,
) {
    val isSuccess = result is NtpResult.Success
    val cardColor = if (isSuccess)
        MaterialTheme.colorScheme.secondaryContainer
    else
        MaterialTheme.colorScheme.errorContainer

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = cardColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        val statusText = when (result) {
            is NtpResult.Success -> buildString {
                appendLine("Status: Reachable")
                appendLine("Server time: ${result.serverTime}")
                appendLine("Clock offset: ${result.offsetMs} ms")
                appendLine("RTT: ${result.delayMs} ms")
                result.resolvedIp?.let { append("Resolved IP: $it") }
            }.trimEnd()
            is NtpResult.NoNetwork -> stringResource(R.string.common_msg_no_network)
            is NtpResult.Timeout -> stringResource(R.string.ntp_msg_timeout)
            is NtpResult.DnsFailure -> result.detail ?: stringResource(
                when {
                    result.noAaaaRecord -> R.string.error_no_aaaa_record
                    result.noARecord -> R.string.error_no_a_record
                    else -> R.string.ntp_error_dns_failure
                },
                result.host,
            )
            is NtpResult.Error -> result.uiMessage?.resolve() ?: result.message
        }
        SelectionContainer {
        Column(modifier = Modifier.padding(20.dp)) {
            StatusHeader(
                result = result,
                isIpv6 = isIpv6,
                isForcedIpv4 = isForcedIpv4,
                copyText = statusText,
            )

            if (result is NtpResult.Success) {
                Spacer(Modifier.height(16.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.2f))
                Spacer(Modifier.height(16.dp))

                MetricRow(label = stringResource(R.string.ntp_result_label_server_time), value = result.serverTime)
                Spacer(Modifier.height(10.dp))
                MetricRow(label = stringResource(R.string.ntp_result_label_clock_offset), value = "${result.offsetMs} ms")
                Spacer(Modifier.height(10.dp))
                MetricRow(label = stringResource(R.string.ntp_result_label_rtt),          value = "${result.delayMs} ms")
                result.resolvedIp?.let { ip ->
                    Spacer(Modifier.height(10.dp))
                    MetricRow(label = stringResource(R.string.common_label_resolved_ip), value = ip)
                }
            }

            if (result is NtpResult.NoNetwork) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.common_msg_no_network),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }

            if (result is NtpResult.Timeout) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.ntp_msg_timeout),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }

            if (result is NtpResult.DnsFailure) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = result.detail ?: stringResource(
                        when {
                            result.noAaaaRecord -> R.string.error_no_aaaa_record
                            result.noARecord -> R.string.error_no_a_record
                            else -> R.string.ntp_error_dns_failure
                        },
                        result.host,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }

            if (result is NtpResult.Error) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = result.uiMessage?.resolve() ?: result.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
        }
    }
}

@Composable
private fun StatusHeader(
    result: NtpResult,
    isIpv6: Boolean = false,
    isForcedIpv4: Boolean = false,
    copyText: String = "",
) {
    val (icon, labelResId, tint) = when (result) {
        is NtpResult.Success    ->
            Triple(Icons.Filled.CheckCircle, R.string.ntp_status_reachable,           MaterialTheme.colorScheme.secondary)
        is NtpResult.NoNetwork  ->
            Triple(Icons.Filled.WifiOff,     R.string.common_label_no_network,        MaterialTheme.colorScheme.error)
        is NtpResult.Timeout    ->
            Triple(Icons.Filled.Error,       R.string.ntp_status_unreachable_timeout, MaterialTheme.colorScheme.error)
        is NtpResult.DnsFailure ->
            Triple(Icons.Filled.Error,       R.string.ntp_status_unreachable_dns,     MaterialTheme.colorScheme.error)
        is NtpResult.Error      ->
            Triple(Icons.Filled.Error,       R.string.common_label_error,             MaterialTheme.colorScheme.error)
    }
    val label = stringResource(labelResId)

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(32.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.common_label_status),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        }
        if (isIpv6) {
            Ipv6Badge(contentDescriptionText = stringResource(R.string.cd_ipv6_used))
        } else if (isForcedIpv4) {
            Ipv4Badge(contentDescriptionText = stringResource(R.string.cd_ipv4_used))
        }
        CopyResultIconButton(
            textToCopy = { copyText },
            tint = if (result is NtpResult.Success) {
                MaterialTheme.colorScheme.onSecondaryContainer
            } else {
                MaterialTheme.colorScheme.onErrorContainer
            },
        )
    }
}

@Composable
private fun MetricRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1.5f),
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// History section
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun HistorySection(
    entries: List<NtpHistoryEntry>,
    isEntryMatchedByPreset: (NtpHistoryEntry) -> Boolean,
    onEntryClick: (NtpHistoryEntry) -> Unit,
    onSavePresetClick: (NtpHistoryEntry) -> Unit,
    onClearHistory: () -> Unit,
) {
    ToolHistoryCard(
        title = stringResource(R.string.ntp_history_title),
        entries = entries,
        onClearHistory = onClearHistory,
        onEntryClick = onEntryClick,
        leadingContent = { entry ->
            Text(
                text = entry.timestamp,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "ntp://${entry.server}:${entry.port}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
            )
        },
        trailingContent = { entry ->
            HistoryContextBadges(isIpv6 = entry.isIpv6, isForcedIpv4 = entry.forceIpv4)
            Icon(
                imageVector = if (entry.success) Icons.Filled.CheckCircle else Icons.Filled.Error,
                contentDescription = if (entry.success) stringResource(R.string.common_cd_success) else stringResource(R.string.common_cd_failed),
                tint = if (entry.success)
                    MaterialTheme.colorScheme.secondary
                else
                    MaterialTheme.colorScheme.error,
                modifier = Modifier.size(20.dp),
            )
            HistoryRowPresetStarButton(
                isSavedAsPreset = isEntryMatchedByPreset(entry),
                onClick = { onSavePresetClick(entry) },
            )
        },
    )
}
