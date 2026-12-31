# Network Utilities Checker

<p align="left">
  <img src="docs/public/images/icon_ntp-dig-ping-more_macgiver.png" alt="App Icon" width="128" height="128">
</p>

A modern Android app for network diagnostics (**v4.15**, `versionCode 102`): **NTP reachability testing**, **DNS lookup (DIG)** (`A`, `AAAA`, `CNAME`, `MX`, `NS`, `TXT`, `CAA`, `ANY`), **Ping**, **Traceroute**, **Port Scanner**, **LAN Scanner**, **Google Time Sync**, **HTTPS Certificate Inspector**, **Curl (HTTP/1.1 & HTTPS)**, **Device Info**, **App Logs**, and **Bulk Actions** (batch execute commands from a JSON config with `--preset <id>` expansion), with a central **Presets** manager (per-tool quick chips, **Cross-Tool Environments / Site Profiles** for one-tap switching across tools, enterprise MDM managed presets & environments, versioned JSON import/export with conflict preview & undo, bundled sample pack, and published `presets.schema.json`). Includes a global **Settings** screen with configurable operation timeouts, optional **IPv6 dns resolution** (explicit AAAA DNS lookup) or mutually exclusive **IPv4 dns resolution** (explicit A-record lookup), optional **Custom DNS Configuration** (enable/disable switch, `IP[:port]` or `[IPv6]:port` override, persisted test history), optional **Proxy PAC** routing, **Diagnostics & Logging** (live log viewer, Quick-Peek TopAppBar sheet, and sanitized log/logcat export), and an in-app **General / Language** selector (`System default`, `English`, `Français`).

