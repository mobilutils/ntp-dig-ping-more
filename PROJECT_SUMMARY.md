# Project Summary: NTP DIG PING MORE

A modern, Material 3 Android application for professional network diagnostics (**v4.15**, `versionCode 102`), featuring 12 diagnostic and workflow modules: NTP, DNS (DIG), Ping, Traceroute, Port Scanning, LAN Scanning, Google Time Sync, HTTPS Certificate Inspection, Curl (HTTP/1.1 & HTTPS), Device Info, App Logs, and Bulk Actions, plus a central Presets manager (per-tool quick chips, Cross-Tool Environments, and Workflows), global Settings, and enterprise MDM / Managed Configuration support.

## Tech Stack

| Layer | Technology |
|---|---|
| **Language** | Kotlin 2.2.10 |
| **UI Framework** | Jetpack Compose (BOM 2025.01.00) + Material 3 |
| **Architecture** | MVVM (ViewModel + StateFlow) with manual DI (`AppContainer`) |
| **Navigation** | Jetpack Navigation Compose 2.8.9 (Bottom Bar + responsive `NavigationRail`) |
| **Concurrency** | Kotlin Coroutines (`Dispatchers.IO` / `Dispatchers.Main`) |
| **Networking** | Apache Commons Net 3.11.1 (`NTPUDPClient`), dnsjava 3.6.2 (`SimpleResolver`), `HttpURLConnection` (Google Time Sync), raw HTTP/1.1 & TLS sockets (`CurlRepository`, `HttpsCertRepository`) |
| **PAC Evaluation** | AndroidX JavaScriptEngine 1.1.0 (`androidx.javascriptengine`) |
| **Persistence** | AndroidX Preferences DataStore + rolling internal log file (`app-logs.log`) |
| **Testing** | JUnit 4, MockK 1.13.12, Coroutines Test 1.8.1 (930 unit tests across 73 files; 71 instrumented tests across 17 `androidTest` files) |
| **Build System** | AGP 9.4.1 + Gradle Kotlin DSL (JDK 17, build-tools `36.0.0`) |
| **Min SDK** | 26 (Android 8.0) |
| **Target SDK** | 37 (Android 17) |

## Key Features

- **NTP Check**: Test reachability of NTP servers, showing server time, clock offset, and round-trip delay.
- **DIG Test**: Perform advanced DNS resolution directly via specified or custom DNS servers using `dnsjava`, supporting `A`, `AAAA`, `CNAME`, `MX`, `NS`, `TXT`, `CAA`, and `ANY` records.
- **Ping**: Live ICMP / ICMPv6 ping stream with real-time monospace terminal output, summary stats, and cancellation.
- **Traceroute**: Hop-by-hop network path discovery implemented via TTL-probing ICMP packets.
- **Port Scanner**: Concurrent TCP/UDP port range scanning with live progress and discovery logs.
- **LAN Scanner**: Subnet device discovery with IP, hostname, MAC, and latency; custom range scanning and ARP parsing.
- **Google Time Sync**: Queries `http://clients2.google.com/time/1/current`, strips the XSSI prefix, and computes RTT, clock offset, and corrected server time using T1/T4 timestamps.
- **HTTPS Cert Inspector**: TLS handshake analysis, certificate chain inspection, expiry warnings, fingerprints, and Proxy PAC `CONNECT` tunnel support.
- **Curl (HTTP/1.1 & HTTPS)**: Diagnostic HTTP/HTTPS client with headers, redirects, TLS inspection, sensitive-header redaction, `--ipv4`/`--ipv6`, custom DNS, Proxy PAC, and `--resolve` IP pinning.
- **Device Info**: Device identity, network state, battery, storage, certificates, and active `App DNS Override`.
- **App Logs**: Structured rolling logger (`AppLogger`, 2,000-entry cap, secret redaction, crash hook) with full viewer, TopAppBar Quick-Peek sheet, and sanitized Share/SAF export (optional same-PID `logcat`).
- **Bulk Actions**: Batch execution of diagnostic pseudo-commands from JSON configs (including `--preset <id>` expansion, `url-proxypac` / `file-proxypac`, CSV/text reports, and headless ADB/MDM automation).
- **Presets, Environments & Workflows**: Per-tool quick chips, cross-tool site profiles, reusable workflows, bundled sample pack, versioned JSON import/export with conflict preview & undo, and MDM managed presets.
- **Settings & MDM**: Global timeouts, mutually exclusive explicit IPv4/IPv6 DNS resolution, Custom DNS Server override, Proxy PAC configuration, Diagnostics & Logging controls, in-app language selector (`system`, `en`, `fr`), and **22** Android Managed Configuration keys (`10` XML groups / `12` UI categories).
- **Persistence**: Persistent query history for all tools (**5 entries** default; **10 entries** for LAN Scanner) using Preferences DataStore.

