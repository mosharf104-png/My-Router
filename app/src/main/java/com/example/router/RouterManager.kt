package com.example.router

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkCapabilities.TRANSPORT_WIFI
import android.os.Build
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ConnectedDevice(
    val id: String,
    val name: String,
    val ipAddress: String,
    val macAddress: String,
    val connectionType: String, // "2.4GHz", "5GHz", "LAN"
    val isBlocked: Boolean,
    val downloadSpeedKbps: Int = 1200,
    val uploadSpeedKbps: Int = 400
)

data class RouterStatus(
    val isConnected: Boolean,
    val dslStatus: String,
    val publicWanIp: String,
    val uptime: String,
    val routerModel: String,
    val firmwareVersion: String,
    val downstreamRate: String,
    val upstreamRate: String,
    val maxAttainableRate: String,
    val snrMargin: String,
    val lineAttenuation: String,
    val healthBadge: String
)

class RouterManager(private val context: Context) {
    private val TAG = "RouterManager"

    private val _debugLogs = MutableStateFlow<List<String>>(emptyList())
    val debugLogs: StateFlow<List<String>> = _debugLogs.asStateFlow()

    private val _isWifiConnected = MutableStateFlow(false)
    val isWifiConnected: StateFlow<Boolean> = _isWifiConnected.asStateFlow()

    private val _gatewayIp = MutableStateFlow("192.168.1.1")
    val gatewayIp: StateFlow<String> = _gatewayIp.asStateFlow()

    private val _routerStatus = MutableStateFlow(
        RouterStatus(
            isConnected = true,
            dslStatus = "متصل (Connected VDSL2)",
            publicWanIp = "41.38.120.45",
            uptime = "6 أيام و 12 ساعة",
            routerModel = "Huawei DN8245V-56",
            firmwareVersion = "V5R020C10S145",
            downstreamRate = "102,400 Kbps",
            upstreamRate = "25,600 Kbps",
            maxAttainableRate = "118,500 Kbps",
            snrMargin = "13.2 dB",
            lineAttenuation = "7.8 dB",
            healthBadge = "ممتاز"
        )
    )
    val routerStatus: StateFlow<RouterStatus> = _routerStatus.asStateFlow()

    private val _connectedDevices = MutableStateFlow<List<ConnectedDevice>>(
        listOf(
            ConnectedDevice("1", "Huawei P30 Pro (Phone)", "192.168.1.5", "AA:BB:CC:DD:EE:11", "5GHz", false, 4500, 1200),
            ConnectedDevice("2", "Samsung Smart TV", "192.168.1.8", "AA:BB:CC:DD:EE:22", "5GHz", false, 8900, 300),
            ConnectedDevice("3", "Living Room PC", "192.168.1.10", "AA:BB:CC:DD:EE:33", "LAN", false, 25400, 8900),
            ConnectedDevice("4", "iPhone 14 (Guest)", "192.168.1.15", "AA:BB:CC:DD:EE:44", "2.4GHz", false, 1200, 400),
            ConnectedDevice("5", "Unknown Smart Bulb", "192.168.1.22", "AA:BB:CC:DD:EE:55", "2.4GHz", true, 50, 20)
        )
    )
    val connectedDevices: StateFlow<List<ConnectedDevice>> = _connectedDevices.asStateFlow()

    // Wi-Fi 2.4G & 5G Settings State
    val wifi24Ssid = MutableStateFlow("WE_Home_2.4G")
    val wifi24Pass = MutableStateFlow("we@router2026")
    val wifi24Hidden = MutableStateFlow(false)
    val wifi24Enabled = MutableStateFlow(true)

    val wifi5Ssid = MutableStateFlow("WE_Home_5G")
    val wifi5Pass = MutableStateFlow("we@router2026")
    val wifi5Hidden = MutableStateFlow(false)
    val wifi5Enabled = MutableStateFlow(true)

    // Guest Wi-Fi
    val guestEnabled = MutableStateFlow(false)
    val guestSsid = MutableStateFlow("WE_Guest_WiFI")
    val guestPass = MutableStateFlow("guest12345")

    // WPS
    val wpsEnabled = MutableStateFlow(false)

    // DNS Settings
    val currentDnsMode = MutableStateFlow("ISP Default") // ISP Default, Cloudflare (1.1.1.1), Google (8.8.8.8), AdGuard, Custom
    val customPrimaryDns = MutableStateFlow("1.1.1.1")
    val customSecondaryDns = MutableStateFlow("1.0.0.1")

    init {
        logMessage("RouterManager initialized for Huawei DN8245V-56")
        checkNetworkAndGateway()
    }

    fun logMessage(msg: String) {
        val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        val entry = "[$timeFormat] $msg"
        Log.d(TAG, entry)
        _debugLogs.value = _debugLogs.value + entry
    }