Available on the playstore: https://play.google.com/store/apps/details?id=io.github.mobilutils.ntp_dig_ping_more
Github pages: [https://mobilutils.github.io/ntp-dig-ping-more/](https://mobilutils.github.io/ntp-dig-ping-more/)

## Visuals

| NTP Check | DIG | PING |
|---|---|---|
| ![NTP Check](./docs/public/images/1_screencap_ntp.jpg) | ![DIG](./docs/public/images/2_screencap_dig.jpg) | ![PING](./docs/public/images/3_screencap_ping.jpg) |
| More menu | Settings | Bulk Actions |
| ![More menu](./docs/public/images/4_screencap_more.jpg) | ![Settings](./docs/public/images/5_screencap_settings_top.jpg) | ![Bulk Actions](./docs/public/images/6_screencap_bulkactions.jpg) |
| Traceroute | Port Scan | LAN Scan |
| ![Traceroute](./docs/public/images/7_screencap_traceroute.jpg) | ![Port Scan](./docs/public/images/8_screencap_portscan.jpg) | ![LAN Scan](./docs/public/images/9_screencap_lanscan.jpg) |
| Google Time Sync | HTTPS Cert | Device Info |
| ![Google Time Sync](./docs/public/images/10_screencap_ggtimesync.jpg) | ![HTTPS Cert](./docs/public/images/11_screencap_checkcert_expired.jpg) | ![Device Info](./docs/public/images/12_screencap_deviceinfo.jpg) |
| Curl | App Logs | Presets |
| ![Curl](./docs/public/images/13_screencap_curl_good.jpg) | ![App Logs](./docs/public/images/14_screencap_applogs.jpg) | ![Presets](./docs/public/images/15_screencap_presets_tab.jpg) |

More to Github pages : [Github Pages](https://mobilutils.github.io/ntp-dig-ping-more/en/available-features)


#### Supported Pseudo-Commands

| Command | Syntax | Description |
|---|---|---|
| `ping` | `ping -c N [-t W] [--ipv4\|--ipv6] [--dns-server ip[:port]] host` | ICMP / ICMPv6 ping (`ping6` / `ping -6` when `--ipv6`; N packets, -t W = per-packet wait in seconds + coroutine timeout) |
| `dig` | `dig [@server] [--dns-server ip[:port]] [-t T] [--type TYPES] fqdn` | DNS lookup (`A,AAAA` default; supports `A`, `AAAA`, `CNAME`, `MX`, `NS`, `TXT`, `CAA`, `ANY`; `-t T` = timeout in seconds) |
| `ntp` | `ntp [-p port] [-t T] [--ipv4\|--ipv6] [--dns-server ip[:port]] [pool]` | NTP query (`-p` UDP port, default 123; `-t T` command timeout in seconds) |
| `port-scan` | `port-scan [-p ports] [-u] [-t S] [--ipv4\|--ipv6] [--dns-server ip[:port]] host` | TCP/UDP port scan (`-u` / `--udp` for UDP; `-p` list/ranges, default 22; `-t S` per-port timeout in seconds) |
| `checkcert` | `checkcert -p port [-t T] [--ipv4\|--ipv6] [--dns-server ip[:port]] host` | HTTPS certificate check (-t T = coroutine timeout in seconds) |
| `curl` | `curl [flags] [--ipv4\|--ipv6] [--dns-server ip[:port]] [--secure] [--resolve host:port:ip[,ip2]] host_or_url` | HTTP/1.1 & HTTPS diagnostic request (supports Proxy PAC, `--dns-server`, `--ipv6`, and `--resolve`) |
| `device-info` | `device-info` | Device identity, network, battery, storage (no -t; shows `App DNS Override` when active) |
| `tracert` | `tracert [-m maxHops] [-t T] [--ipv4\|--ipv6] [--dns-server ip[:port]] host` | TTL-probing traceroute (`-m` max hops, default 30; `-t T` command timeout) |
| `google-timesync` | `google-timesync [--ipv4\|--ipv6] [--dns-server ip[:port]]` | Google time sync |
| `lan-scan` | `lan-scan [--dns-server ip[:port]]` | LAN subnet device discovery (PTR lookups via custom DNS when set) |
| `sleep` | `sleep N` | Pause execution for N seconds (1–3600s) |
| `comment` | `comment 'text'` | Report annotation / comment (not counted as an action) |

**Timeout precedence:** per-command `-t` > config-level `"timeout"` > default 30s.

**Per-command IPv6 resolution (`--ipv6`):** Supported on `ping`, `ntp`, `port-scan` (note: no `portscan` alias), `checkcert`, `curl`, `tracert`, and `google-timesync`. When `--ipv6` is present:
- Explicit IPv4 or IPv6 literals bypass DNS lookup completely (an explicit IPv4 literal is allowed even on IPv4-only devices).
- For FQDNs (and IPv6 literals), the device must have a routable IPv6 address on the active network — otherwise the command fails explicitly with `Device has no routable IPv6 address`.
- FQDNs are resolved explicitly via `AAAA` records only (no fallback to `A` records); missing AAAA fails with `No AAAA record found for "<host>"`.
- Matching UI result cards show an `IPv6` badge, and text output headers append `( IPv6 )`.

**Settings `"IPv6 dns resolution"` / `"IPv4 dns resolution"` (interactive tools):** Enabling the **IPv6 dns resolution** checkbox under **Settings** applies the same explicit AAAA-only resolution (with literal-IP bypass and active-network routable IPv6 check) across **NTP**, **Ping**, **Port Scan**, **Google Time Sync**, **HTTPS Cert**, **Curl**, **Traceroute**, and **Proxy PAC** (PAC fetch, proxy hostname resolution, `dnsResolve()` inside PAC evaluation, and **Test Proxy/PAC**); the mutually exclusive **IPv4 dns resolution** checkbox forces explicit A-record lookup across the same tools. When enabled, a tappable top-right `IPv6` or `IPv4` badge appears in the app bar on those 7 tool screens and opens **Settings** directly to **Network Configuration** (Settings also shows a warning if the active network currently has no routable address of that family). Similarly, the top-right `Proxy` badge (shown on **Google Time Sync**, **HTTPS Cert**, and **Curl** only when Proxy is enabled with a non-blank PAC source) and `DNS` badge (all 10 DNS-using screens) are tappable shortcuts opening **Settings** directly to **Proxy Configuration** and **Custom DNS Configuration**, respectively.

**Custom DNS Server (`Settings`, Bulk `"dns-server"`, `--dns-server`):** Under **Settings → Custom DNS Configuration**, toggle **Enable Custom DNS** on/off without losing your saved server, and define a single IPv4 or IPv6 literal with optional `:port` (`1–65535`, default `53`; brackets required for IPv6 port, e.g. `[2001:4860:4860::8888]:5353`) to override system DNS across every DNS-using command via `dnsjava` with strict failure and no fallback to system DNS. Upgrades from v3.90–v3.92 keep an existing `dns_server` enabled automatically. Precedence: `--dns-server` > bulk JSON `"dns-server"` > App Settings `dns_server` (when enabled) > system DNS (`curl --resolve` stays highest). When enabled and valid, a tappable `DNS` badge appears in the top app bar on all 10 DNS-using screens (opening **Settings → Custom DNS Configuration**), **DIG** pre-fills/falls back to it, **Device Info** shows **App DNS Override**, and **Settings** provides Quick-Pick chips (`1.0.0.1`, `8.8.8.8`, `45.11.45.11`), Clear (`×`), and **Test DNS Server** (persisting the last test result and timestamp). Also manageable via MDM keys `dns_server_enabled` and `dns_server`.

**Proxy PAC override (`url-proxypac` / `file-proxypac`):** Optional mutually exclusive global fields specifying either a PAC script URL (`url-proxypac`) or a local PAC file path (`file-proxypac`) for proxy routing. When set, the HTTP/TLS pseudo-commands `checkcert`, `curl`, and `google-timesync` route traffic through the proxy resolved by the PAC script. This is independent of the app's Settings proxy configuration and does not modify persisted settings.

**Curl `--resolve` override (`--resolve [+]host:port:addr[,addr]...`):** Pin a `host:port` to one or more literal IPv4/IPv6 addresses without modifying the HTTP `Host:` header, TLS SNI, or certificate hostname verification. Hops matching a `--resolve` rule skip DNS lookup and bypass PAC proxy routing (`DIRECT`) to reach private/staging endpoints directly:
- **Interactive Curl screen (and Presets):** Check **`--resolve`** in the **Options** dropdown and enter `host:port:ip`, `host/path:port:ip1,ip2`, or `host:port:ip1,ip2/path` directly in the Target field (with explanatory inline validation on execute, automatic stripping back to a normal URL/target when `--resolve` is unchecked, a live copyable `Command preview` bar, and an `⇄ <ip>` badge on the output card).
- **Bulk Actions (advanced usage):** Pass repeatable `--resolve <host:port:addr[,addr]...>` (or `--resolve=<...>`) flags in `curl` pseudo-commands for `*` host wildcards, multi-hop redirect pinning, custom `-X <method>`, `-m <seconds>`, and `--ipv4`/`--ipv6` overrides. See the [Curl pseudo-command documentation](https://mobilutils.github.io/ntp-dig-ping-more/en/bulk-actions/pseudo-commands#curl).

```json
{
  "url-proxypac": "http://proxy.corp.com/proxy.pac",
  "output-file": "~/files/results.txt",
  "run": {
    "cert_google": "checkcert -p 443 google.com",
    "timesync":    "google-timesync"
  }
}
```

### 🤖 ADB Automation (headless / CI)

Bulk Actions supports fully automated execution via ADB intent extras — **no user interaction required**.

#### Working commands (API 33+)

On Android 13+ (API 33), `READ_EXTERNAL_STORAGE` is no longer grantable and `file://` URIs pointing to `/sdcard/` always throw `EACCES`. The working approach uses the **app's private directory** and `run-as` for both push and pull:

```bash
APP_ID="io.github.mobilutils.ntp_dig_ping_more"
PRIVATE_DIR="/data/user/0/$APP_ID/files/files"

# 1. Push config (host-side pipe via run-as — avoids shell/sdcard permission issues)
cat scripts/config-files_bulk-actions/blkacts_single_ping_success.json \
  | adb shell "run-as $APP_ID sh -c 'cat > $PRIVATE_DIR/blkacts_single_ping_success.json'"

# 2. Launch with auto-load + auto-run (works cold or warm via onNewIntent — no am force-stop needed)
#    IMPORTANT: use --ez (boolean), NOT --es (string) — --es silently fails
adb shell am start \
    -n "$APP_ID/.MainActivity" \
    -d "file://$PRIVATE_DIR/blkacts_single_ping_success.json" \
    --ez auto_run true

# 3. Wait for execution to complete
sleep 60

# 4. Pull results (adb pull cannot read private dir — use run-as cat instead)
adb shell "run-as $APP_ID cat $PRIVATE_DIR/blkacts_single_ping_success.txt" \
  > ./test-results/blkacts_single_ping_success.txt
```

#### Common pitfalls

| Mistake | Symptom | Correct approach |
|---------|---------|-----------------|
| `--es auto_run true` | App loads config but never runs (Android logs: *"expected Boolean but value was String"*) | Use `--ez auto_run true` |
| `adb push ... /sdcard/Download/` + `file:///sdcard/...` | `EACCES (Permission denied)` on SDK 33+ — `READ_EXTERNAL_STORAGE` is no longer grantable | Push to `$PRIVATE_DIR` via `run-as` pipe |
| `adb pull /data/user/0/<pkg>/files/...` | `Permission denied` — `adb` runs as `shell` user | Use `adb shell "run-as <pkg> cat <file>"` and redirect to host |
| `adb shell "run-as <pkg> cp <file> /sdcard/..."` | `Permission denied` — `run-as` cannot write to `/sdcard/` | Use the host-redirect pull approach above |

#### Bundled script (Unix / Linux / macOS)

```bash
# Single config (default emulator)
./scripts/BULKACTIONS-ADB-SCRIPT.sh -f blkacts_single_ping_success.json

# Specific emulator
./scripts/BULKACTIONS-ADB-SCRIPT.sh -f blkacts_multi_all9_success.json -e Medium_Phone_API_35

# Fully unattended — no interactive prompts at the end
./scripts/BULKACTIONS-ADB-SCRIPT.sh -f blkacts_multi_all9_success.json --no-interact

# Show emulator window during run
./scripts/BULKACTIONS-ADB-SCRIPT.sh -f blkacts_single_ping_success.json --show-emulator

# Real device mode (skips all emulator commands)
./scripts/BULKACTIONS-ADB-SCRIPT.sh -f blkacts_multi_all9_success.json --real-device --no-interact

# Absolute path or tilde-expanded path to config
./scripts/BULKACTIONS-ADB-SCRIPT.sh -f ~/Downloads/blkacts_single_ping_success.json --no-interact
```

#### Bundled script (Windows)

```cmd
REM Single config (default emulator)
scripts\BULKACTIONS-ADB-SCRIPT.bat -f blkacts_single_ping_success.json

REM Specific emulator
scripts\BULKACTIONS-ADB-SCRIPT.bat -f blkacts_multi_all9_success.json -e Medium_Phone_API_35

REM Fully unattended — no interactive prompts at the end
scripts\BULKACTIONS-ADB-SCRIPT.bat -f blkacts_multi_all9_success.json --no-interact

REM Show emulator window during run
scripts\BULKACTIONS-ADB-SCRIPT.bat -f blkacts_single_ping_success.json --show-emulator

REM Real device mode (skips all emulator commands)
scripts\BULKACTIONS-ADB-SCRIPT.bat -f blkacts_multi_all9_success.json --real-device --no-interact

REM Path with ~ expanded to %USERPROFILE%
scripts\BULKACTIONS-ADB-SCRIPT.bat -f ~\Downloads\blkacts_single_ping_success.json --no-interact
```

Options (both scripts share the same flags):

| Flag | Description |
|---|---|
| `-f, --filepath <config>` | Config filename (required) |
| `-e, --emulator-name <name>` | AVD name to launch (default: `Medium_Phone_API_35`) |
| `-d, --real-device` | Skip emulator entirely; use connected physical device |
| `-a, --no-interact` | Suppress all prompts (auto-exit after completion) |
| `-s, --show-emulator` | Launch emulator in visible window mode |
| `-h, --help` | Show this help message |

The script handles emulator startup, push, launch, wait for marker file `.running-tasks` to be created, then to be removed, finally pull the resulting file automatically.

See the [Bulk Actions quickstart](docs/pages/en/bulk-actions/bulk-actions-create-use-jsonconfig.mdx) and the automation scripts in [`scripts/`](scripts/) (`BULKACTIONS-ADB-SCRIPT.sh`, `.bat`, `.ps1`) for details.

---

## 🏢 MDM / Managed Configuration

NTP DIG PING MORE supports **Android Managed Configurations** (App Restrictions),
enabling IT administrators to remotely pre-configure the application via any MDM/EMM platform
(Intune, Jamf, Workspace ONE, Mosyle, Kandji, …).

### Key restriction keys

| Key | Type | What it pre-fills |
|---|---|---|
| `ntp_default_server` | string | NTP server address |
| `ntp_default_port` | string | NTP UDP port |
| `dig_default_server` | string | DNS resolver |
| `dig_default_fqdn` | string | Domain name to query |
| `ping_default_host` | string | Ping target host |
| `port_scanner_default_host` | string | Port scanner host |
| `https_cert_default_host` | string | HTTPS cert host |
| `https_cert_default_port` | string | HTTPS cert port |
| `ipv6_dns_resolution` | bool | Force IPv6 DNS resolution (`AAAA`) |
| `ipv4_dns_resolution` | bool | Force IPv4 DNS resolution (`A`) |
| `dns_server_enabled` | bool | Enable Custom DNS Server override |
| `dns_server` | string | Custom DNS server IPv4/IPv6 literal with optional `:port` (auto-enables when pushed alone) |
| `proxy_enabled` | bool | Enable Proxy PAC |
| `proxy_pac_url` | string | PAC script URL |
| `proxy_logging_enabled` | bool | Enable PAC logging |
| `bulk_actions_json` | string | Inline Bulk Actions JSON (zero file transfer) |
| `bulk_actions_auto_run` | bool | Auto-navigate to Bulk Actions and execute once on startup (or policy update) |
| `bulk_actions_keep_screen_on` | bool | Keep screen on while Bulk Actions is visible and running |
| `app_logging_enabled` | bool | Enable persistent in-app diagnostic logging (`INFO`/`WARN`/`ERROR`) |
| `app_verbose_logging_enabled` | bool | Enable `DEBUG` verbosity for diagnostics & raw payload capture |
| `presets_json` | string | Managed Presets & Environments JSON payload |
| `app_language` | choice | Default app UI language (`system`, `en`, `fr`) |

All values are **overridable defaults** — users retain full control.

> **Zero-touch Bulk Actions:** Paste a full JSON payload into `bulk_actions_json` +
> set `bulk_actions_auto_run = true`. On startup (and whenever a new policy payload is
> pushed), the app automatically opens **Bulk Actions** once per session/revision and runs
> the test sequence with a `"Running MDM-configured diagnostics"` banner — no file transfer
> or user interaction required.

📖 Full IT administrator guide: [MDM Managed Configuration Explained](docs/pages/en/mdm-managed-configuration-explained.mdx)  
🛠️ Developer reference: [Managed Configuration (MDM)](docs/pages/en/developers/managed-configuration-mdm.mdx)

---

## Stack

| Layer | Technology |
|---|---|
| Language | Kotlin |
| UI | Jetpack Compose + Material 3 |
| Architecture | MVVM (ViewModel + StateFlow) |
| Navigation | Jetpack Navigation Compose |
| Concurrency | Kotlin Coroutines (`Dispatchers.IO`) |
| NTP | Apache Commons Net 3.11.1 (`NTPUDPClient`) |
| DNS | dnsjava 3.6.2 (`SimpleResolver`) |
| JS Engine | AndroidX JavaScriptEngine 1.1.0 (`androidx.javascriptengine`) — PAC script evaluation |
| Logging & Export | Custom rolling logger (`AppLogger`, 2,000-entry cap, secret redaction, crash hook), `FileProvider`, SAF export |
| Persistence | AndroidX DataStore (history + global settings) + internal log file (`app-logs.log`) |
| Testing | JUnit 4, MockK 1.13, Coroutines Test |
| Min SDK | 26 (Android 8.0) |
| Target SDK | 37 (Android 17) |

## Project Structure

```
app/src/main/java/io/github/mobilutils/ntp_dig_ping_more/
├── MainActivity.kt              # Activity entry point, edge-to-edge host, intent forwarding, AppLogger init
├── AppNavHost.kt                # NavHost, bottom nav / responsive NavigationRail, QuickLogsBottomSheet
├── MdmStartupSynchronizer.kt    # Applies startup MDM policies (logging, presets, language)
├── MdmBulkAutoRunTracker.kt     # Tracks once-per-revision MDM Bulk Actions auto-run state
├── NetworkBadges.kt             # Shared tappable IPv4/IPv6, DNS, and Proxy TopAppBar badges
├── ToolUiComponents.kt          # Shared diagnostic screen UI helpers
├── UiText.kt                    # String resource / dynamic message wrapper for ViewModels
├── HostValidator.kt             # Shared host / IP / FQDN validation helpers
├── PortSpecParser.kt            # Shared port list & range parser (TCP/UDP)
├── SubprocessRunner.kt          # Cancellable streaming subprocess runner (ping / traceroute)
├── DnsResolutionHelper.kt       # Centralized HostResolver, literal IP bypass, A/AAAA-only DNS lookup
├── TlsSupport.kt                # Shared TLS socket, SNI, PKIX validation, and proxy tunnel helpers
├── SensitiveHeaderHelper.kt     # Redaction helpers for HTTP headers, Curl commands, and MDM JSON
├── MoreToolsScreen.kt / MoreToolsViewModel.kt # Overflow hub: Settings, App Logs, Bulk Actions, MDM viewer, tools
├── Ntp{Screen,Repository,ViewModel,HistoryStore}.kt
├── Dig{Screen,Repository,ViewModel,HistoryStore}.kt
├── Ping{Screen,Repository,ViewModel,HistoryStore}.kt
├── Traceroute{Screen,Repository,ViewModel,HistoryStore}.kt
├── PortScanner{Screen,Repository,ViewModel,HistoryStore}.kt
├── LanScanner{Screen,Repository,ViewModel,HistoryStore}.kt
├── GoogleTimeSync{Screen,Repository,ViewModel,HistoryStore}.kt
├── HttpsCert{Screen,Repository,ViewModel,HistoryStore}.kt
├── Curl{Screen,Repository,ViewModel,HistoryStore}.kt
├── BulkActions{Screen,Repository,ViewModel}.kt # Bulk Actions UI, orchestrator & state
├── Bulk*.kt                     # Decomposed config/loader/parser, command runners, CSV/file exporters, telemetry & reports (17 files)
├── ShowMDMConfigurations{Screen,ViewModel}.kt  # Active MDM Managed Configuration inspector (12 UI categories)
├── Settings{Screen,ViewModel}.kt               # Timeouts, IPv6/IPv4 DNS, Custom DNS, Proxy PAC, Diagnostics, Language
├── di/
│   └── AppContainer.kt          # Process-scoped manual DI container (repositories, stores, PacSandboxManager)
├── history/
│   └── JsonHistoryStore.kt      # Shared DataStore JSON history store (5 entries default; 10 for LAN Scanner)
├── presets/                     # Presets, Environments, Workflows, MDM managed presets, JSON codec/encryption & UI tabs/dialogs (21 files)
├── settings/
│   ├── AppLanguage.kt           # In-app language enum & LocaleListCompat helpers (system, en, fr)
│   ├── CustomDnsConfig.kt       # Custom DNS configuration & persisted test result
│   ├── HistorySettingsSync.kt   # Syncs history entries with global settings changes
│   ├── ManagedConfigRepository.kt # Reads RestrictionsManager, ManagedConfig (22 fields), live receiver
│   ├── ProxyConfig.kt           # Data class for proxy PAC configuration
│   ├── SettingsDataStore.kt     # DataStore preference keys
│   └── SettingsRepository.kt    # Reactive flows + mutations for all persisted settings
├── logging/
│   ├── LogModels.kt             # LogLevel, LogCategory, LogLevelFilter, QuickLogPeekMode, LogEntry, LoggingConfig
│   ├── AppLogger.kt             # Thread-safe singleton logger, rolling 2,000-entry file, secret redaction, crash hook
│   ├── LogExporter.kt           # Diagnostic metadata, optional same-PID logcat capture, Share/SAF export
│   ├── AppLogsViewModel.kt      # Log search, level/category filtering, export preparation, Clear + Undo
│   └── AppLogsScreen.kt         # Full App Logs viewer + QuickLogsBottomSheet (TopAppBar modal peek)
├── proxy/
│   ├── JsEngine.kt              # Interface for PAC script evaluation
│   ├── PacSandboxManager.kt     # Process-scoped owner of the single JavaScriptSandbox connection
│   ├── AndroidXJsEngine.kt      # AndroidX JavaScriptEngine FindProxyForURL evaluator, PAC utils & DNS bridges
│   ├── ProxyPacLogger.kt        # Bridges Proxy PAC diagnostics into AppLogger (LogCategory.PROXY)
│   └── ProxyResolver.kt         # Bounded 1 MB PAC fetch/file load, eval, parse, cache, proxy test
├── deviceinfo/
│   ├── DeviceInfoModels.kt      # DeviceInfo, PermissionState, DeviceInfoState
│   ├── SystemInfoRepository.kt  # System API calls: identity, network, battery, storage, MDM
│   ├── DeviceInfoViewModel.kt   # StateFlow<DeviceInfoState>, lifecycle-aware updates
│   └── DeviceInfoScreen.kt      # Compose UI: LazyColumn, Cards, permission handling
└── ui/
    ├── components/              # AccessibleRows.kt, ScrollbarModifiers.kt, ToolHistoryCard.kt
    └── theme/                   # Color.kt, Theme.kt, Type.kt
```

Notice `app/src/main/res/xml/file_paths.xml` configures the `FileProvider` (`exports/` cache subdirectory) for one-tap log sharing, and `app/src/main/res/xml/app_restrictions.xml` defines all **22** MDM restriction keys across **10** XML groups (displayed in **12** UI categories in `ShowMDMConfigurationsViewModel`).

## Requirements

- Android Studio (recent stable release supporting AGP 9.4.1) and JDK 17
- Android SDK 37 installed (build-tools 36.0.0)
- A device or emulator running Android 8.0+ (API 26+)

## Running the App

### Android Studio

1. Open Android Studio → **File → Open** → select this folder
2. Wait for Gradle sync to complete
3. Connect a device or start an emulator
4. Press **▶ Run**

### Command Line

```bash
# Build and install debug APK
./gradlew installDebug

# Launch on connected device
adb shell am start -n io.github.mobilutils.ntp_dig_ping_more/.MainActivity
```

## Testing

This project includes a unit test suite (930 unit tests across 73 test files, plus 71 instrumented tests across 17 `androidTest` files) covering business logic, ViewModels, IPv6/AAAA and Custom DNS resolution, proxy resolution, Bulk Actions, Presets, structured logging & export, MDM schema checks, data parsing, accessibility, and Compose UI flows.

```bash
# Run all unit tests
./gradlew test

# Run specific test class
./gradlew testDebugUnitTest --tests "io.github.mobilutils.ntp_dig_ping_more.ProxyResolverTest"
```

See [automated-testing-guide.md](docs/pages/en/developers/tests/automated-testing-guide.md) for details.

## Permissions

```xml
<uses-permission android:name="android.permission.INTERNET" />
<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
<uses-permission android:name="android.permission.ACCESS_WIFI_STATE" />
<uses-permission android:name="android.permission.READ_PHONE_STATE" />
```

`INTERNET`, `ACCESS_NETWORK_STATE`, and `ACCESS_WIFI_STATE` are normal permissions (auto-granted at install; `ACCESS_WIFI_STATE` provides best-effort Wi-Fi SSID on Android 8–9 without requesting Location permissions). `READ_PHONE_STATE` is an optional runtime permission requested via `ActivityResultContracts` for telephony fields (carrier name, and IMEI/ICCID/serial on Android 8–9); refusing it never blocks the Device Info screen, and affected fields display an inline note instead.

> **Note:** `android:usesCleartextTraffic="true"` is set in `AndroidManifest.xml` — intentionally, without domain restrictions — to support plain `http://` network diagnostics:
>
> 1. **Proxy PAC fetching** — corporate/WPAD PAC scripts served over internal `http://` URLs (Settings `proxy_pac_url` / Bulk Actions `url-proxypac`), plus the HTTP connectivity probe (`http://connectivitycheck.gstatic.com/generate_204`)
> 2. **Google Time Sync** — the default `http://clients2.google.com/time/1/current` endpoint and custom user/MDM-specified `http://` endpoints
> 3. **Curl** — arbitrary `http://` diagnostic requests over raw TCP sockets
>
> All other features use HTTPS or non-HTTP protocols (UDP/ICMP/TCP sockets).

## Error States

| Error | Cause |
|---|---|
| DNS Failure | Hostname could not be resolved |
| NXDOMAIN | Queried name does not exist |
| Timeout | Server did not respond within the timeout window |
| No Network | Device has no active internet connection |
| No AAAA Record | Explicit IPv6 DNS resolution found no AAAA record for the hostname (`NoAaaaRecordException`; displayed across NTP, Ping, Port Scan, Traceroute, Google Time Sync, HTTPS Cert, and Curl, and logged as `ERROR`) |
| No Device IPv6 | Device has no routable IPv6 address when IPv6 resolution is required |
| HTTP Error | Non-200 response from the Google Time endpoint |
| Parse Error | Response body missing XSSI prefix or invalid JSON |
| Untrusted Chain | TLS certificate chain failed PKIX validation |
| Cert Expired | TLS certificate validity period has lapsed |
| CONNECT Failed | Proxy rejected the HTTP CONNECT tunnel request |
| Error | Any other unexpected exception |

Acknowledgments

This project has been done with QWEN-CODE different agent where involved 
Qwen3.5:4b, gemma4:latest, gemma4:31b-mlx
qwen3.6:35b:
- qwen3.6:35b-a3b-coding-mxfp8 
- qwen3.6:35b-a3b-mlx-bf16
- qwen3-coder-next:q4_K_M 

## Contributing

Contributions are welcome! Please read our contributing guidelines before opening a PR:

- **English:** [CONTRIBUTING.md](CONTRIBUTING.md) ([GitHub Pages](https://mobilutils.github.io/ntp-dig-ping-more/en/contributing))
- **Français :** [CONTRIBUTING.fr.md](CONTRIBUTING.fr.md) ([GitHub Pages](https://mobilutils.github.io/ntp-dig-ping-more/fr/contributing))

## Releasing

1. Bump `versionCode` and `versionName` in `app/build.gradle.kts` (and update version references in docs if needed).
2. Copy [`release-notes/TEMPLATE.md`](release-notes/TEMPLATE.md) to `release-notes/<tag>.md` (for example, `release-notes/v3.89.md`) and fill it in from the commits and PRs since the previous tag:
   ```bash
   git describe --tags --abbrev=0 HEAD^
   ```
3. Open a release PR with the version bump and `release-notes/<tag>.md`, then merge it into `main`.
4. Push the tag (`v*`):
   ```bash
   git tag v3.89 && git push origin v3.89
   ```

The `Android Release Build (APK + AAB)` workflow builds and signs `release-signed.apk` and `release-signed.aab`, and publishes the GitHub Release using `release-notes/<tag>.md` when present (falling back to GitHub's auto-generated notes grouped by [`.github/release.yml`](.github/release.yml)).

## License

MIT
