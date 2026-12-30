package io.github.mobilutils.ntp_dig_ping_more.deviceinfo

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.RestrictionsManager
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresPermission
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.deviceinfo.DeviceInfo
import java.io.File
import java.io.FileInputStream
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Repository that encapsulates all Android system API calls for device information.
 * Handles exceptions, normalizes data, and provides fallbacks for restricted APIs.
 */
class SystemInfoRepository(
    private val context: Context,
) {

    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val wifiManager =
        context.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val telephonyManager =
        context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
    private val powerManager =
        context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val activityManager =
        context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val devicePolicyManager =
        context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    private val batteryManager =
        context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    private val restrictionsManager =
        context.getSystemService(Context.RESTRICTIONS_SERVICE) as RestrictionsManager

    /**
     * Returns whether [Manifest.permission.READ_PHONE_STATE] is currently granted.
     */
    fun hasPhoneStatePermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE,
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun isDeviceOrProfileOwner(): Boolean {
        return try {
            devicePolicyManager.isDeviceOwnerApp(context.packageName) ||
                devicePolicyManager.isProfileOwnerApp(context.packageName)
        } catch (_: Exception) {
            false
        }
    }

    private fun phonePermissionDeniedComment(): String =
        context.getString(R.string.device_info_phone_permission_denied)

    private fun restrictedAndroid10Comment(): String =
        context.getString(R.string.device_info_restricted_android_10)

    /**
     * Gathers all device information in one call.
     * This should be called from a background thread (IO dispatcher).
     */
    fun getDeviceInfo(): DeviceInfo {
        val imeiList = getImeiList()
        return DeviceInfo(
            // Required data points
            deviceName = getDeviceName(),
            imeiList = imeiList,
            imeiFallback = getImeiFallback(imeiList),
            serialNumber = getSerialNumber(),
            iccid = getIccid(),
            deviceTime = getCurrentDeviceTime(),
            ipv4Address = getIpv4Address(),
            ipv6Address = getIpv6Address(),
            subnetMask = getSubnetMask(),
            defaultGateway = getDefaultGateway(),
            ntpServer = getNtpServer(),
            dnsServers = getDnsServers(),
            carrierName = getCarrierName(),
            wifiSSID = getWifiSSID(),
            timeSinceReboot = getTimeSinceReboot(),
            timeSinceScreenOff = getTimeSinceScreenOff(),
            mdmStatus = getMdmStatus(),
            isAppManaged = restrictionsManager.applicationRestrictions.size() > 0
                    || isDeviceOrProfileOwner(),

            // Additional suggested fields
            androidVersion = getAndroidVersion(),
            apiLevel = getApiLevel(),
            batteryLevel = getBatteryLevel(),
            isCharging = isCharging(),
            batteryHealth = getBatteryHealth(),
            totalRam = getTotalRam(),
            availableRam = getAvailableRam(),
            usedRam = getUsedRam(),
            totalStorage = getTotalStorage(),
            availableStorage = getAvailableStorage(),
            usedStorage = getUsedStorage(),
            cpuAbi = getCpuAbi(),
            activeNetworkType = getActiveNetworkType(),
        )
    }

    // ─────────────────────────────────────────────────────────────────────
    // Required data points
    // ─────────────────────────────────────────────────────────────────────

    /**
     * Returns the device manufacturer model.
     * Android does not expose a user-defined device name without special permissions,
     * so we use manufacturer + model.
     */
    fun getDeviceName(): String {
        return try {
            "${Build.MANUFACTURER} ${Build.MODEL}"
        } catch (e: Exception) {
            VALUE_UNKNOWN_DEVICE
        }
    }

    /**
     * Gets the device IMEI (International Mobile Equipment Identity).
     *
     * Android 10+ (API 29+) behavior:
     *   - Requires READ_PHONE_STATE permission.
     *   - On many devices, normal apps can read IMEI even without device owner status.
     *   - Returns null only if the call throws an exception or no cellular radio.
     *
     * Android 9 and below:
     *   - Requires READ_PHONE_STATE permission.
     *   - Returns the IMEI for GSM devices, MEID for CDMA devices.
     *
     * On devices without cellular radios (e.g., Wi-Fi-only tablets), returns null.
     */
    @SuppressLint("MissingPermission", "HardwareIds")
    fun getImei(): String? {
        return try {
            // Try to get IMEI using getDeviceId() - works on single-SIM devices
            @Suppress("DEPRECATION")
            telephonyManager.getDeviceId()
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Gets the device IMEIs for all SIM slots.
     *
     * Requires READ_PHONE_STATE permission on Android 8-9 and Device/Profile Owner
     * (or READ_PRIVILEGED_PHONE_STATE) on Android 10+.
     * Returns an empty list if permission is denied or IMEI access is restricted.
     */
    @SuppressLint("MissingPermission", "HardwareIds")
    fun getImeiList(): List<String> {
        if (!hasPhoneStatePermission()) return emptyList()
        return try {
            // Use SubscriptionManager to get all active SIM subscriptions
            val subscriptionManager =
                context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
                    ?: @Suppress("DEPRECATION") SubscriptionManager.from(context)
            val subscriptionInfoList = subscriptionManager?.activeSubscriptionInfoList

            if (subscriptionInfoList.isNullOrEmpty()) {
                // No active subscriptions - no SIMs or access restricted
                emptyList()
            } else {
                resolveImeisForSubscriptions(
                    subscriptionInfoList = subscriptionInfoList,
                    sdkInt = Build.VERSION.SDK_INT,
                    telephonyManager = telephonyManager,
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * Returns the inline fallback comment when [imeiList] is empty, distinguishing
     * Android 10+ OS restrictions for standard apps from denied READ_PHONE_STATE.
     */
    fun getImeiFallback(imeiList: List<String> = emptyList()): String? {
        if (imeiList.isNotEmpty()) return null
        val isAndroid10Plus = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val isOwner = isDeviceOrProfileOwner()
        return when {
            isAndroid10Plus && !isOwner -> restrictedAndroid10Comment()
            !hasPhoneStatePermission() -> phonePermissionDeniedComment()
            else -> null
        }
    }

    /**
     * Gets the device hardware serial number.
     *
     * Android 10+ (API 29+) restriction:
     *   - Build.getSerial() requires READ_PHONE_STATE permission AND
     *     the app to be a device/profile owner, or have special privileges.
     *   - Standard third-party apps receive a localized Android 10+ restriction note.
     *
     * Android 8.0-9 (API 26-28):
     *   - Build.getSerial() requires READ_PHONE_STATE; returns a localized permission-denied
     *     note when the permission is refused.
     */
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun getSerialNumber(): String? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                if (!isDeviceOrProfileOwner()) {
                    restrictedAndroid10Comment()
                } else if (!hasPhoneStatePermission()) {
                    phonePermissionDeniedComment()
                } else {
                    Build.getSerial().takeIf { it.isNotBlank() && it != "unknown" }
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (!hasPhoneStatePermission()) {
                    phonePermissionDeniedComment()
                } else {
                    Build.getSerial().takeIf { it.isNotBlank() && it != "unknown" }
                }
            } else {
                @Suppress("DEPRECATION")
                Build.SERIAL.takeIf { it.isNotBlank() && it != "unknown" }
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Gets the ICCID (Integrated Circuit Card Identifier) of the SIM card.
     * This is the unique serial number printed on the SIM card itself.
     *
     * Android 10+ (API 29+) restriction:
     *   - Requires READ_PHONE_STATE permission AND the app to be a device/profile owner,
     *     or have READ_PRIVILEGED_PHONE_STATE (system apps only).
     *
     * Android 8.0-9 (API 26-28):
     *   - Requires READ_PHONE_STATE permission; returns a localized permission-denied
     *     note when the permission is refused.
     */
    @SuppressLint("MissingPermission", "HardwareIds")
    fun getIccid(): String? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                if (!isDeviceOrProfileOwner()) {
                    restrictedAndroid10Comment()
                } else if (!hasPhoneStatePermission()) {
                    phonePermissionDeniedComment()
                } else {
                    @Suppress("DEPRECATION")
                    telephonyManager.simSerialNumber?.takeIf { it.isNotBlank() }
                }
            } else {
                if (!hasPhoneStatePermission()) {
                    phonePermissionDeniedComment()
                } else {
                    @Suppress("DEPRECATION")
                    telephonyManager.simSerialNumber?.takeIf { it.isNotBlank() }
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Returns the current device time, formatted in the user's locale.
     */
    fun getCurrentDeviceTime(): String {
        return try {
            val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
            formatter.format(Date())
        } catch (e: Exception) {
            VALUE_UNKNOWN
        }
    }

    /**
     * Gets the current active network's IPv4 address.
     * Uses LinkProperties from ConnectivityManager (modern approach).
     * Requires ACCESS_NETWORK_STATE permission.
     */
    @SuppressLint("MissingPermission") // Falls back gracefully on denial
    fun getIpv4Address(): String? {
        return try {
            val network = connectivityManager.activeNetwork
            val linkProps = connectivityManager.getLinkProperties(network)
            linkProps?.linkAddresses
                ?.map { it.address }
                ?.filterIsInstance<Inet4Address>()
                ?.firstOrNull()
                ?.hostAddress
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Gets the current active network's IPv6 address.
     * Uses LinkProperties from ConnectivityManager.
     */
    @SuppressLint("MissingPermission")
    fun getIpv6Address(): String? {
        return try {
            val network = connectivityManager.activeNetwork
            val linkProps = connectivityManager.getLinkProperties(network)
            linkProps?.linkAddresses
                ?.map { it.address }
                ?.filterIsInstance<Inet6Address>()
                ?.firstOrNull { !it.isSiteLocalAddress } // Prefer global IPv6
                ?.hostAddress
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Gets the subnet mask from the active network's link properties.
     * Calculated from the prefix length of the first IPv4 link address.
     */
    @SuppressLint("MissingPermission")
    fun getSubnetMask(): String? {
        return try {
            val network = connectivityManager.activeNetwork
            val linkProps = connectivityManager.getLinkProperties(network)
            val ipv4LinkAddress = linkProps?.linkAddresses
                ?.map { it.address to it.prefixLength }
                ?.firstOrNull { it.first is Inet4Address }
            if (ipv4LinkAddress != null) {
                val prefixLength = ipv4LinkAddress.second
                // Convert prefix length to subnet mask string (e.g., 24 -> 255.255.255.0)
                val mask = (0xFFFFFFFF shl (32 - prefixLength)).toLong() and 0xFFFFFFFFL
                val octets = listOf(
                    (mask shr 24) and 0xFF,
                    (mask shr 16) and 0xFF,
                    (mask shr 8) and 0xFF,
                    mask and 0xFF,
                )
                octets.joinToString(".")
            } else {
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Gets the default gateway/router IP from link properties.
     * Uses LinkProperties.routes to find the default route (0.0.0.0/0).
     * Falls back to reading /proc/net/route if ConnectivityManager doesn't provide it.
     */
    @SuppressLint("MissingPermission")
    fun getDefaultGateway(): String? {
        return try {
            val network = connectivityManager.activeNetwork
            val linkProps = connectivityManager.getLinkProperties(network)
            // On Android 10+, routes may not be accessible without special permissions.
            // Try to get the gateway from linkAddresses as a fallback.
            var gateway: String? = null
            
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // Android 12+: use explicit default route marker
                linkProps?.routes
                    ?.firstOrNull { it.isDefaultRoute }
                    ?.gateway
                    ?.hostAddress
            } else {
                // Fallback: first route's gateway (usually the default)
                linkProps?.routes
                    ?.firstOrNull()
                    ?.gateway
                    ?.hostAddress
            }
            
            // If ConnectivityManager didn't provide a gateway, try /proc/net/route
            if (gateway == null) {
                gateway = getGatewayFromProcNetRoute()
            }
            
            gateway
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Fallback method: reads gateway from /proc/net/route.
     * This is a low-level Linux interface that's always accessible.
     * /proc/net/route uses hex-encoded little-endian IPs.
     * Returns the default gateway IP if found, null otherwise.
     */
    private fun getGatewayFromProcNetRoute(): String? {
        return try {
            val procFile = File("/proc/net/route")
            if (!procFile.exists() || !procFile.canRead()) return null

            procFile.useLines { lines ->
                lines.drop(1).firstNotNullOfOrNull { line ->
                    val trimmed = line.trim()
                    if (trimmed.isNotBlank()) {
                        val parts = trimmed.split(Regex("\\s+"))
                        if (parts.size >= 9) {
                            val destHex = parts[1]
                            val gatewayHex = parts[2]
                            if ((destHex == "00000000" || destHex == "0000000000000000") &&
                                (gatewayHex != "00000000" && gatewayHex != "0000000000000000")
                            ) {
                                hexToIpv4(gatewayHex)
                            } else null
                        } else null
                    } else null
                }
            }
        } catch (_: SecurityException) {
            // Blocked by Android SELinux sandbox on modern API levels
            null
        } catch (_: java.io.FileNotFoundException) {
            null
        } catch (_: java.io.IOException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Converts a hex string from /proc/net/route to a dotted-decimal IPv4 address.
     * The hex value is stored in little-endian byte order.
     * E.g., "4a0002ac" -> bytes [0xac, 0x02, 0x00, 0x4a] -> "172.2.0.74"
     */
    private fun hexToIpv4(hex: String): String? {
        return try {
            // Handle both 32-bit (8 chars) and 64-bit (16 chars) hex values
            // For 64-bit values, the IPv4 address is in the lower 32 bits (first 8 chars in little-endian)
            val cleanHex = if (hex.length > 8) hex.take(8) else hex
            val bytes = cleanHex.chunked(2).map { it.toInt(16).toByte() }
            // Reverse byte order (little-endian to network byte order)
            bytes.reversed().joinToString(".") { (it.toInt() and 0xFF).toString() }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Reads the NTP server from system settings.
     * Note: Settings.Global.NTP_SERVER is not a public constant on all Android versions.
     * We use the literal key "ntp_server" which is used by AOSP.
     */
    fun getNtpServer(): String? {
        return try {
            // NTP_SERVER is not a public API constant on all Android versions
            // Using the known key "ntp_server" from AOSP Settings.Global
            val ntp = Settings.Global.getString(
                context.contentResolver,
                "ntp_server"
            )
            if (ntp.isNullOrBlank()) null else ntp
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Gets DNS servers from the active network's LinkProperties.
     * This is the most reliable way on modern Android.
     */
    @SuppressLint("MissingPermission")
    fun getDnsServers(): List<String> {
        return try {
            val network = connectivityManager.activeNetwork
            val linkProps = connectivityManager.getLinkProperties(network)
            linkProps?.dnsServers?.map { it.hostAddress ?: it.hostName } ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * Checks if Android Private DNS (DNS-over-TLS) is active on the network.
     * Private DNS was introduced in Android 9 (API 28); returns false on API 26–27.
     */
    @SuppressLint("MissingPermission")
    fun isPrivateDnsActive(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        return try {
            val network = connectivityManager.activeNetwork
            val linkProps = connectivityManager.getLinkProperties(network)
            isPrivateDnsActiveForApi(
                sdkInt = Build.VERSION.SDK_INT,
                getPrivateDnsServerName = { linkProps?.privateDnsServerName },
                getIsPrivateDnsActive = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        linkProps?.isPrivateDnsActive == true
                    } else {
                        false
                    }
                },
            )
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Gets the mobile carrier/operator name.
     * Requires READ_PHONE_STATE permission; returns a localized permission-denied
     * note when refused, or null if no SIM / operator is unavailable.
     */
    @SuppressLint("MissingPermission")
    fun getCarrierName(): String? {
        if (!hasPhoneStatePermission()) {
            return phonePermissionDeniedComment()
        }
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                telephonyManager.simOperatorName.takeIf { it.isNotBlank() }
                    ?: telephonyManager.networkOperatorName.takeIf { it.isNotBlank() }
            } else {
                telephonyManager.networkOperatorName.takeIf { it.isNotBlank() }
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Gets the connected Wi-Fi SSID on a best-effort basis using ACCESS_WIFI_STATE.
     * No location/GPS permissions are requested by this app:
     *   - On Android 8.0-9 (API 26-28), returns the SSID when connected to Wi-Fi.
     *   - On Android 10+ (API 29+), Android restricts SSID access without location
     *     permissions, so a localized restriction note is returned.
     *
     * Note: WifiManager.connectionInfo is deprecated on Android 14+ but there is
     * no direct replacement for third-party apps. We suppress the deprecation warning.
     */
    @SuppressLint("MissingPermission", "HardwareIds")
    @Suppress("DEPRECATION")
    fun getWifiSSID(): String? {
        return try {
            val wifiInfo: WifiInfo? = wifiManager.connectionInfo
            val ssid = wifiInfo?.ssid
            if (ssid == null || ssid == "<unknown ssid>" || ssid == "0x") {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    restrictedAndroid10Comment()
                } else {
                    null
                }
            } else {
                // SSID comes wrapped in quotes; strip them
                ssid.trim('"')
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Calculates time since last system reboot using elapsedRealtime.
     * SystemClock.elapsedRealtime() returns milliseconds since boot (including sleep).
     */
    fun getTimeSinceReboot(): String {
        return try {
            val elapsedMillis = SystemClock.elapsedRealtime()
            formatDuration(elapsedMillis)
        } catch (e: Exception) {
            VALUE_UNKNOWN
        }
    }

    /**
     * Time since last screen-off event.
     * Android does NOT expose a public API for this without persistent background services
     * or registering a BroadcastReceiver with a manifest-registered receiver (which has
     * limitations on Android 10+). We return a clear fallback.
     */
    fun getTimeSinceScreenOff(): String? {
        // PowerManager.isInteractive() tells us current state, but NOT when it changed.
        // There is no public API to get "time since last screen-off" without a persistent
        // service tracking SCREEN_ON/SCREEN_OFF broadcasts.
        // Per spec: show "Not exposed by OS" if not reliably gatherable.
        return TIME_SINCE_SCREEN_OFF_NOT_EXPOSED
    }

    /**
     * Gets MDM / Device Policy status using DevicePolicyManager.
     * Checks for Device Owner, Profile Owner, Managed Profile, or None.
     *
     * Note: DevicePolicyManager does not expose APIs to query if *another* app is
     * the device owner without being a device admin ourselves. We can only check
     * if this app holds those roles or if device admin is active.
     */
    fun getMdmStatus(): String {
        return try {
            val hasRestrictions = restrictionsManager.applicationRestrictions.size() > 0
            val isDeviceOwner  = devicePolicyManager.isDeviceOwnerApp(context.packageName)
            val isProfileOwner = devicePolicyManager.isProfileOwnerApp(context.packageName)
            when {
                isDeviceOwner   -> MDM_DEVICE_OWNER
                isProfileOwner  -> MDM_PROFILE_OWNER
                hasRestrictions -> MDM_MANAGED_RESTRICTIONS
                else            -> MDM_NOT_MANAGED
            }
        } catch (e: Exception) {
            MDM_NOT_MANAGED
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // Additional suggested fields
    // ─────────────────────────────────────────────────────────────────────

    fun getAndroidVersion(): String {
        return Build.VERSION.RELEASE
    }

    fun getApiLevel(): Int {
        return Build.VERSION.SDK_INT
    }

    /**
     * Battery level as a percentage (0-100).
     */
    fun getBatteryLevel(): Int? {
        return try {
            val batteryStatus: Intent? = IntentFilter(Intent.ACTION_BATTERY_CHANGED).let { filter ->
                // ACTION_BATTERY_CHANGED is a sticky broadcast; registerReceiver(null) retrieves it
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.registerReceiver(null, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    context.registerReceiver(null, filter)
                }
            }
            batteryStatus?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)?.let { level ->
                val scale = batteryStatus.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                if (level >= 0 && scale > 0) {
                    ((level / scale.toFloat()) * 100).roundToInt()
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Whether the device is currently charging (AC, USB, or Wireless).
     */
    fun isCharging(): Boolean? {
        return try {
            val batteryStatus: Intent? = IntentFilter(Intent.ACTION_BATTERY_CHANGED).let { filter ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.registerReceiver(null, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    context.registerReceiver(null, filter)
                }
            }
            batteryStatus?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)?.let { status ->
                status == BatteryManager.BATTERY_STATUS_CHARGING ||
                        status == BatteryManager.BATTERY_STATUS_FULL
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Battery health status (e.g., Good, Overheat, Dead, Over Voltage).
     */
    fun getBatteryHealth(): String? {
        return try {
            val batteryStatus: Intent? = IntentFilter(Intent.ACTION_BATTERY_CHANGED).let { filter ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.registerReceiver(null, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    context.registerReceiver(null, filter)
                }
            }
            batteryStatus?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)?.let { health ->
                when (health) {
                    BatteryManager.BATTERY_HEALTH_GOOD -> BATTERY_HEALTH_GOOD
                    BatteryManager.BATTERY_HEALTH_OVERHEAT -> BATTERY_HEALTH_OVERHEAT
                    BatteryManager.BATTERY_HEALTH_DEAD -> BATTERY_HEALTH_DEAD
                    BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> BATTERY_HEALTH_OVER_VOLTAGE
                    BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> BATTERY_HEALTH_UNSPECIFIED_FAILURE
                    BatteryManager.BATTERY_HEALTH_COLD -> BATTERY_HEALTH_COLD
                    else -> VALUE_UNKNOWN
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Total RAM in human-readable format (e.g., "4.0 GB").
     */
    fun getTotalRam(): String? {
        return try {
            val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            activityManager.getMemoryInfo(memInfo)
            // totalMem is in bytes
            formatBytes(memInfo.totalMem)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Available RAM in human-readable format.
     */
    fun getAvailableRam(): String? {
        return try {
            val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            activityManager.getMemoryInfo(memInfo)
            formatBytes(memInfo.availMem)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Used RAM in human-readable format.
     */
    fun getUsedRam(): String? {
        return try {
            val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            activityManager.getMemoryInfo(memInfo)
            // used = total - available
            val usedBytes = memInfo.totalMem - memInfo.availMem
            formatBytes(usedBytes)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Total internal storage capacity.
     * Reads from /data partition (user-accessible storage).
     */
    fun getTotalStorage(): String? {
        return try {
            val dataDir = Environment.getDataDirectory()
            val stat = android.os.StatFs(dataDir.path)
            val totalBytes = stat.totalBytes
            formatBytes(totalBytes)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Available internal storage.
     */
    fun getAvailableStorage(): String? {
        return try {
            val dataDir = Environment.getDataDirectory()
            val stat = android.os.StatFs(dataDir.path)
            val availableBytes = stat.availableBytes
            formatBytes(availableBytes)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Used internal storage.
     */
    fun getUsedStorage(): String? {
        return try {
            val dataDir = Environment.getDataDirectory()
            val stat = android.os.StatFs(dataDir.path)
            // used = total - available
            val usedBytes = stat.totalBytes - stat.availableBytes
            formatBytes(usedBytes)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Supported CPU architectures (ABIs), ordered by preference.
     */
    fun getCpuAbi(): List<String> {
        return try {
            Build.SUPPORTED_ABIS.toList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * Gets the active network type: Wi-Fi, Cellular, Ethernet, VPN, or None.
     * Uses NetworkCapabilities (modern approach, not deprecated).
     */
    @SuppressLint("MissingPermission")
    fun getActiveNetworkType(): String? {
        return try {
            val network = connectivityManager.activeNetwork
            val caps = connectivityManager.getNetworkCapabilities(network)
            when {
                caps == null -> NETWORK_NONE
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NETWORK_WIFI
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NETWORK_CELLULAR
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NETWORK_ETHERNET
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> NETWORK_VPN
                caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> NETWORK_BLUETOOTH
                caps.hasTransport(NetworkCapabilities.TRANSPORT_LOWPAN) -> NETWORK_LOWPAN
                else -> VALUE_UNKNOWN
            }
        } catch (e: Exception) {
            null
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // Helper functions
    // ─────────────────────────────────────────────────────────────────────

    /**
     * Formats milliseconds into a human-readable duration string.
     * E.g., "2d 5h 30m 15s"
     */
    private fun formatDuration(millis: Long): String {
        val seconds = millis / 1000
        val days = seconds / 86400
        val hours = (seconds % 86400) / 3600
        val minutes = (seconds % 3600) / 60
        val secs = seconds % 60

        return buildString {
            if (days > 0) append("${days}d ")
            if (hours > 0) append("${hours}h ")
            if (minutes > 0) append("${minutes}m ")
            append("${secs}s")
        }.trim()
    }

    /**
     * Formats bytes into human-readable storage size.
     * E.g., "128.0 GB", "4.0 MB"
     */
    private fun formatBytes(bytes: Long): String {
        if (bytes < 0) return VALUE_UNKNOWN
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unitIndex = 0
        while (value >= 1024 && unitIndex < units.size - 1) {
            value /= 1024
            unitIndex++
        }
        return String.format(Locale.US, "%.1f %s", value, units[unitIndex])
    }

    companion object {
        internal const val VALUE_UNKNOWN = "Unknown"
        internal const val VALUE_UNKNOWN_DEVICE = "Unknown Device"
        internal const val TIME_SINCE_SCREEN_OFF_NOT_EXPOSED = "Not exposed by OS"

        internal const val MDM_DEVICE_OWNER = "Device Owner (this app)"
        internal const val MDM_PROFILE_OWNER = "Profile Owner (this app)"
        internal const val MDM_MANAGED_RESTRICTIONS = "Managed (restrictions active)"
        internal const val MDM_NOT_MANAGED = "Not managed"

        internal const val BATTERY_HEALTH_GOOD = "Good"
        internal const val BATTERY_HEALTH_OVERHEAT = "Overheat"
        internal const val BATTERY_HEALTH_DEAD = "Dead"
        internal const val BATTERY_HEALTH_OVER_VOLTAGE = "Over Voltage"
        internal const val BATTERY_HEALTH_UNSPECIFIED_FAILURE = "Unspecified Failure"
        internal const val BATTERY_HEALTH_COLD = "Cold"

        internal const val NETWORK_NONE = "None"
        internal const val NETWORK_WIFI = "Wi-Fi"
        internal const val NETWORK_CELLULAR = "Cellular"
        internal const val NETWORK_ETHERNET = "Ethernet"
        internal const val NETWORK_VPN = "VPN"
        internal const val NETWORK_BLUETOOTH = "Bluetooth"
        internal const val NETWORK_LOWPAN = "LoWPAN"

        /** Maps canonical fallback strings to localized string resources for UI display. */
        @StringRes
        internal fun unknownFallbackLabelRes(raw: String): Int? = when (raw) {
            VALUE_UNKNOWN -> R.string.device_info_value_unknown
            VALUE_UNKNOWN_DEVICE -> R.string.device_info_value_unknown_device
            else -> null
        }

        /** Maps canonical screen-off fallback strings to localized string resources for UI display. */
        @StringRes
        internal fun timeSinceScreenOffLabelRes(raw: String): Int? = when (raw) {
            TIME_SINCE_SCREEN_OFF_NOT_EXPOSED -> R.string.device_info_not_exposed_by_os
            else -> null
        }

        /** Maps canonical battery health strings to localized string resources for UI display. */
        @StringRes
        internal fun batteryHealthLabelRes(raw: String): Int? = when (raw) {
            BATTERY_HEALTH_GOOD -> R.string.device_info_battery_health_good
            BATTERY_HEALTH_OVERHEAT -> R.string.device_info_battery_health_overheat
            BATTERY_HEALTH_DEAD -> R.string.device_info_battery_health_dead
            BATTERY_HEALTH_OVER_VOLTAGE -> R.string.device_info_battery_health_over_voltage
            BATTERY_HEALTH_UNSPECIFIED_FAILURE -> R.string.device_info_battery_health_unspecified_failure
            BATTERY_HEALTH_COLD -> R.string.device_info_battery_health_cold
            VALUE_UNKNOWN -> R.string.device_info_battery_health_unknown
            else -> null
        }

        /** Maps canonical MDM status strings to localized string resources for UI display. */
        @StringRes
        internal fun mdmStatusLabelRes(raw: String): Int? = when (raw) {
            MDM_DEVICE_OWNER -> R.string.device_info_mdm_device_owner
            MDM_PROFILE_OWNER -> R.string.device_info_mdm_profile_owner
            MDM_MANAGED_RESTRICTIONS -> R.string.device_info_mdm_managed_default
            MDM_NOT_MANAGED -> R.string.device_info_mdm_not_managed
            else -> null
        }

        /** Maps canonical active network type strings to localized string resources for UI display. */
        @StringRes
        internal fun activeNetworkTypeLabelRes(raw: String): Int? = when (raw) {
            NETWORK_NONE -> R.string.device_info_network_none
            NETWORK_CELLULAR -> R.string.device_info_network_cellular
            VALUE_UNKNOWN -> R.string.device_info_value_unknown
            else -> null
        }

        /** Returns whether [raw] represents the "Not exposed by OS" screen-off comment. */
        internal fun isNotExposedByOsValue(
            raw: String?,
            localizedNotExposed: String,
        ): Boolean = raw == TIME_SINCE_SCREEN_OFF_NOT_EXPOSED ||
            (localizedNotExposed.isNotEmpty() && raw == localizedNotExposed)

        /**
         * Evaluates Private DNS status for the given Android API level without
         * invoking API 28+ or API 29+ accessors on older releases.
         */
        internal fun isPrivateDnsActiveForApi(
            sdkInt: Int,
            getPrivateDnsServerName: () -> String?,
            getIsPrivateDnsActive: () -> Boolean,
        ): Boolean {
            if (sdkInt < Build.VERSION_CODES.P) return false
            return getPrivateDnsServerName() != null ||
                (sdkInt >= Build.VERSION_CODES.Q && getIsPrivateDnsActive())
        }

        /**
         * Resolves IMEIs for active subscriptions using each subscription's hardware
         * [SubscriptionInfo.getSimSlotIndex] rather than its list position.
         */
        @SuppressLint("MissingPermission", "HardwareIds")
        internal fun resolveImeisForSubscriptions(
            subscriptionInfoList: List<SubscriptionInfo>,
            sdkInt: Int,
            telephonyManager: TelephonyManager,
        ): List<String> {
            return subscriptionInfoList.mapNotNull { subInfo ->
                try {
                    if (sdkInt >= Build.VERSION_CODES.O) {
                        val slotIndex = subInfo.simSlotIndex
                        if (slotIndex >= 0) telephonyManager.getImei(slotIndex) else null
                    } else {
                        @Suppress("DEPRECATION")
                        telephonyManager.getDeviceId()
                    }
                } catch (_: Exception) {
                    // IMEI access failed for this slot (permission denied, no SIM, etc.)
                    null
                }
            }
        }
    }
}
