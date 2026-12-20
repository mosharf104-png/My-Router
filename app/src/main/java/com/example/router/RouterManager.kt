package com.example.router

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkCapabilities.TRANSPORT_CELLULAR
import android.net.NetworkCapabilities.TRANSPORT_WIFI
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Central engine managing real Wi-Fi network telemetry, LAN reachability probes,
 * encrypted credential storage, authentication state, and live data extracted from
 * the Huawei DN8245V-56 (WE Egypt) web interface.
 *
 * Contains NO mock router status, NO fake devices, and NO simulated mutations.
 */
class RouterManager(private val context: Context) {

    private val tag = "RouterManager"
    private val maxLogEntries = 200

    private val connectivityManager: ConnectivityManager? =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _debugLogs = MutableStateFlow<List<String>>(emptyList())
    val debugLogs: StateFlow<List<String>> = _debugLogs.asStateFlow()

    private val _networkSnapshot = MutableStateFlow(LocalNetworkSnapshot())
    val networkSnapshot: StateFlow<LocalNetworkSnapshot> = _networkSnapshot.asStateFlow()

    private val _gatewayIp = MutableStateFlow("192.168.1.1")
    val gatewayIp: StateFlow<String> = _gatewayIp.asStateFlow()

    private val _probeResult = MutableStateFlow<GatewayProbeResult?>(null)
    val probeResult: StateFlow<GatewayProbeResult?> = _probeResult.asStateFlow()

    private val _authState = MutableStateFlow<RouterAuthState>(RouterAuthState.LoggedOut)
    val authState: StateFlow<RouterAuthState> = _authState.asStateFlow()

    private val _liveRouterInfo = MutableStateFlow(LiveRouterInfo())
    val liveRouterInfo: StateFlow<LiveRouterInfo> = _liveRouterInfo.asStateFlow()

    private val _connectedDevices = MutableStateFlow<List<ConnectedDevice>>(emptyList())
    val connectedDevices: StateFlow<List<ConnectedDevice>> = _connectedDevices.asStateFlow()

    private val _liveWifiBands = MutableStateFlow<List<LiveWifiBand>>(emptyList())
    val liveWifiBands: StateFlow<List<LiveWifiBand>> = _liveWifiBands.asStateFlow()

    private val _activeBaseUrl = MutableStateFlow<String?>(null)
    val activeBaseUrl: StateFlow<String?> = _activeBaseUrl.asStateFlow()

    private val _isExtractingData = MutableStateFlow(false)
    val isExtractingData: StateFlow<Boolean> = _isExtractingData.asStateFlow()

    private var wifiNetwork: Network? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    init {
        logMessage("تم تهيئة محرك الاتصال الحقيقي لراوتر Huawei DN8245V-56")
        refreshLocalNetworkSnapshot()
        registerNetworkObserver()
    }