## Core Views & Screens

All views follow a Material 3 design with dark mode support, adaptive terminals, and responsive `NavigationRail` on wide windows.

- **Bottom Navigation / Rail**: Primary diagnostic tools plus **More** overflow hub.
- **Tool Screens**: NTP, DIG, Ping, Traceroute, Port Scanner, LAN Scanner, Google Time Sync, HTTPS Cert Inspector, Curl, Device Info, App Logs, Bulk Actions, Presets, Settings, and Show MDM Configurations.

## Project Structure

```text
app/src/main/java/io/github/mobilutils/ntp_dig_ping_more/
├── MainActivity.kt               # Activity entry point, intent forwarding, AppLogger init
├── AppNavHost.kt                 # NavHost, bottom nav / NavigationRail, QuickLogsBottomSheet
├── MdmStartupSynchronizer.kt     # Startup MDM sync (logging, presets, language)
├── MdmBulkAutoRunTracker.kt      # Once-per-revision MDM Bulk Actions auto-run tracking
├── NetworkBadges.kt              # Shared IPv4/IPv6, DNS, and Proxy TopAppBar badges
├── DnsResolutionHelper.kt        # Centralized HostResolver & A/AAAA-only DNS lookup
├── SubprocessRunner.kt           # Cancellable streaming subprocess runner
├── TlsSupport.kt                 # Shared TLS, SNI, PKIX & proxy tunnel helpers
├── SensitiveHeaderHelper.kt      # Secret redaction helpers
├── *Screen.kt / *Repository.kt / *ViewModel.kt / *HistoryStore.kt
├── BulkActions*.kt / Bulk*.kt    # Bulk Actions UI, parser, runners, exporters & reports (20 files)
├── ShowMDMConfigurations*.kt     # Active MDM Managed Configuration inspector (12 UI categories)
├── Settings*.kt                  # Global settings UI & ViewModel
├── di/                           # AppContainer.kt (process-scoped manual DI)
├── history/                      # JsonHistoryStore.kt (shared DataStore JSON history)
├── presets/                      # Models, store, repo, codec, cipher, compiler & UI tabs/dialogs (21 files)
├── settings/                     # SettingsDataStore, SettingsRepository, ManagedConfigRepository, AppLanguage, CustomDnsConfig, ProxyConfig
├── logging/                      # AppLogger, LogModels, LogExporter, AppLogsViewModel, AppLogsScreen
├── proxy/                        # JsEngine, PacSandboxManager, AndroidXJsEngine, ProxyPacLogger, ProxyResolver
├── deviceinfo/                   # DeviceInfoModels, SystemInfoRepository, DeviceInfoViewModel, DeviceInfoScreen
└── ui/
    ├── components/               # AccessibleRows, ScrollbarModifiers, ToolHistoryCard
    └── theme/                    # Material 3 colors, typography, theme
```

## Internal Dependencies (Key)

- `libs.commons.net`: NTP UDP packet exchange (`NTPUDPClient`).
- `libs.dnsjava`: Direct DNS resolution bypassing the OS resolver (`SimpleResolver`).
- `libs.androidx.javascriptengine` + `libs.kotlinx.coroutines.guava`: Sandboxed PAC script evaluation.
- `libs.amdx.datastore.preferences`: Lightweight persistence for tool history and global settings.
- `libs.androidx.navigation.compose` + `libs.androidx.material.icons.extended`: Compose navigation and Material icon set.
- `libs.junit`, `libs.mockk`, `libs.kotlinx.coroutines.test`, `libs.org.json`: JVM unit test suite.
- `java.net.HttpURLConnection`: Google Time Sync HTTP fetch (XSSI prefix stripped before `org.json` parsing).