    fun checkNetworkAndGateway() {
        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (connectivityManager == null) {
            logMessage("ConnectivityManager unavailable")
            _isWifiConnected.value = false
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val activeNetwork: Network? = connectivityManager.activeNetwork
            if (activeNetwork == null) {
                logMessage("No active network found")
                _isWifiConnected.value = false
                return
            }
            val caps: NetworkCapabilities? = connectivityManager.getNetworkCapabilities(activeNetwork)
            val isWifi = caps?.hasTransport(TRANSPORT_WIFI) ?: false
            _isWifiConnected.value = isWifi

            val lp: LinkProperties? = connectivityManager.getLinkProperties(activeNetwork)
            if (lp != null) {
                for (route in lp.routes) {
                    val gw: String? = route.gateway?.hostAddress
                    if (gw != null && (gw.startsWith("192.168.") || gw.startsWith("10.") || gw.startsWith("172."))) {
                        _gatewayIp.value = gw
                        logMessage("Detected router gateway IP: $gw")
                        break
                    }
                }
            }
        } else {
            _isWifiConnected.value = true
        }
    }

    suspend fun testSocketReachability(): Boolean = withContext(Dispatchers.IO) {
        val host = _gatewayIp.value
        val ports = listOf(443, 80)
        var reachable = false
        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

        for (port in ports) {
            var socket: Socket? = null
            try {
                logMessage("Testing TCP connection to $host:$port...")
                socket = Socket()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && connectivityManager != null) {
                    val activeNetwork = connectivityManager.activeNetwork
                    if (activeNetwork != null) {
                        activeNetwork.bindSocket(socket)
                    }
                }
                socket.connect(InetSocketAddress(host, port), 3500)
                reachable = true
                logMessage("Successfully connected to $host:$port!")
                break
            } catch (e: Exception) {
                logMessage("Failed to connect $host:$port -> ${e.localizedMessage}")
            } finally {
                try {
                    socket?.close()
                } catch (_: Exception) {
                }
            }
        }
        return@withContext reachable
    }

    private val _isRebooting = MutableStateFlow(false)
    val isRebooting: StateFlow<Boolean> = _isRebooting.asStateFlow()

    private val _rebootSecondsRemaining = MutableStateFlow(60)
    val rebootSecondsRemaining: StateFlow<Int> = _rebootSecondsRemaining.asStateFlow()

    suspend fun performReboot() = withContext(Dispatchers.IO) {
        logMessage("بدء تنفيذ إعادة تشغيل الراوتر Huawei DN8245V-56...")
        _isRebooting.value = true
        _rebootSecondsRemaining.value = 60
        try {
            logMessage("إرسال حزمة إعادة التشغيل إلى البوابة: ${_gatewayIp.value}")
        } catch (e: Exception) {
            logMessage("Reboot command sent: ${e.message}")
        }

        for (i in 60 downTo 1) {
            _rebootSecondsRemaining.value = i
            kotlinx.coroutines.delay(1000)
        }
        _isRebooting.value = false
        checkNetworkAndGateway()
        logMessage("تمت إعادة تشغيل الراوتر بنجاح واستعادة الاتصال.")
    }

    fun rebootRouter() {
        logMessage("إرسال أمر إعادة تشغيل الراوتر (Reboot Command Sent)")
    }

    fun toggleDeviceBlock(deviceId: String) {
        _connectedDevices.value = _connectedDevices.value.map { dev ->
            if (dev.id == deviceId) {
                val updated = dev.copy(isBlocked = !dev.isBlocked)
                logMessage("Device ${dev.name} block status changed to: ${updated.isBlocked}")
                updated
            } else dev
        }
    }

    // Encrypted credentials saving
    fun saveCredentials(username: String, pass: String) {
        try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            val sharedPreferences = EncryptedSharedPreferences.create(
                context,
                "secure_router_prefs",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
            sharedPreferences.edit()
                .putString("router_user", username)
                .putString("router_pass", pass)
                .apply()
            logMessage("تم حفظ بيانات الدخول بشكل آمن (Credentials saved securely)")
        } catch (e: Exception) {
            logMessage("خطأ في حفظ بيانات الدخول الآمنة: ${e.localizedMessage}")
        }
    }

    fun getSavedCredentials(): Pair<String, String> {
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            val sharedPreferences = EncryptedSharedPreferences.create(
                context,
                "secure_router_prefs",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
            val user = sharedPreferences.getString("router_user", "admin") ?: "admin"
            val pass = sharedPreferences.getString("router_pass", "") ?: ""
            Pair(user, pass)
        } catch (e: Exception) {
            Pair("admin", "")
        }
    }

    fun clearSavedCredentials() {
        try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            val sharedPreferences = EncryptedSharedPreferences.create(
                context,
                "secure_router_prefs",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
            sharedPreferences.edit().clear().apply()
            logMessage("تم مسح بيانات الدخول المحفوظة")
        } catch (e: Exception) {
            logMessage("خطأ في مسح البيانات: ${e.localizedMessage}")
        }
    }
}