    private fun timestampNow(): String =
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())

    fun logMessage(msg: String) {
        val entry = "[${timestampNow()}] $msg"
        Log.d(tag, entry)
        val current = _debugLogs.value
        _debugLogs.value = if (current.size >= maxLogEntries) {
            current.drop(current.size - maxLogEntries + 1) + entry
        } else {
            current + entry
        }
    }

    fun clearLogs() {
        _debugLogs.value = emptyList()
    }

    fun setAuthState(state: RouterAuthState) {
        _authState.value = state
        if (state is RouterAuthState.Authenticated) {
            _activeBaseUrl.value = state.baseUrl
            _gatewayIp.value = state.gatewayIp
        }
    }

    fun setExtracting(extracting: Boolean) {
        _isExtractingData.value = extracting
    }

    fun updateGatewayIp(ip: String): Boolean {
        val clean = ip.trim()
        if (!RouterSecurityHelper.isValidPrivateLanIp(clean)) {
            return false
        }
        _gatewayIp.value = clean
        _networkSnapshot.value = _networkSnapshot.value.copy(gatewayIp = clean)
        logMessage("تم تعيين عنوان الراوتر اليدوي: $clean")
        return true
    }

    /**
     * Observes live Wi-Fi / network transitions so disconnection warnings update automatically.
     */
    private fun registerNetworkObserver() {
        val cm = connectivityManager ?: return
        if (networkCallback != null) return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                refreshLocalNetworkSnapshot()
            }

            override fun onLost(network: Network) {
                if (wifiNetwork == network) {
                    wifiNetwork = null
                }
                refreshLocalNetworkSnapshot()
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                refreshLocalNetworkSnapshot()
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                refreshLocalNetworkSnapshot()
            }
        }
        try {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(request, callback)
            networkCallback = callback
        } catch (e: Exception) {
            logMessage("تعذر تسجيل مراقب تغيرات الشبكة: ${e.localizedMessage}")
        }
    }

    fun dispose() {
        val cm = connectivityManager
        val cb = networkCallback
        if (cm != null && cb != null) {
            try {
                cm.unregisterNetworkCallback(cb)
            } catch (_: Exception) {
            }
            networkCallback = null
        }
    }

    /**
     * Reads real active Wi-Fi state, gateway IP, local device IP, DNS servers, and link speed.
     */
    @Suppress("DEPRECATION")
    fun refreshLocalNetworkSnapshot(): LocalNetworkSnapshot {
        val cm = connectivityManager
        if (cm == null) {
            val empty = LocalNetworkSnapshot(lastCheckedTime = timestampNow())
            _networkSnapshot.value = empty
            return empty
        }

        val allNetworks = try { cm.allNetworks } catch (_: Exception) { emptyArray() }
        var foundWifi: Network? = null
        var hasCellular = false

        for (net in allNetworks) {
            val caps: NetworkCapabilities? = cm.getNetworkCapabilities(net)
            if (caps != null) {
                if (caps.hasTransport(TRANSPORT_WIFI)) foundWifi = net
                if (caps.hasTransport(TRANSPORT_CELLULAR)) hasCellular = true
            }
        }

        val activeNetwork: Network? = cm.activeNetwork
        val activeCaps: NetworkCapabilities? = activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val isActiveWifi = activeCaps?.hasTransport(TRANSPORT_WIFI) == true
        val targetWifi = if (isActiveWifi) activeNetwork else foundWifi
        wifiNetwork = targetWifi

        val isWifiConnected = targetWifi != null
        val isCellularOnly = !isWifiConnected && hasCellular

        var detectedGateway: String? = null
        var localIp: String? = null
        var prefixLen: Int? = null
        var dnsServers: List<String> = emptyList()

        val lp: LinkProperties? = (targetWifi ?: activeNetwork)?.let { cm.getLinkProperties(it) }
        if (lp != null) {
            for (route in lp.routes) {
                val gw: String? = route.gateway?.hostAddress
                if (gw != null && RouterSecurityHelper.isValidPrivateLanIp(gw)) {
                    detectedGateway = gw
                    break
                }
            }
            for (linkAddr in lp.linkAddresses) {
                val addr = linkAddr.address
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    localIp = addr.hostAddress
                    prefixLen = linkAddr.prefixLength
                    break
                }
            }
            dnsServers = lp.dnsServers.mapNotNull { it.hostAddress }.distinct()
        }

        var linkSpeedMbps: Int? = null
        var frequencyMhz: Int? = null
        if (isWifiConnected) {
            try {
                val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                val info = wm?.connectionInfo
                if (info != null && info.linkSpeed > 0) {
                    linkSpeedMbps = info.linkSpeed
                }
                if (info != null && info.frequency > 0) {
                    frequencyMhz = info.frequency
                }
            } catch (_: Exception) {
            }
        }

        val finalGateway = detectedGateway ?: _gatewayIp.value
        if (detectedGateway != null && detectedGateway != _gatewayIp.value) {
            _gatewayIp.value = detectedGateway
            logMessage("تم اكتشاف بوابة الراوتر تلقائيًا: $detectedGateway")
        }

        val subnetStr = prefixLen?.let { "/$it" }
        val snapshot = LocalNetworkSnapshot(
            isWifiConnected = isWifiConnected,
            isCellularOnly = isCellularOnly,
            hasActiveNetwork = activeNetwork != null || isWifiConnected,
            gatewayIp = finalGateway,
            localIp = localIp,
            subnetMask = subnetStr,
            dnsServers = dnsServers,
            wifiLinkSpeedMbps = linkSpeedMbps,
            wifiFrequencyMhz = frequencyMhz,
            lastCheckedTime = timestampNow()
        )
        _networkSnapshot.value = snapshot
        return snapshot
    }

    /**
     * Binds sockets strictly to the Wi-Fi network (when available) so Android never routes
     * 192.168.1.1 over cellular data, then tests TCP reachability on ports 443 and 80.
     */
    suspend fun probeGateway(targetIp: String = _gatewayIp.value): GatewayProbeResult = withContext(Dispatchers.IO) {
        val cleanIp = targetIp.trim()
        if (!RouterSecurityHelper.isValidPrivateLanIp(cleanIp)) {
            val invalid = GatewayProbeResult(
                gatewayIp = cleanIp,
                errorMessage = "عنوان IP غير صالح. أدخل عنوان شبكة محلية مثل 192.168.1.1"
            )
            _probeResult.value = invalid
            return@withContext invalid
        }

        val snapshot = refreshLocalNetworkSnapshot()
        if (!snapshot.isWifiConnected) {
            val msg = if (snapshot.isCellularOnly) {
                "الهاتف متصل ببيانات الموبايل فقط. يرجى الاتصال بشبكة واي فاي الراوتر أولًا."
            } else {
                "لا يوجد اتصال بشبكة واي فاي. اتصل براوتر WE ثم أعد المحاولة."
            }
            logMessage(msg)
            val result = GatewayProbeResult(gatewayIp = cleanIp, errorMessage = msg)
            _probeResult.value = result
            return@withContext result
        }

        val targetNetwork: Network? = wifiNetwork
        if (targetNetwork != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            logMessage("ربط فحص الاتصال بشبكة Wi-Fi مباشرة لتفادي بيانات الهاتف")
        }

        var httpsOk = false
        var httpOk = false
        var httpsMs: Long? = null
        var httpMs: Long? = null

        val httpsProbe = testTcpPort(cleanIp, 443, targetNetwork, 3000)
        if (httpsProbe != null) {
            httpsOk = true
            httpsMs = httpsProbe
            logMessage("المنفذ 443 (HTTPS) متاح على $cleanIp (${httpsProbe}ms)")
        } else {
            logMessage("المنفذ 443 (HTTPS) غير مستجيب على $cleanIp")
        }

        val httpProbe = testTcpPort(cleanIp, 80, targetNetwork, 3000)
        if (httpProbe != null) {
            httpOk = true
            httpMs = httpProbe
            logMessage("المنفذ 80 (HTTP) متاح على $cleanIp (${httpProbe}ms)")
        } else {
            logMessage("المنفذ 80 (HTTP) غير مستجيب على $cleanIp")
        }

        val preferred = when {
            httpsOk -> "https://$cleanIp"
            httpOk -> "http://$cleanIp"
            else -> null
        }

        val error = if (preferred == null) {
            "تعذر الوصول إلى الراوتر على العنوان $cleanIp (المنفذان 443 و 80 غير مستجيبين). تأكد من الاتصال بنفس شبكة الواي فاي وصحة عنوان البوابة."
        } else null

        val result = GatewayProbeResult(
            gatewayIp = cleanIp,
            httpsReachable = httpsOk,
            httpReachable = httpOk,
            preferredUrl = preferred,
            httpsLatencyMs = httpsMs,
            httpLatencyMs = httpMs,
            errorMessage = error
        )
        _probeResult.value = result
        return@withContext result
    }

    private fun testTcpPort(host: String, port: Int, network: Network?, timeoutMs: Int): Long? {
        var socket: Socket? = null
        val start = System.currentTimeMillis()
        return try {
            socket = Socket()
            if (network != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                network.bindSocket(socket)
            }
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            System.currentTimeMillis() - start
        } catch (_: Exception) {
            null
        } finally {
            try {
                socket?.close()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Parses real JSON extracted from the authenticated Huawei DN8245V-56 WebView DOM.
     * Never injects fake placeholder values when fields are absent.
     */
    fun applyExtractedRouterJson(rawJson: String?) {
        if (rawJson.isNullOrBlank() || rawJson == "null") return
        try {
            val cleaned = if (rawJson.startsWith("\"") && rawJson.endsWith("\"")) {
                org.json.JSONTokener(rawJson).nextValue()?.toString() ?: return
            } else {
                rawJson
            }
            val obj = JSONObject(cleaned)
            if (obj.has("error")) {
                logMessage("تعذر قراءة بيانات صفحة الراوتر: ${obj.optString("error")}")
                return
            }

            fun optNonBlank(key: String): String? {
                if (!obj.has(key) || obj.isNull(key)) return null
                val v = obj.optString(key).trim()
                return if (v.isEmpty() || v == "null") null else v
            }

            val snrDown = optNonBlank("snrDown")
            val prev = _liveRouterInfo.value
            val docsScanned = obj.optInt("docsScanned", 0)
            val rowsScanned = obj.optInt("rowsScanned", 0)

            val updatedInfo = LiveRouterInfo(
                isDataLoaded = true,
                routerModel = optNonBlank("model") ?: prev.routerModel,
                hardwareVersion = optNonBlank("hwVer") ?: prev.hardwareVersion,
                softwareVersion = optNonBlank("swVer") ?: prev.softwareVersion,
                serialNumber = optNonBlank("serial") ?: prev.serialNumber,
                uptime = optNonBlank("uptime") ?: prev.uptime,
                wanIp = optNonBlank("wanIp") ?: prev.wanIp,
                wanStatus = optNonBlank("wanStatus") ?: prev.wanStatus,
                dslStatus = optNonBlank("dslStatus") ?: prev.dslStatus,
                downstreamRateKbps = optNonBlank("downRate") ?: prev.downstreamRateKbps,
                upstreamRateKbps = optNonBlank("upRate") ?: prev.upstreamRateKbps,
                maxDownstreamKbps = optNonBlank("maxDown") ?: prev.maxDownstreamKbps,
                snrDownDb = snrDown ?: prev.snrDownDb,
                attenuationDownDb = optNonBlank("attDown") ?: prev.attenuationDownDb,
                lineHealthLabel = RouterSecurityHelper.evaluateSnrHealth(snrDown ?: prev.snrDownDb),
                lastUpdatedAt = timestampNow(),
                extractionNote = "تم فحص $docsScanned صفحة و$rowsScanned صف بيانات من جلسة الراوتر"
            )
            _liveRouterInfo.value = updatedInfo

            val devsArray = obj.optJSONArray("devices")
            if (devsArray != null && devsArray.length() > 0) {
                val parsedDevices = mutableListOf<ConnectedDevice>()
                for (i in 0 until devsArray.length()) {
                    val d = devsArray.optJSONObject(i) ?: continue
                    val mac = d.optString("mac").trim()
                    val ip = d.optString("ip").trim()
                    if (mac.isNotEmpty() && ip.isNotEmpty()) {
                        parsedDevices.add(
                            ConnectedDevice(
                                id = mac,
                                name = d.optString("name").ifBlank { "جهاز $ip" },
                                ipAddress = ip,
                                macAddress = mac,
                                connectionType = d.optString("type").ifBlank { "غير محدد" }
                            )
                        )
                    }
                }
                if (parsedDevices.isNotEmpty()) {
                    _connectedDevices.value = parsedDevices
                    logMessage("تم استخراج ${parsedDevices.size} جهاز متصل فعليًا من جدول الراوتر")
                }
            }

            val ssid24 = optNonBlank("wifi24Ssid")
            val ssid5 = optNonBlank("wifi5Ssid")
            val bands = mutableListOf<LiveWifiBand>()
            if (ssid24 != null) bands.add(LiveWifiBand(bandLabel = "2.4GHz", ssid = ssid24))
            if (ssid5 != null) bands.add(LiveWifiBand(bandLabel = "5GHz", ssid = ssid5))
            if (bands.isNotEmpty()) {
                _liveWifiBands.value = bands
                logMessage("تم قراءة أسماء شبكات الواي فاي الحقيقية من صفحة الراوتر")
            }

            logMessage("تم تحديث القراءات الحقيقية من الراوتر (${updatedInfo.extractionNote})")
        } catch (e: Exception) {
            logMessage("تنبيه أثناء تحليل بيانات الراوتر: ${e.localizedMessage}")
        }
    }

    /**
     * Real Ping utility with strict input sanitization and timeout handling.
     */
    suspend fun runRealPing(targetHost: String): String = withContext(Dispatchers.IO) {
        val cleanHost = targetHost.trim()
        if (!RouterSecurityHelper.isValidPingTarget(cleanHost)) {
            return@withContext "خطأ: أدخل عنوان IP أو اسم نطاق صحيح بدون رموز أو مسافات."
        }
        logMessage("تنفيذ اختبار Ping حقيقي إلى $cleanHost...")

        var process: Process? = null
        return@withContext try {
            process = ProcessBuilder("/system/bin/ping", "-c", "3", "-W", "2", cleanHost)
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            val exitCode = process.waitFor()
            if (output.isNotBlank()) {
                logMessage("انتهى فحص Ping إلى $cleanHost (رمز الخروج: $exitCode)")
                output.trim()
            } else {
                fallbackReachabilityPing(cleanHost)
            }
        } catch (e: Exception) {
            logMessage("تعذر تنفيذ أمر ping المباشر، يتم استخدام InetAddress: ${e.localizedMessage}")
            fallbackReachabilityPing(cleanHost)
        } finally {
            try {
                process?.destroy()
            } catch (_: Exception) {
            }
        }
    }

    private fun fallbackReachabilityPing(cleanHost: String): String {
        return try {
            val start = System.currentTimeMillis()
            val reachable = InetAddress.getByName(cleanHost).isReachable(3000)
            val duration = System.currentTimeMillis() - start
            if (reachable) {
                "الخادم $cleanHost متاح (زمن الاستجابة التقريبي: ${duration}ms)."
            } else {
                "تعذر الوصول إلى $cleanHost خلال 3 ثوانٍ."
            }
        } catch (e: Exception) {
            "فشل الفحص الشبكي: ${e.localizedMessage}"
        }
    }

    fun saveCredentials(host: String, username: String, password: String): Boolean {
        val res = RouterSecurityHelper.saveCredentials(context, host, username, password)
        return if (res.isSuccess) {
            logMessage("تم حفظ بيانات الدخول مشفرة في Android Keystore")
            true
        } else {
            logMessage("تعذر حفظ بيانات الدخول بشكل مشفر")
            false
        }
    }

    fun loadCredentials(): RouterSecurityHelper.SavedCredentials =
        RouterSecurityHelper.loadCredentials(context, _gatewayIp.value)

    fun clearSavedCredentials(): Boolean {
        val res = RouterSecurityHelper.clearCredentials(context)
        return if (res.isSuccess) {
            logMessage("تم مسح بيانات الدخول المحفوظة بنجاح")
            true
        } else {
            logMessage("تعذر مسح البيانات المحفوظة")
            false
        }
    }

    /**
     * Logs out cleanly: clears WebView cookies, resets live router session state,
     * and optionally deletes saved encrypted credentials.
     */
    fun logout(clearSavedCredentials: Boolean = false) {
        try {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            cm.flush()
        } catch (_: Exception) {
        }
        if (clearSavedCredentials) {
            clearSavedCredentials()
        }
        _liveRouterInfo.value = LiveRouterInfo()
        _connectedDevices.value = emptyList()
        _liveWifiBands.value = emptyList()
        _activeBaseUrl.value = null
        _probeResult.value = null
        _authState.value = RouterAuthState.LoggedOut
        logMessage("تم تسجيل الخروج ومسح جلسة الراوتر بالكامل")
    }
}
