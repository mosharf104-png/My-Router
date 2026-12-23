package com.example.router

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkCapabilities.TRANSPORT_CELLULAR
import android.net.NetworkCapabilities.TRANSPORT_VPN
import android.net.NetworkCapabilities.TRANSPORT_WIFI
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import android.webkit.CookieManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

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

    private val _actionStatus = MutableStateFlow(RouterActionStatus())
    val actionStatus: StateFlow<RouterActionStatus> = _actionStatus.asStateFlow()

    private val _macFilterRules = MutableStateFlow<List<MacFilterRule>>(emptyList())
    val macFilterRules: StateFlow<List<MacFilterRule>> = _macFilterRules.asStateFlow()

    private val _macFilterState = MutableStateFlow(MacFilterState())
    val macFilterState: StateFlow<MacFilterState> = _macFilterState.asStateFlow()

    private val _dnsDhcpConfig = MutableStateFlow(DnsDhcpConfig())
    val dnsDhcpConfig: StateFlow<DnsDhcpConfig> = _dnsDhcpConfig.asStateFlow()

    private val _devicesIsStale = MutableStateFlow(false)
    val devicesIsStale: StateFlow<Boolean> = _devicesIsStale.asStateFlow()

    private val _devicesErrorMessage = MutableStateFlow<String?>(null)
    val devicesErrorMessage: StateFlow<String?> = _devicesErrorMessage.asStateFlow()

    private val _pendingDeviceMac = MutableStateFlow<String?>(null)
    val pendingDeviceMac: StateFlow<String?> = _pendingDeviceMac.asStateFlow()

    private val _capturedNetworkEvents = MutableStateFlow<List<CapturedNetworkEvent>>(emptyList())
    val capturedNetworkEvents: StateFlow<List<CapturedNetworkEvent>> = _capturedNetworkEvents.asStateFlow()

    private val _rebootProgress = MutableStateFlow(RebootProgress())
    val rebootProgress: StateFlow<RebootProgress> = _rebootProgress.asStateFlow()

    private val _lastSyncDurationMs = MutableStateFlow<Long?>(null)
    val lastSyncDurationMs: StateFlow<Long?> = _lastSyncDurationMs.asStateFlow()

    private val deviceScheduleStore = DeviceScheduleStore(context)
    private val _deviceSchedules = MutableStateFlow<List<DeviceSchedule>>(deviceScheduleStore.loadAll())
    val deviceSchedules: StateFlow<List<DeviceSchedule>> = _deviceSchedules.asStateFlow()

    private val _parentalControlStatus = MutableStateFlow(ParentalControlProbeState())
    val parentalControlStatus: StateFlow<ParentalControlProbeState> = _parentalControlStatus.asStateFlow()

    private val routerProfilePrefs = context.getSharedPreferences("router_profile_prefs", Context.MODE_PRIVATE)
    private val _detectedRouterState = MutableStateFlow(
        run {
            val savedId = routerProfilePrefs.getString("selected_profile_id", null)
            val savedProfile = if (savedId != null) RouterCatalog.findById(savedId) else RouterCatalog.DEFAULT_PROFILE
            DetectedRouterState(
                isManualOverride = savedId != null,
                profile = savedProfile,
                confidenceLabelAr = if (savedId != null) "محدد يدويًا" else "جارِ التحديد تلقائيًا"
            )
        }
    )
    val detectedRouterState: StateFlow<DetectedRouterState> = _detectedRouterState.asStateFlow()

    private var wifiNetwork: Network? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    init {
        logMessage("تم تهيئة محرك الاتصال الذكي لتطبيق الراوتر بسهولة (WE / Vodafone / Orange / Etisalat)")
        refreshLocalNetworkSnapshot()
        registerNetworkObserver()
    }

    suspend fun autoDetectRouter(force: Boolean = false): DetectedRouterState {
        val current = _detectedRouterState.value
        if (!force && current.isManualOverride) return current
        val snap = refreshLocalNetworkSnapshot()
        if (!snap.isWifiConnected || !snap.hasLocalNetworkPermission) {
            return current
        }
        _detectedRouterState.value = current.copy(isScanning = true)
        val detected = RouterAutoDetector.detect(snap.gatewayIp, wifiNetwork)
        val latest = _detectedRouterState.value
        if (!force && latest.isManualOverride) return latest
        _detectedRouterState.value = detected
        logMessage(
            "اكتشاف الراوتر: ${detected.profile.brand} ${detected.profile.model}" +
                (detected.detectedIsp?.let { " ($it)" } ?: "") +
                " • ${detected.confidenceLabelAr}"
        )
        return detected
    }

    fun selectRouterProfile(profile: RouterProfile, saveOverride: Boolean = true) {
        if (saveOverride) {
            routerProfilePrefs.edit().putString("selected_profile_id", profile.id).apply()
        }
        _detectedRouterState.value = DetectedRouterState(
            isScanning = false,
            isDetected = true,
            isManualOverride = saveOverride,
            profile = profile,
            detectedIsp = profile.ispHint.substringBefore(" /"),
            confidenceLabelAr = if (saveOverride) "محدد يدويًا" else "تلقائي"
        )
        logMessage("تم اختيار نوع الراوتر: ${profile.brand} ${profile.model}")
    }

    fun clearManualRouterOverride() {
        routerProfilePrefs.edit().remove("selected_profile_id").apply()
        _detectedRouterState.value = _detectedRouterState.value.copy(isManualOverride = false)
    }

    fun refineDetectedRouterFromModel(rawModel: String?) {
        val model = rawModel?.trim().orEmpty()
        if (model.isBlank()) return
        val current = _detectedRouterState.value
        if (current.isManualOverride) return
        val (matched, isp) = RouterCatalog.matchSignature(
            title = model,
            bodySnippet = model,
            gatewayIp = _gatewayIp.value
        )
        if (matched.family != RouterFamily.GENERIC) {
            _detectedRouterState.value = current.copy(
                isDetected = true,
                profile = matched,
                detectedIsp = isp ?: current.detectedIsp,
                confidenceLabelAr = "مؤكد من صفحة الراوتر"
            )
        }
    }

    private fun timestampNow(): String =
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())

    fun logMessage(msg: String) {
        val safeMsg = RouterSecurityHelper.sanitizeForLog(msg)
        val entry = "[${timestampNow()}] $safeMsg"
        Log.d(tag, entry)
        val current = _debugLogs.value
        _debugLogs.value = if (current.size >= maxLogEntries) {
            current.drop(current.size - maxLogEntries + 1) + entry
        } else {
            current + entry
        }
    }

    fun recordCapturedEvent(event: CapturedNetworkEvent) {
        val safe = event.copy(
            url = RouterSecurityHelper.sanitizeForLog(event.url),
            sanitizedBody = RouterSecurityHelper.sanitizeForLog(event.sanitizedBody),
            sanitizedResponsePreview = RouterSecurityHelper.sanitizeForLog(event.sanitizedResponsePreview)
        )
        val current = _capturedNetworkEvents.value
        _capturedNetworkEvents.value = if (current.size >= 60) {
            current.drop(current.size - 59) + safe
        } else {
            current + safe
        }
    }

    fun setPendingDeviceMac(mac: String?) {
        _pendingDeviceMac.value = mac?.let { RouterSecurityHelper.normalizeMac(it) }
    }

    fun setRebootProgress(stage: RebootStage, message: String? = null) {
        _rebootProgress.value = RebootProgress(stage = stage, message = message)
    }

    fun setLastSyncDurationMs(durationMs: Long) {
        _lastSyncDurationMs.value = durationMs
    }

    fun markMacFilterStale(errorMessage: String) {
        _macFilterState.value = _macFilterState.value.copy(
            isStale = true,
            errorMessage = RouterSecurityHelper.sanitizeForLog(errorMessage)
        )
    }

    fun markDevicesStale(errorMessage: String) {
        _devicesIsStale.value = true
        _devicesErrorMessage.value = RouterSecurityHelper.sanitizeForLog(errorMessage)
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

    fun setActionStatus(isBusy: Boolean, message: String? = null, isError: Boolean = false, markSuccess: Boolean = false) {
        val prev = _actionStatus.value
        _actionStatus.value = RouterActionStatus(
            isBusy = isBusy,
            message = message,
            isError = isError,
            lastSuccessAt = if (markSuccess) timestampNow() else prev.lastSuccessAt
        )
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
     * Checks whether the app holds ACCESS_LOCAL_NETWORK on Android 17 (API 37+).
     * Always returns true on older Android versions where LAN access is covered by INTERNET.
     */
    fun hasLocalNetworkPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= 37) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_LOCAL_NETWORK
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    /**
     * Reads real active Wi-Fi state, gateway IP, local device IP, DNS servers, and link speed.
     */
    @Suppress("DEPRECATION")
    fun refreshLocalNetworkSnapshot(): LocalNetworkSnapshot {
        val hasLocalNetPerm = hasLocalNetworkPermission()
        val cm = connectivityManager
        if (cm == null) {
            val empty = LocalNetworkSnapshot(
                hasLocalNetworkPermission = hasLocalNetPerm,
                lastCheckedTime = timestampNow()
            )
            _networkSnapshot.value = empty
            return empty
        }

        val allNetworks = try { cm.allNetworks } catch (_: Exception) { emptyArray() }
        var foundWifi: Network? = null
        var hasCellular = false
        var isVpnActive = false

        for (net in allNetworks) {
            val caps: NetworkCapabilities? = cm.getNetworkCapabilities(net)
            if (caps != null) {
                if (caps.hasTransport(TRANSPORT_WIFI)) foundWifi = net
                if (caps.hasTransport(TRANSPORT_CELLULAR)) hasCellular = true
                if (caps.hasTransport(TRANSPORT_VPN)) isVpnActive = true
            }
        }

        val activeNetwork: Network? = cm.activeNetwork
        val activeCaps: NetworkCapabilities? = activeNetwork?.let { cm.getNetworkCapabilities(it) }
        if (activeCaps?.hasTransport(TRANSPORT_VPN) == true) isVpnActive = true
        val isActiveWifi = activeCaps?.hasTransport(TRANSPORT_WIFI) == true
        val targetWifi = if (isActiveWifi) activeNetwork else foundWifi
        wifiNetwork = targetWifi

        val isWifiConnected = targetWifi != null
        val isCellularOnly = !isWifiConnected && hasCellular

        var detectedGateway: String? = null
        var fallbackRouteGateway: String? = null
        var localIp: String? = null
        var prefixLen: Int? = null
        var dnsServers: List<String> = emptyList()

        val lp: LinkProperties? = (targetWifi ?: activeNetwork)?.let { cm.getLinkProperties(it) }
        if (lp != null) {
            for (route in lp.routes) {
                val gw: String? = route.gateway?.hostAddress
                if (gw != null && RouterSecurityHelper.isValidPrivateLanIp(gw)) {
                    if (route.isDefaultRoute) {
                        detectedGateway = gw
                        break
                    } else if (fallbackRouteGateway == null) {
                        fallbackRouteGateway = gw
                    }
                }
            }
            if (detectedGateway == null) detectedGateway = fallbackRouteGateway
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
                if (detectedGateway == null) {
                    val rawGw = wm?.dhcpInfo?.gateway ?: 0
                    if (rawGw != 0) {
                        val dhcpGw = String.format(
                            Locale.US,
                            "%d.%d.%d.%d",
                            rawGw and 0xff,
                            rawGw shr 8 and 0xff,
                            rawGw shr 16 and 0xff,
                            rawGw shr 24 and 0xff
                        )
                        if (RouterSecurityHelper.isValidPrivateLanIp(dhcpGw)) {
                            detectedGateway = dhcpGw
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }

        val finalGateway = detectedGateway ?: _gatewayIp.value
        if (detectedGateway != null && detectedGateway != _gatewayIp.value) {
            _gatewayIp.value = detectedGateway
            logMessage("تم اكتشاف بوابة الراوتر تلقائيًا: $detectedGateway")
        }

        val subnetStr = prefixLen?.let { prefixLengthToSubnetMask(it) }
        val snapshot = LocalNetworkSnapshot(
            isWifiConnected = isWifiConnected,
            isCellularOnly = isCellularOnly,
            isVpnActive = isVpnActive,
            hasLocalNetworkPermission = hasLocalNetPerm,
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

    internal fun prefixLengthToSubnetMask(prefixLen: Int): String {
        val clamped = prefixLen.coerceIn(0, 32)
        val mask = if (clamped == 0) 0 else (-1 shl (32 - clamped))
        return String.format(
            Locale.US,
            "%d.%d.%d.%d",
            (mask ushr 24) and 0xFF,
            (mask ushr 16) and 0xFF,
            (mask ushr 8) and 0xFF,
            mask and 0xFF
        )
    }

    private data class PortProbeOutcome(
        val latencyMs: Long? = null,
        val strategy: String? = null,
        val errorDetail: String? = null
    )

    /**
     * Probes ports 443, 80, 8443, and 8080 in parallel using Wi-Fi-bound sockets with automatic
     * fallback to unbound sockets so Dual-SIM, VPN, and OEM routing quirks never silently fail.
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
        if (!snapshot.hasLocalNetworkPermission) {
            val msg = "يحتاج التطبيق إلى إذن الوصول إلى الشبكة المحلية (Local Network) للتواصل مع الراوتر $cleanIp على أندرويد 17."
            logMessage(msg)
            val result = GatewayProbeResult(
                gatewayIp = cleanIp,
                diagnosticDetail = "missing:ACCESS_LOCAL_NETWORK",
                errorMessage = msg
            )
            _probeResult.value = result
            return@withContext result
        }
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

        if (snapshot.isVpnActive) {
            logMessage("تنبيه: تم اكتشاف VPN نشط على الهاتف — قد يمنع الوصول إلى عنوان الراوتر المحلي $cleanIp")
        }

        val targetNetwork: Network? = wifiNetwork
        val (p443, p80, p8443, p8080) = coroutineScope {
            val d443 = async { testTcpPortResilient(cleanIp, 443, targetNetwork, 3500) }
            val d80 = async { testTcpPortResilient(cleanIp, 80, targetNetwork, 3500) }
            val d8443 = async { testTcpPortResilient(cleanIp, 8443, targetNetwork, 2500) }
            val d8080 = async { testTcpPortResilient(cleanIp, 8080, targetNetwork, 2500) }
            listOf(d443.await(), d80.await(), d8443.await(), d8080.await())
        }

        val httpsOk = p443.latencyMs != null
        val httpOk = p80.latencyMs != null
        val altHttpsOk = p8443.latencyMs != null
        val altHttpOk = p8080.latencyMs != null

        fun logPort(port: Int, outcome: PortProbeOutcome) {
            if (outcome.latencyMs != null) {
                logMessage("المنفذ $port متاح على $cleanIp (${outcome.latencyMs}ms عبر ${outcome.strategy})")
            } else {
                logMessage("المنفذ $port غير مستجيب على $cleanIp — السبب: ${outcome.errorDetail ?: "غير معروف"}")
            }
        }
        logPort(443, p443)
        logPort(80, p80)
        if (altHttpsOk) logPort(8443, p8443)
        if (altHttpOk) logPort(8080, p8080)

        val preferred = when {
            httpsOk -> "https://$cleanIp"
            httpOk -> "http://$cleanIp"
            altHttpsOk -> "https://$cleanIp:8443"
            altHttpOk -> "http://$cleanIp:8080"
            else -> null
        }

        val diagSummary = listOf(
            "443:${p443.latencyMs?.let { "${it}ms" } ?: p443.errorDetail ?: "fail"}",
            "80:${p80.latencyMs?.let { "${it}ms" } ?: p80.errorDetail ?: "fail"}",
            if (altHttpsOk) "8443:${p8443.latencyMs}ms" else null,
            if (altHttpOk) "8080:${p8080.latencyMs}ms" else null
        ).filterNotNull().joinToString(" | ")

        val error = if (preferred == null) {
            if (snapshot.isVpnActive) {
                "تم اكتشاف تطبيق VPN نشط يمنع الوصول إلى الراوتر ($cleanIp). أوقف الـ VPN مؤقتًا ثم أعد المحاولة."
            } else {
                "لم يستجب الفحص المباشر للمنافذ على $cleanIp. يمكنك المتابعة بالمحاولة المباشرة عبر المتصفح المدمج أو التحقق من عنوان البوابة وفتح http://$cleanIp في Chrome."
            }
        } else null

        val result = GatewayProbeResult(
            gatewayIp = cleanIp,
            httpsReachable = httpsOk,
            httpReachable = httpOk,
            altHttpsReachable = altHttpsOk,
            altHttpReachable = altHttpOk,
            preferredUrl = preferred,
            httpsLatencyMs = p443.latencyMs,
            httpLatencyMs = p80.latencyMs,
            diagnosticDetail = diagSummary,
            errorMessage = error
        )
        _probeResult.value = result
        return@withContext result
    }

    private fun testTcpPortResilient(
        host: String,
        port: Int,
        network: Network?,
        timeoutMs: Int
    ): PortProbeOutcome {
        val errors = mutableListOf<String>()

        // Strategy 1: Network SocketFactory (cleanest on Dual-SIM / VoLTE Android devices)
        if (network != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val res = attemptSocketConnect(host, port, timeoutMs, "wifiFactory") {
                network.socketFactory.createSocket()
            }
            if (res.latencyMs != null) return res
            res.errorDetail?.let { errors.add("SF:$it") }

            // Strategy 2: Manual bindSocket (if socketFactory didn't already get an explicit refusal)
            val isExplicitRefusal = res.errorDetail?.contains("ECONNREFUSED", ignoreCase = true) == true ||
                res.errorDetail?.contains("refused", ignoreCase = true) == true
            if (!isExplicitRefusal) {
                val res2 = attemptSocketConnect(host, port, timeoutMs, "wifiBind") {
                    Socket().also { network.bindSocket(it) }
                }
                if (res2.latencyMs != null) return res2
                res2.errorDetail?.let { errors.add("BS:$it") }
            }
        }

        // Strategy 3: Unbound Socket fallback (covers OEM bindSocket restrictions & LAN split-tunneling)
        val res3 = attemptSocketConnect(host, port, timeoutMs, "direct") { Socket() }
        if (res3.latencyMs != null) return res3
        res3.errorDetail?.let { errors.add("D:$it") }

        return PortProbeOutcome(
            latencyMs = null,
            errorDetail = errors.distinct().firstOrNull() ?: "unreachable"
        )
    }

    private inline fun attemptSocketConnect(
        host: String,
        port: Int,
        timeoutMs: Int,
        strategyName: String,
        socketProvider: () -> Socket
    ): PortProbeOutcome {
        var socket: Socket? = null
        val start = System.currentTimeMillis()
        return try {
            socket = socketProvider()
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            PortProbeOutcome(
                latencyMs = System.currentTimeMillis() - start,
                strategy = strategyName
            )
        } catch (e: Exception) {
            val shortMsg = when (e) {
                is java.net.SocketTimeoutException -> "timeout"
                is java.net.ConnectException -> "refused"
                is java.net.NoRouteToHostException -> "no-route"
                is SecurityException -> "denied"
                else -> e.javaClass.simpleName
            }
            PortProbeOutcome(errorDetail = shortMsg)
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

            val snrDown = optNonBlank("snrDown")?.let { RouterSecurityHelper.normalizeDbMetric(it) ?: it }
            val snrUp = optNonBlank("snrUp")?.let { RouterSecurityHelper.normalizeDbMetric(it) ?: it }
            val attDown = optNonBlank("attDown")?.let { RouterSecurityHelper.normalizeDbMetric(it) ?: it }
            val attUp = optNonBlank("attUp")?.let { RouterSecurityHelper.normalizeDbMetric(it) ?: it }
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
                wanIp = optNonBlank("wanIp")?.takeIf { RouterSecurityHelper.isValidWanIpv4(it) } ?: prev.wanIp,
                wanStatus = optNonBlank("wanStatus")?.takeIf { RouterSecurityHelper.isValidStatusLabel(it) }
                    ?: prev.wanStatus?.takeIf { RouterSecurityHelper.isValidStatusLabel(it) },
                dslStatus = optNonBlank("dslStatus")?.takeIf { RouterSecurityHelper.isValidStatusLabel(it) }
                    ?: prev.dslStatus?.takeIf { RouterSecurityHelper.isValidStatusLabel(it) },
                downstreamRateKbps = optNonBlank("downRate") ?: prev.downstreamRateKbps,
                upstreamRateKbps = optNonBlank("upRate") ?: prev.upstreamRateKbps,
                maxDownstreamKbps = optNonBlank("maxDown") ?: prev.maxDownstreamKbps,
                maxUpstreamKbps = optNonBlank("maxUp") ?: prev.maxUpstreamKbps,
                snrDownDb = snrDown ?: prev.snrDownDb,
                snrUpDb = snrUp ?: prev.snrUpDb,
                attenuationDownDb = attDown ?: prev.attenuationDownDb,
                attenuationUpDb = attUp ?: prev.attenuationUpDb,
                lineHealthLabel = RouterSecurityHelper.evaluateSnrHealth(snrDown ?: prev.snrDownDb),
                lastUpdatedAt = timestampNow(),
                extractionNote = "تم فحص $docsScanned صفحة و$rowsScanned صف بيانات من جلسة الراوتر"
            )
            _liveRouterInfo.value = updatedInfo
            refineDetectedRouterFromModel(updatedInfo.routerModel)

            val devsArray = obj.optJSONArray("devices")
            val isDevicesPage = obj.optBoolean("isDevicesPage", false)
            val devicesParseError = optNonBlank("parseError")
            if (devsArray != null && (devsArray.length() > 0 || (isDevicesPage && devicesParseError == null))) {
                val parsedDevices = mutableListOf<ConnectedDevice>()
                for (i in 0 until devsArray.length()) {
                    val d = devsArray.optJSONObject(i) ?: continue
                    val rawMac = d.optString("mac").trim()
                    val ip = d.optString("ip").trim()
                    if (rawMac.isNotEmpty() && ip.isNotEmpty() && RouterSecurityHelper.isValidMacAddress(rawMac)) {
                        val normMac = RouterSecurityHelper.normalizeMac(rawMac)
                        parsedDevices.add(
                            ConnectedDevice(
                                id = normMac,
                                name = d.optString("name").ifBlank { "جهاز $ip" },
                                ipAddress = ip,
                                macAddress = normMac,
                                connectionType = d.optString("type").ifBlank { "غير محدد" },
                                isActive = d.optBoolean("isActive", true)
                            )
                        )
                    }
                }
                applyConnectedDevicesExtraction(
                    devices = parsedDevices,
                    pageFound = obj.optBoolean("pageFound", parsedDevices.isNotEmpty() || isDevicesPage),
                    parseError = devicesParseError
                )
            }

            // If this extraction pass also returned structured macFilter state, apply it atomically
            val macObj = obj.optJSONObject("macFilter")
            if (macObj != null) {
                applyMacFilterExtraction(macObj.toString())
            }

            val ssid24 = optNonBlank("wifi24Ssid")
            val ssid5 = optNonBlank("wifi5Ssid")
            val pageBand = optNonBlank("wifiPageBand")
            val enabledFlag = if (obj.has("wifiEnabled") && !obj.isNull("wifiEnabled")) obj.optBoolean("wifiEnabled") else null
            val enabled24Flag = if (obj.has("wifi24Enabled") && !obj.isNull("wifi24Enabled")) obj.optBoolean("wifi24Enabled") else null
            val enabled5Flag = if (obj.has("wifi5Enabled") && !obj.isNull("wifi5Enabled")) obj.optBoolean("wifi5Enabled") else null
            val hiddenFlag = if (obj.has("wifiHidden") && !obj.isNull("wifiHidden")) obj.optBoolean("wifiHidden") else null
            val hidden24Flag = if (obj.has("wifi24Hidden") && !obj.isNull("wifi24Hidden")) obj.optBoolean("wifi24Hidden") else null
            val hidden5Flag = if (obj.has("wifi5Hidden") && !obj.isNull("wifi5Hidden")) obj.optBoolean("wifi5Hidden") else null
            val channelVal = optNonBlank("wifiChannel")
            val channel24Val = optNonBlank("wifi24Channel")
            val channel5Val = optNonBlank("wifi5Channel")
            val securityVal = optNonBlank("wifiSecurity")
            val security24Val = optNonBlank("wifi24Security")
            val security5Val = optNonBlank("wifi5Security")

            // Sanity filter: never accept a 2.4GHz channel (1..14) as a 5GHz channel!
            fun isValid5gChannel(ch: String?): Boolean {
                if (ch.isNullOrBlank()) return false
                val n = ch.trim().toIntOrNull() ?: return true // e.g. "Auto"
                return n == 0 || n >= 36
            }

            // Only apply page-level scalar fallbacks when the page explicitly targets a single band
            val allow24Scalar = pageBand == "2.4GHz" || (pageBand == null && ssid24 != null && ssid5 == null)
            val allow5Scalar = pageBand == "5GHz" || (pageBand == null && ssid5 != null && ssid24 == null)

            val bandsMap = _liveWifiBands.value.associateBy { it.bandLabel }.toMutableMap()
            if (ssid24 != null || pageBand == "2.4GHz" || hidden24Flag != null || channel24Val != null || security24Val != null) {
                val existing = bandsMap["2.4GHz"]
                bandsMap["2.4GHz"] = LiveWifiBand(
                    bandLabel = "2.4GHz",
                    ssid = ssid24 ?: existing?.ssid,
                    enabled = enabled24Flag ?: (if (allow24Scalar) enabledFlag else null) ?: existing?.enabled,
                    hidden = hidden24Flag ?: (if (allow24Scalar) hiddenFlag else null) ?: existing?.hidden,
                    channel = channel24Val ?: (if (allow24Scalar) channelVal else null) ?: existing?.channel,
                    securityMode = security24Val ?: (if (allow24Scalar) securityVal else null) ?: existing?.securityMode
                )
            }
            if (ssid5 != null || pageBand == "5GHz" || hidden5Flag != null || channel5Val != null || security5Val != null) {
                val existing = bandsMap["5GHz"]
                val cand5Ch = (channel5Val ?: (if (allow5Scalar) channelVal else null))?.takeIf { isValid5gChannel(it) }
                val existing5Ch = existing?.channel?.takeIf { isValid5gChannel(it) }
                bandsMap["5GHz"] = LiveWifiBand(
                    bandLabel = "5GHz",
                    ssid = ssid5 ?: existing?.ssid,
                    enabled = enabled5Flag ?: (if (allow5Scalar) enabledFlag else null) ?: existing?.enabled,
                    hidden = hidden5Flag ?: (if (allow5Scalar) hiddenFlag else null) ?: existing?.hidden,
                    channel = cand5Ch ?: existing5Ch,
                    securityMode = security5Val ?: (if (allow5Scalar) securityVal else null) ?: existing?.securityMode
                )
            }
            if (bandsMap.isNotEmpty()) {
                _liveWifiBands.value = bandsMap.values.sortedBy { it.bandLabel }
            }

            obj.optJSONArray("wifiDiag")?.let { arr ->
                if (arr.length() > 0) {
                    val diagStr = (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }.joinToString(" | ")
                    if (diagStr.isNotBlank()) {
                        logMessage("تشخيص Wi-Fi: $diagStr")
                    }
                }
            }

            logMessage("تم تحديث القراءات الحقيقية من الراوتر (${updatedInfo.extractionNote})")
        } catch (e: Exception) {
            logMessage("تنبيه أثناء تحليل بيانات الراوتر: ${e.localizedMessage}")
        }
    }

    /**
     * Updates connected devices with strict empty-vs-failure distinction.
     * - When pageFound == true && parseError == null: replaces cached list (even if empty!).
     * - On parse/fetch failure: keeps cached list and marks it stale.
     */
    fun applyConnectedDevicesExtraction(
        devices: List<ConnectedDevice>,
        pageFound: Boolean,
        parseError: String?
    ) {
        if (!pageFound || !parseError.isNullOrBlank()) {
            markDevicesStale(parseError ?: "تعذر العثور على صفحة الأجهزة المتصلة في الراوتر")
            logMessage("تعذر تحديث الأجهزة (بيانات محفوظة قديمة): ${parseError ?: "page_not_found"}")
            return
        }
        val deduped = devices
            .groupBy { RouterSecurityHelper.normalizeMac(it.macAddress) }
            .map { (normMac, entries) ->
                val best = entries.firstOrNull { it.isActive } ?: entries.first()
                best.copy(id = normMac, macAddress = normMac)
            }
            .sortedWith(compareByDescending<ConnectedDevice> { it.isActive }.thenBy { it.name.lowercase() })
        _connectedDevices.value = deduped
        _devicesIsStale.value = false
        _devicesErrorMessage.value = null
        val activeCount = deduped.count { it.isActive }
        logMessage("تم تحديث جدول الأجهزة المتصلة فعليًا: $activeCount متصل الآن من إجمالي ${deduped.size}")
    }

    /**
     * Parses strict MAC Filter page JSON.
     * - If pageFound && parseError == null: replaces rules list even when EMPTY (so deleting the last rule clears the UI!).
     * - Otherwise: preserves cached rules and marks them stale with the real error message.
     */
    fun applyMacFilterExtraction(rawJson: String?): MacFilterState {
        if (rawJson.isNullOrBlank() || rawJson == "null") {
            markMacFilterStale("لم تُرجع صفحة MAC Filter أي استجابة")
            return _macFilterState.value
        }
        return try {
            val cleaned = if (rawJson.startsWith("\"") && rawJson.endsWith("\"")) {
                org.json.JSONTokener(rawJson).nextValue()?.toString() ?: ""
            } else rawJson
            val obj = JSONObject(cleaned)
            val pageFound = obj.optBoolean("pageFound", false)
            val parseError = obj.optString("parseError", "").takeIf { it.isNotBlank() && it != "null" }

            if (!pageFound || parseError != null) {
                val err = parseError ?: "صفحة فلترة MAC غير موجودة أو لم يكتمل تحميلها"
                markMacFilterStale(err)
                logMessage("تعذر تحليل MAC Filter (تُحفظ القائمة القديمة كمؤقتة): $err")
                return _macFilterState.value
            }

            fun parseMode(raw: String?): MacFilterMode = when (raw?.trim()?.lowercase()) {
                "blacklist", "deny", "forbid", "reject", "block" -> MacFilterMode.BLACKLIST
                "whitelist", "allow", "permit", "accept" -> MacFilterMode.WHITELIST
                "unsupported" -> MacFilterMode.UNSUPPORTED
                else -> MacFilterMode.UNKNOWN
            }

            val parsedRules = mutableListOf<MacFilterRule>()
            val rulesArr = obj.optJSONArray("rules")
            if (rulesArr != null) {
                for (i in 0 until rulesArr.length()) {
                    val r = rulesArr.optJSONObject(i) ?: continue
                    val rawMac = r.optString("mac").trim()
                    if (RouterSecurityHelper.isValidMacAddress(rawMac)) {
                        val normMac = RouterSecurityHelper.normalizeMac(rawMac)
                        val rowIdx = if (r.has("rowIndex") && !r.isNull("rowIndex")) r.optInt("rowIndex") else null
                        parsedRules.add(
                            MacFilterRule(
                                macAddress = normMac,
                                label = r.optString("label").trim(),
                                rowIndex = rowIdx
                            )
                        )
                    }
                }
            }

            val supported = mutableListOf<MacFilterMode>()
            val supArr = obj.optJSONArray("supportedModes")
            if (supArr != null) {
                for (i in 0 until supArr.length()) {
                    val m = parseMode(supArr.optString(i))
                    if ((m == MacFilterMode.BLACKLIST || m == MacFilterMode.WHITELIST) && m !in supported) {
                        supported.add(m)
                    }
                }
            }

            val currentMode = parseMode(obj.optString("currentMode", ""))
            val rawModeLabel = obj.optString("rawModeLabel", "").takeIf { it.isNotBlank() && it != "null" }
            val enabledVal = if (obj.has("enabled") && !obj.isNull("enabled")) obj.optBoolean("enabled") else null

            val newState = MacFilterState(
                pageFound = true,
                isStale = false,
                errorMessage = null,
                enabled = enabledVal,
                currentMode = currentMode,
                rawModeLabel = rawModeLabel,
                supportedModes = supported,
                rules = parsedRules.distinctBy { it.macAddress },
                lastUpdatedAt = timestampNow()
            )
            _macFilterState.value = newState
            _macFilterRules.value = newState.rules
            logMessage("تم قراءة MAC Filter فعليًا: enabled=$enabledVal mode=${currentMode.name} supported=${supported.map { it.name }} rules=${newState.rules.size}")
            newState
        } catch (e: Exception) {
            markMacFilterStale("خطأ تحليل MAC Filter: ${e.localizedMessage ?: "غير معروف"}")
            _macFilterState.value
        }
    }

    fun markDnsDhcpStale(reason: String) {
        _dnsDhcpConfig.value = _dnsDhcpConfig.value.copy(
            isStale = true,
            errorMessage = reason
        )
    }

    /**
     * Parses real DNS & DHCP configuration extracted from dhcp2.asp / lanaddress.asp.
     */
    fun applyDnsDhcpExtraction(rawJson: String?, sourcePath: String? = null): DnsDhcpConfig {
        if (rawJson.isNullOrBlank() || rawJson == "null") {
            markDnsDhcpStale("لم تُرجع صفحة DHCP/DNS أي بيانات")
            return _dnsDhcpConfig.value
        }
        return try {
            val cleaned = if (rawJson.startsWith("\"") && rawJson.endsWith("\"")) {
                org.json.JSONTokener(rawJson).nextValue()?.toString() ?: ""
            } else rawJson
            val obj = JSONObject(cleaned)
            val pageFound = obj.optBoolean("pageFound", false)
            val parseError = obj.optString("parseError", "").takeIf { it.isNotBlank() && it != "null" }
            if (!pageFound || parseError != null) {
                val err = parseError ?: "صفحة إعدادات DHCP/DNS غير موجودة في هذا الإصدار"
                markDnsDhcpStale(err)
                return _dnsDhcpConfig.value
            }
            fun optClean(key: String): String? =
                obj.optString(key, "").trim().takeIf { it.isNotBlank() && it != "null" && it != "undefined" }

            val prev = _dnsDhcpConfig.value
            val enabledVal = if (obj.has("dhcpEnabled") && !obj.isNull("dhcpEnabled")) obj.optBoolean("dhcpEnabled") else prev.dhcpEnabled
            val updated = DnsDhcpConfig(
                pageFound = true,
                isStale = false,
                sourcePath = sourcePath ?: optClean("pageUrl") ?: prev.sourcePath,
                errorMessage = null,
                lanIp = optClean("lanIp") ?: prev.lanIp,
                subnetMask = optClean("subnetMask") ?: prev.subnetMask,
                dhcpEnabled = enabledVal,
                startIp = optClean("startIp") ?: prev.startIp,
                endIp = optClean("endIp") ?: prev.endIp,
                leaseTime = optClean("leaseTime") ?: prev.leaseTime,
                primaryDns = optClean("primaryDns") ?: prev.primaryDns,
                secondaryDns = optClean("secondaryDns") ?: prev.secondaryDns,
                dnsSupported = obj.optBoolean("dnsSupported", false) || prev.dnsSupported,
                dhcpSupported = obj.optBoolean("dhcpSupported", false) || prev.dhcpSupported,
                lastUpdatedAt = timestampNow()
            )
            _dnsDhcpConfig.value = updated
            logMessage(
                "تمت قراءة DHCP/DNS فعليًا: enabled=${updated.dhcpEnabled} pool=${updated.startIp ?: "-"}-${updated.endIp ?: "-"} dns=${updated.primaryDns ?: "-"}/${updated.secondaryDns ?: "-"}"
            )
            updated
        } catch (e: Exception) {
            markDnsDhcpStale("خطأ تحليل DHCP/DNS: ${e.localizedMessage ?: "غير معروف"}")
            _dnsDhcpConfig.value
        }
    }

    /**
     * Real Ping utility with strict input sanitization, bounded ICMP timeout,
     * and Wi-Fi-bound TCP handshake latency fallback when SELinux/OEM blocks /system/bin/ping.
     */
    suspend fun runRealPing(targetHost: String): PingResult = withContext(Dispatchers.IO) {
        val cleanHost = targetHost.trim()
        if (!RouterSecurityHelper.isValidPingTarget(cleanHost)) {
            return@withContext PingResult(
                target = cleanHost,
                reachable = false,
                methodLabel = "تحقق الإدخال",
                sent = 0,
                received = 0,
                lossPercent = 100,
                summaryText = "أدخل عنوان IP أو اسم نطاق صحيح بدون رموز أو مسافات.",
                rawOutput = ""
            )
        }
        logMessage("تنفيذ اختبار Ping حقيقي إلى $cleanHost...")

        var resolvedIp: String? = null
        try {
            resolvedIp = InetAddress.getByName(cleanHost).hostAddress
        } catch (e: Exception) {
            logMessage("تعذر حل اسم النطاق $cleanHost: ${e.localizedMessage}")
        }

        val icmpResult = runIcmpPing(cleanHost, resolvedIp)
        if (icmpResult != null && (icmpResult.received > 0 || icmpResult.rawOutput.contains("packets transmitted"))) {
            // If ICMP got 0 replies on Android Wi-Fi (some routers/OEMs block ICMP), verify via real TCP handshake before declaring unreachable
            if (icmpResult.received == 0) {
                val tcpCheck = runTcpPingFallback(cleanHost, resolvedIp)
                if (tcpCheck.reachable) {
                    logMessage("انتهى فحص Ping إلى $cleanHost عبر ${tcpCheck.methodLabel}: ${tcpCheck.summaryText}")
                    return@withContext tcpCheck
                }
            }
            logMessage("انتهى فحص Ping إلى $cleanHost عبر ${icmpResult.methodLabel}: ${icmpResult.summaryText}")
            return@withContext icmpResult
        }

        val tcpResult = runTcpPingFallback(cleanHost, resolvedIp)
        logMessage("انتهى فحص Ping إلى $cleanHost عبر ${tcpResult.methodLabel}: ${tcpResult.summaryText}")
        return@withContext tcpResult
    }

    private fun runIcmpPing(cleanHost: String, resolvedIp: String?): PingResult? {
        var process: Process? = null
        return try {
            process = ProcessBuilder("/system/bin/ping", "-c", "4", "-W", "2", cleanHost)
                .redirectErrorStream(true)
                .start()
            val outBuilder = StringBuilder()
            val readerThread = Thread {
                try {
                    process.inputStream.bufferedReader().use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null && outBuilder.length < 4096) {
                            outBuilder.appendLine(line)
                        }
                    }
                } catch (_: Exception) {
                }
            }
            readerThread.start()
            val finished = process.waitFor(10, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
            }
            readerThread.join(500)
            val raw = outBuilder.toString().trim()
            if (raw.isBlank() || raw.contains("not permitted", true) || raw.contains("permission denied", true)) {
                null
            } else {
                parseIcmpPingOutput(cleanHost, resolvedIp, raw)
            }
        } catch (e: Exception) {
            logMessage("تعذر تنفيذ أمر ping المباشر، يتم التبديل إلى فحص TCP: ${e.localizedMessage}")
            null
        } finally {
            try {
                process?.destroy()
            } catch (_: Exception) {
            }
        }
    }

    internal fun parseIcmpPingOutput(target: String, resolvedIp: String?, rawOutput: String): PingResult {
        val statsMatch = Regex("(\\d+)\\s+packets transmitted,\\s*(\\d+)\\s+(?:packets\\s+)?received.*?(?:(\\d+(?:\\.\\d+)?)%\\s+packet loss)?", RegexOption.IGNORE_CASE)
            .find(rawOutput)
        val rttMatch = Regex("min/avg/max(?:/mdev)?\\s*=\\s*([\\d.]+)/([\\d.]+)/([\\d.]+)", RegexOption.IGNORE_CASE)
            .find(rawOutput)
        val perPacketTimes = Regex("time[=<]([\\d.]+)\\s*ms", RegexOption.IGNORE_CASE)
            .findAll(rawOutput)
            .mapNotNull { it.groupValues[1].toDoubleOrNull() }
            .toList()

        val sent = statsMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: if (perPacketTimes.isNotEmpty()) perPacketTimes.size else 4
        val received = statsMatch?.groupValues?.getOrNull(2)?.toIntOrNull() ?: perPacketTimes.size
        val loss = statsMatch?.groupValues?.getOrNull(3)?.toDoubleOrNull()?.roundToInt()
            ?: if (sent > 0) (((sent - received) * 100.0) / sent).roundToInt() else 100
        val minMs = rttMatch?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: perPacketTimes.minOrNull()
        val avgMs = rttMatch?.groupValues?.getOrNull(2)?.toDoubleOrNull() ?: perPacketTimes.takeIf { it.isNotEmpty() }?.average()
        val maxMs = rttMatch?.groupValues?.getOrNull(3)?.toDoubleOrNull() ?: perPacketTimes.maxOrNull()
        val ipFromPing = resolvedIp ?: Regex("\\((\\d{1,3}(?:\\.\\d{1,3}){3})\\)").find(rawOutput)?.groupValues?.getOrNull(1)
        val reachable = received > 0
        val summary = if (reachable && avgMs != null) {
            "متاح • استلام $received/$sent • فقد $loss% • المتوسط ${String.format(Locale.US, "%.1f", avgMs)}ms"
        } else {
            "غير مستجيب • استلام $received/$sent • فقد $loss%"
        }
        return PingResult(
            target = target,
            resolvedIp = ipFromPing,
            reachable = reachable,
            methodLabel = "ICMP Ping",
            sent = sent,
            received = received,
            lossPercent = loss.coerceIn(0, 100),
            minMs = minMs,
            avgMs = avgMs,
            maxMs = maxMs,
            summaryText = summary,
            rawOutput = rawOutput
        )
    }

    private fun runTcpPingFallback(cleanHost: String, resolvedIp: String?): PingResult {
        val targetIp = resolvedIp ?: cleanHost
        val isLan = RouterSecurityHelper.isValidPrivateLanIp(targetIp)
        val ports = if (isLan) listOf(443, 80, 53) else listOf(443, 53, 80)
        val factory = wifiNetwork?.socketFactory
        val activePort = ports.firstOrNull { port ->
            val socket = try { factory?.createSocket() ?: Socket() } catch (_: Exception) { Socket() }
            try {
                socket.connect(InetSocketAddress(targetIp, port), 1500)
                true
            } catch (_: Exception) {
                false
            } finally {
                try { socket.close() } catch (_: Exception) {}
            }
        }

        if (activePort == null) {
            return PingResult(
                target = cleanHost,
                resolvedIp = resolvedIp,
                reachable = false,
                methodLabel = "فحص TCP (منافذ ${ports.joinToString("/")})",
                sent = 4,
                received = 0,
                lossPercent = 100,
                summaryText = if (resolvedIp == null) "تعذر العثور على عنوان IP للنطاق $cleanHost." else "غير مستجيب عبر ICMP أو منافذ TCP (${ports.joinToString("/")}).",
                rawOutput = "تعذر الاتصال بـ $targetIp خلال مهلة 1500ms لكل منفذ."
            )
        }

        val samples = mutableListOf<Double>()
        val lines = mutableListOf<String>()
        val count = 4
        for (i in 1..count) {
            val socket = try { factory?.createSocket() ?: Socket() } catch (_: Exception) { Socket() }
            val startNs = System.nanoTime()
            try {
                socket.connect(InetSocketAddress(targetIp, activePort), 2000)
                val rttMs = (System.nanoTime() - startNs) / 1_000_000.0
                samples.add(rttMs)
                lines.add("الطلب #$i إلى $targetIp:$activePort — زمن الاستجابة ${String.format(Locale.US, "%.1f", rttMs)} ms")
            } catch (_: Exception) {
                lines.add("الطلب #$i إلى $targetIp:$activePort — انتهت المهلة")
            } finally {
                try { socket.close() } catch (_: Exception) {}
            }
        }
        val received = samples.size
        val loss = (((count - received) * 100.0) / count).roundToInt()
        val minMs = samples.minOrNull()
        val avgMs = samples.takeIf { it.isNotEmpty() }?.average()
        val maxMs = samples.maxOrNull()
        val summary = if (received > 0 && avgMs != null) {
            "متاح • استلام $received/$count • فقد $loss% • المتوسط ${String.format(Locale.US, "%.1f", avgMs)}ms"
        } else {
            "غير مستجيب • استلام $received/$count • فقد $loss%"
        }
        return PingResult(
            target = cleanHost,
            resolvedIp = resolvedIp,
            reachable = received > 0,
            methodLabel = "TCP Ping (منفذ $activePort)",
            sent = count,
            received = received,
            lossPercent = loss.coerceIn(0, 100),
            minMs = minMs,
            avgMs = avgMs,
            maxMs = maxMs,
            summaryText = summary,
            rawOutput = lines.joinToString("\n")
        )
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

    fun upsertDeviceSchedule(schedule: DeviceSchedule) {
        val normalized = if (schedule.isAllDevices) {
            schedule.copy(
                macAddress = DeviceSchedule.ALL_DEVICES_MAC,
                deviceName = schedule.deviceName.ifBlank { "كل الأجهزة" }
            )
        } else {
            val normMac = RouterSecurityHelper.normalizeMac(schedule.macAddress)
            if (!RouterSecurityHelper.isValidMacAddress(normMac)) return
            schedule.copy(macAddress = normMac)
        }
        val current = _deviceSchedules.value.toMutableList()
        val idx = current.indexOfFirst {
            it.id == normalized.id ||
                (!normalized.isAllDevices && !it.isAllDevices && RouterSecurityHelper.normalizeMac(it.macAddress) == normalized.macAddress)
        }
        if (idx >= 0) current[idx] = normalized else current.add(normalized)
        _deviceSchedules.value = current
        deviceScheduleStore.saveAll(current)
        logMessage("تم حفظ موعد الرقابة الأبوية: ${normalized.deviceName} (${DeviceScheduleEvaluator.windowDescriptionAr(normalized)})")
    }

    fun deleteDeviceSchedule(scheduleId: String) {
        val updated = _deviceSchedules.value.filterNot { it.id == scheduleId }
        _deviceSchedules.value = updated
        deviceScheduleStore.saveAll(updated)
        logMessage("تم حذف موعد الرقابة الأبوية")
    }

    fun toggleDeviceSchedule(scheduleId: String, enabled: Boolean) {
        val updated = _deviceSchedules.value.map {
            if (it.id == scheduleId) it.copy(enabled = enabled) else it
        }
        _deviceSchedules.value = updated
        deviceScheduleStore.saveAll(updated)
    }

    fun recordScheduleExecution(scheduleId: String, action: String, statusMessage: String) {
        val ts = timestampNow()
        val updated = _deviceSchedules.value.map {
            if (it.id == scheduleId) {
                it.copy(
                    lastAction = action,
                    lastExecutedAt = ts,
                    lastStatusMessage = statusMessage
                )
            } else it
        }
        _deviceSchedules.value = updated
        deviceScheduleStore.saveAll(updated)
    }

    fun recordScheduleRouterSync(scheduleId: String, note: String) {
        val ts = timestampNow()
        val updated = _deviceSchedules.value.map {
            if (it.id == scheduleId) {
                it.copy(
                    routerSyncedAt = ts,
                    routerSyncNote = note
                )
            } else it
        }
        _deviceSchedules.value = updated
        deviceScheduleStore.saveAll(updated)
    }

    fun setParentalControlProbeState(state: ParentalControlProbeState) {
        _parentalControlStatus.value = state
    }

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
        _devicesIsStale.value = false
        _devicesErrorMessage.value = null
        _liveWifiBands.value = emptyList()
        _macFilterRules.value = emptyList()
        _macFilterState.value = MacFilterState()
        _dnsDhcpConfig.value = DnsDhcpConfig()
        _pendingDeviceMac.value = null
        _capturedNetworkEvents.value = emptyList()
        _rebootProgress.value = RebootProgress()
        _lastSyncDurationMs.value = null
        _actionStatus.value = RouterActionStatus()
        _activeBaseUrl.value = null
        _probeResult.value = null
        _authState.value = RouterAuthState.LoggedOut
        logMessage("تم تسجيل الخروج ومسح جلسة الراوتر بالكامل")
    }
}
