package com.example.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.provider.Settings
import android.webkit.CookieManager
import android.webkit.JsResult
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.router.HuaweiJsScripts
import com.example.router.RouterAuthState
import com.example.router.RouterManager
import com.example.router.RouterPageTarget
import com.example.router.RouterSecurityHelper
import com.example.router.SslErrorPrompt
import com.example.ui.theme.StatusOffline
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.WEPurple
import com.example.ui.theme.WEPurpleDark
import com.example.ui.theme.WEPurpleLight
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Real Login Screen for WE Egypt Huawei DN8245V-56.
 * Performs actual Wi-Fi detection, gateway TCP reachability checks, SSL validation with explicit
 * user consent for local self-signed certificates, and real authentication against the router web UI.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginScreen(
    routerManager: RouterManager,
    onAuthenticated: () -> Unit,
    onOpenManualConsole: (String, RouterPageTarget) -> Unit,
    onShowDebug: () -> Unit
) {
    val snapshot by routerManager.networkSnapshot.collectAsState()
    val detectedGateway by routerManager.gatewayIp.collectAsState()
    val authState by routerManager.authState.collectAsState()
    val probeResult by routerManager.probeResult.collectAsState()

    val saved = remember { routerManager.loadCredentials() }
    var gatewayInput by remember { mutableStateOf(saved.host.ifBlank { detectedGateway }) }
    var usernameInput by remember { mutableStateOf(saved.username.ifBlank { "admin" }) }
    var passwordInput by remember { mutableStateOf(saved.password) }
    var rememberCredentials by remember { mutableStateOf(saved.rememberEnabled) }
    var passwordVisible by remember { mutableStateOf(false) }
    var hasSavedCreds by remember { mutableStateOf(saved.rememberEnabled && saved.password.isNotEmpty()) }

    var pendingSslError by remember { mutableStateOf<SslErrorPrompt?>(null) }
    var authWebView by remember { mutableStateOf<WebView?>(null) }
    var loginAttemptUrl by remember { mutableStateOf<String?>(null) }
    var triedHttpFallback by remember { mutableStateOf(false) }
    var submittedOnce by remember { mutableStateOf(false) }
    var isConnecting by remember { mutableStateOf(false) }
    var attemptNonce by remember { mutableIntStateOf(0) }
    var lastJsAlert by remember { mutableStateOf<String?>(null) }
    var submitPollingStarted by remember { mutableStateOf(false) }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()

    var pendingActionAfterPerm by remember { mutableStateOf<(() -> Unit)?>(null) }
    var permissionDeniedOnce by remember { mutableStateOf(false) }

    val localNetworkPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        routerManager.refreshLocalNetworkSnapshot()
        if (granted) {
            permissionDeniedOnce = false
            routerManager.logMessage("تم منح إذن الوصول إلى الشبكة المحلية بنجاح")
            val pending = pendingActionAfterPerm
            pendingActionAfterPerm = null
            pending?.invoke()
        } else {
            permissionDeniedOnce = true
            pendingActionAfterPerm = null
            isConnecting = false
            routerManager.setAuthState(
                RouterAuthState.Error(
                    "يجب السماح بإذن «الشبكة المحلية / الأجهزة القريبة» حتى يتمكن التطبيق من الوصول إلى راوتر WE على أندرويد 17."
                )
            )
            routerManager.logMessage("رفض المستخدم إذن ACCESS_LOCAL_NETWORK")
        }
    }

    fun openAppSettings() {
        try {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)
            )
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    fun ensureLocalNetworkPermissionThen(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= 37 && !routerManager.hasLocalNetworkPermission()) {
            pendingActionAfterPerm = action
            localNetworkPermissionLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        } else {
            action()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                routerManager.refreshLocalNetworkSnapshot()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(detectedGateway) {
        if (!isConnecting && gatewayInput.isBlank()) {
            gatewayInput = detectedGateway
        }
    }

    // 25-second timeout guard for the real router login handshake
    LaunchedEffect(attemptNonce, isConnecting) {
        if (isConnecting && attemptNonce > 0) {
            val startNonce = attemptNonce
            delay(25_000)
            if (isConnecting && attemptNonce == startNonce && pendingSslError == null) {
                isConnecting = false
                loginAttemptUrl = null
                routerManager.setAuthState(
                    RouterAuthState.Error(
                        message = "انتهت مهلة الاتصال بالراوتر (25 ثانية). تأكد من الاتصال بنفس شبكة الواي فاي وصحة كلمة المرور، أو افتح صفحة الراوتر يدويًا.",
                        canRetryWithHttp = !triedHttpFallback
                    )
                )
                routerManager.logMessage("انتهت مهلة محاولة تسجيل الدخول التلقائية (25s)")
            }
        }
    }

    fun parseJsonObj(raw: String?): JSONObject {
        if (raw.isNullOrBlank() || raw == "null") return JSONObject()
        return try {
            val text = if (raw.startsWith("\"")) {
                JSONTokener(raw).nextValue()?.toString() ?: "{}"
            } else raw
            JSONObject(text)
        } catch (_: Exception) {
            JSONObject()
        }
    }

    fun resolveOrigin(url: String?, fallbackBase: String): String {
        return try {
            val uri = Uri.parse(url ?: return fallbackBase)
            val scheme = uri.scheme?.lowercase()
            val authority = uri.authority
            if ((scheme == "http" || scheme == "https") && !authority.isNullOrBlank()) {
                "$scheme://$authority"
            } else fallbackBase
        } catch (_: Exception) {
            fallbackBase
        }
    }

    fun completeAuthentication(wv: WebView, host: String, resolvedBase: String) {
        try {
            CookieManager.getInstance().flush()
        } catch (_: Exception) {
        }
        routerManager.logMessage("تم التحقق من نجاح تسجيل الدخول للراوتر ($resolvedBase)")
        if (rememberCredentials) {
            routerManager.saveCredentials(host, usernameInput, passwordInput)
            hasSavedCreds = true
        }
        wv.evaluateJavascript(HuaweiJsScripts.EXTRACT_LIVE_DATA_JS) { dataRaw ->
            routerManager.applyExtractedRouterJson(dataRaw)
            isConnecting = false
            submitPollingStarted = false
            loginAttemptUrl = null
            routerManager.setAuthState(
                RouterAuthState.Authenticated(
                    gatewayIp = host,
                    baseUrl = resolvedBase,
                    username = usernameInput.trim()
                )
            )
            onAuthenticated()
        }
    }

    fun stopWithLoginError(message: String) {
        isConnecting = false
        submitPollingStarted = false
        loginAttemptUrl = null
        routerManager.setAuthState(RouterAuthState.Error(message))
    }

    // Helper: inspect the current WebView page after load or poll
    fun inspectAuthPage(wv: WebView, host: String, baseUrl: String) {
        if (!isConnecting) return
        wv.evaluateJavascript(HuaweiJsScripts.DETECT_PAGE_STATE_JS) { raw ->
            if (!isConnecting) return@evaluateJavascript
            try {
                val obj = parseJsonObj(raw)
                val status = obj.optString("status", "unknown")
                val errText = obj.optString("errorText", "").trim()
                val hasCaptcha = obj.optBoolean("hasCaptcha", false)
                val pageUrl = obj.optString("url", "")
                val pageTitle = obj.optString("title", "").trim()
                val origin = resolveOrigin(pageUrl.ifBlank { null }, baseUrl)
                val alertMsg = lastJsAlert?.trim().orEmpty()

                when {
                    status == "authenticated" -> {
                        completeAuthentication(wv, host, origin)
                    }

                    alertMsg.isNotBlank() && submittedOnce -> {
                        routerManager.logMessage("رسالة تنبيه من الراوتر: $alertMsg")
                        stopWithLoginError("رسالة من الراوتر: $alertMsg")
                    }

                    hasCaptcha -> {
                        routerManager.logMessage("تم اكتشاف رمز تحقق (Captcha) في صفحة دخول الراوتر")
                        stopWithLoginError("صفحة الراوتر تعرض رمز تحقق (Captcha). اضغط «فتح صفحة الراوتر مباشرة» لإدخال الرمز يدويًا.")
                    }

                    submittedOnce && errText.isNotBlank() -> {
                        routerManager.logMessage("رفض الراوتر بيانات الدخول: $errText")
                        stopWithLoginError("فشل تسجيل الدخول: $errText")
                    }

                    status == "login" && !submittedOnce -> {
                        submittedOnce = true
                        routerManager.setAuthState(RouterAuthState.SubmittingCredentials(host))
                        routerManager.logMessage("تم اكتشاف صفحة دخول الراوتر (${pageTitle.ifBlank { origin }})، جارِ الإرسال بأمان...")
                        val js = HuaweiJsScripts.buildLoginScript(usernameInput.trim(), passwordInput, autoSubmit = true)
                        wv.evaluateJavascript(js) { submitRaw ->
                            val sr = parseJsonObj(submitRaw)
                            val filled = sr.optBoolean("filled", false)
                            val submitted = sr.optBoolean("submitted", false)
                            val capFromSubmit = sr.optBoolean("hasCaptcha", false)
                            val reason = sr.optString("reason", "")
                            val method = sr.optString("method", "")
                            routerManager.logMessage("نتيجة الإرسال: filled=$filled submitted=$submitted method=$method reason=$reason")

                            if (capFromSubmit) {
                                stopWithLoginError("صفحة الراوتر تعرض رمز تحقق (Captcha). اضغط «فتح صفحة الراوتر مباشرة» لإدخال الرمز يدويًا.")
                                return@evaluateJavascript
                            }
                            if (!filled) {
                                stopWithLoginError("تعذر العثور على حقول تسجيل الدخول في صفحة الراوتر (${pageTitle.ifBlank { reason }}). اضغط «فتح صفحة الراوتر مباشرة» لتسجيل الدخول يدويًا.")
                                return@evaluateJavascript
                            }
                            if (!submitted) {
                                stopWithLoginError("تم ملء البيانات ولكن تعذر الضغط على زر الدخول تلقائيًا. اضغط «فتح صفحة الراوتر مباشرة».")
                                return@evaluateJavascript
                            }

                            if (!submitPollingStarted) {
                                submitPollingStarted = true
                                val currentNonce = attemptNonce
                                coroutineScope.launch {
                                    // Poll cleanly up to ~10 seconds without aborting on intermediate redirects
                                    var finalized = false
                                    for (attempt in 1..8) {
                                        delay(1250)
                                        if (!isConnecting || attemptNonce != currentNonce) {
                                            finalized = true
                                            break
                                        }
                                        val alertNow = lastJsAlert?.trim().orEmpty()
                                        if (alertNow.isNotBlank()) {
                                            routerManager.logMessage("رسالة تنبيه من الراوتر: $alertNow")
                                            stopWithLoginError("رسالة من الراوتر: $alertNow")
                                            finalized = true
                                            break
                                        }
                                        wv.evaluateJavascript(HuaweiJsScripts.DETECT_PAGE_STATE_JS) { pollRaw ->
                                            if (!isConnecting || attemptNonce != currentNonce) return@evaluateJavascript
                                            val po = parseJsonObj(pollRaw)
                                            val pst = po.optString("status", "unknown")
                                            val per = po.optString("errorText", "").trim()
                                            val pcap = po.optBoolean("hasCaptcha", false)
                                            val purl = po.optString("url", "")
                                            when {
                                                pst == "authenticated" -> {
                                                    completeAuthentication(wv, host, resolveOrigin(purl.ifBlank { null }, baseUrl))
                                                }
                                                pcap -> {
                                                    stopWithLoginError("صفحة الراوتر تعرض رمز تحقق (Captcha). اضغط «فتح صفحة الراوتر مباشرة» لإدخال الرمز يدويًا.")
                                                }
                                                per.isNotBlank() -> {
                                                    routerManager.logMessage("رسالة خطأ من الراوتر: $per")
                                                    stopWithLoginError("فشل تسجيل الدخول: $per")
                                                }
                                            }
                                        }
                                    }
                                    if (!finalized && isConnecting && attemptNonce == currentNonce) {
                                        val suffix = if (pageTitle.isNotBlank()) " [$pageTitle]" else ""
                                        stopWithLoginError(
                                            "لم يؤكد الراوتر تسجيل الدخول بعد الإرسال. تحقق من صحة اسم المستخدم وكلمة المرور خلف الراوتر، أو اضغط «فتح صفحة الراوتر مباشرة» لإكمال الدخول.$suffix"
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Do NOT abort immediately on onPageFinished while submit polling is running!
                    submittedOnce && submitPollingStarted -> {
                        // Grace period managed by polling loop above
                    }
                }
            } catch (e: Exception) {
                routerManager.logMessage("خطأ أثناء فحص حالة تسجيل الدخول: ${e.localizedMessage}")
            }
        }
    }

    fun startRealLogin(forceHttp: Boolean = false) {
        val host = gatewayInput.trim()
        if (!RouterSecurityHelper.isValidPrivateLanIp(host)) {
            routerManager.setAuthState(
                RouterAuthState.Error("يرجى إدخال عنوان شبكة محلية صحيح للراوتر (مثل 192.168.1.1)")
            )
            return
        }
        if (usernameInput.isBlank()) {
            routerManager.setAuthState(RouterAuthState.Error("يرجى إدخال اسم المستخدم"))
            return
        }
        if (passwordInput.isBlank()) {
            routerManager.setAuthState(RouterAuthState.Error("يرجى إدخال كلمة مرور صفحة الراوتر (مطبوعة على الملصق الخلفي)"))
            return
        }

        if (Build.VERSION.SDK_INT >= 37 && !routerManager.hasLocalNetworkPermission()) {
            ensureLocalNetworkPermissionThen { startRealLogin(forceHttp) }
            return
        }

        routerManager.updateGatewayIp(host)
        submittedOnce = false
        submitPollingStarted = false
        lastJsAlert = null
        triedHttpFallback = forceHttp
        isConnecting = true
        attemptNonce++
        routerManager.setAuthState(RouterAuthState.CheckingNetwork(host))

        coroutineScope.launch {
            val probe = routerManager.probeGateway(host)
            val snap = routerManager.networkSnapshot.value
            if (!snap.isWifiConnected) {
                isConnecting = false
                routerManager.setAuthState(
                    RouterAuthState.Error(
                        probe.errorMessage ?: "لا يوجد اتصال بشبكة واي فاي. اتصل براوتر WE ثم أعد المحاولة."
                    )
                )
                return@launch
            }
            if (snap.isVpnActive && probe.preferredUrl == null) {
                isConnecting = false
                routerManager.setAuthState(
                    RouterAuthState.Error(
                        probe.errorMessage ?: "تم اكتشاف VPN نشط يمنع الوصول للراوتر المحلي ($host)."
                    )
                )
                return@launch
            }

            // Do NOT hard-block login if raw TCP socket probe failed on a connected Wi-Fi network
            // (some OEM ROMs / Dual-SIM stacks block Java Socket probes while WebView works fine).
            val targetUrl = when {
                forceHttp && probe.altHttpReachable && !probe.httpReachable -> "http://$host:8080"
                forceHttp -> "http://$host"
                probe.preferredUrl != null -> probe.preferredUrl
                else -> {
                    routerManager.logMessage(
                        "لم ينجح فحص المنافذ المسبق (${probe.diagnosticDetail ?: "unknown"}) — يتم تجربة الاتصال المباشر عبر صفحة الراوتر..."
                    )
                    "https://$host"
                }
            }
            triedHttpFallback = targetUrl.startsWith("http://")
            routerManager.setAuthState(RouterAuthState.LoadingLoginPage(targetUrl))
            loginAttemptUrl = targetUrl
            authWebView?.loadUrl(targetUrl)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Hero Brand Card
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 560.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(
                            Brush.linearGradient(
                                colors = listOf(WEPurpleDark, WEPurple, WEPurpleLight)
                            )
                        )
                        .padding(24.dp)
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Router,
                                contentDescription = "شعار راوتر وي",
                                tint = Color.White,
                                modifier = Modifier.size(36.dp)
                            )
                        }
                        Text(
                            text = "راوتر وي",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White
                        )
                        Text(
                            text = "تحكم حقيقي ومباشر في Huawei DN8245V-56",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.88f),
                            textAlign = TextAlign.Center
                        )

                        // Live Wi-Fi status pill (LTR-isolated IP/speed so values never wrap or flip under RTL)
                        val pillColor = when {
                            snapshot.isVpnActive -> StatusWarning
                            snapshot.isWifiConnected -> StatusOnline
                            snapshot.isCellularOnly -> StatusWarning
                            else -> StatusOffline
                        }
                        val statusLabel = when {
                            snapshot.isVpnActive -> "VPN نشط"
                            snapshot.isWifiConnected -> "متصل بالواي فاي"
                            snapshot.isCellularOnly -> "بيانات الموبايل فقط"
                            else -> "غير متصل بالواي فاي"
                        }
                        Surface(
                            color = Color.Black.copy(alpha = 0.25f),
                            shape = RoundedCornerShape(50)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(pillColor)
                                )
                                Text(
                                    text = statusLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White,
                                    maxLines = 1,
                                    softWrap = false
                                )
                                if (snapshot.isWifiConnected) {
                                    Text(
                                        text = "\u2066${snapshot.localIp ?: "LAN"}\u2069",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White.copy(alpha = 0.9f),
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                    snapshot.wifiLinkSpeedMbps?.let { spd ->
                                        Text(
                                            text = "\u2066$spd Mbps\u2069",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White.copy(alpha = 0.8f),
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Real Login Form Card
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 560.dp),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "تسجيل الدخول للراوتر",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "يتصل مباشرة بصفحة إدارة الراوتر المحلية",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }

                        // Cellular-only / disconnected warning
                        AnimatedVisibility(visible = !snapshot.isWifiConnected) {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        Icons.Default.WifiOff,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                    Text(
                                        text = if (snapshot.isCellularOnly) {
                                            "أنت تستخدم بيانات الموبايل فقط. لن يعمل الاتصال بعنوان الراوتر المحلي إلا بعد الاتصال بشبكة الواي فاي."
                                        } else {
                                            "فعّل الواي فاي واتصل بشبكة راوتر WE قبل الضغط على اتصال."
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        textAlign = TextAlign.Start,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        // Active VPN warning
                        AnimatedVisibility(visible = snapshot.isWifiConnected && snapshot.isVpnActive) {
                            Surface(
                                color = StatusWarning.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        Icons.Default.VpnLock,
                                        contentDescription = null,
                                        tint = StatusWarning
                                    )
                                    Text(
                                        text = "تم اكتشاف اتصال VPN نشط. قد يمنع الوصول إلى صفحة الراوتر المحلية (192.168.1.1) — أوقفه مؤقتًا إن تعذر الاتصال.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        textAlign = TextAlign.Start,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        // Android 17 Local Network Permission Card
                        AnimatedVisibility(visible = !snapshot.hasLocalNetworkPermission) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.AdminPanelSettings,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            text = "مطلوب إذن الوصول للشبكة المحلية (أندرويد 17)",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                    Text(
                                        text = "يمنع نظام أندرويد 17 الوصول إلى عنوان الراوتر 192.168.1.1 بدون موافقتك على إذن الشبكة المحلية (الأجهزة القريبة).",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        textAlign = TextAlign.Start
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Button(
                                            onClick = {
                                                ensureLocalNetworkPermissionThen {}
                                            },
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                                .testTag("grant_local_network_button"),
                                            shape = RoundedCornerShape(10.dp)
                                        ) {
                                            Text("منح الإذن", fontWeight = FontWeight.Bold)
                                        }
                                        if (permissionDeniedOnce) {
                                            OutlinedButton(
                                                onClick = { openAppSettings() },
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .heightIn(min = 48.dp)
                                                    .testTag("open_app_settings_button"),
                                                shape = RoundedCornerShape(10.dp)
                                            ) {
                                                Text("إعدادات التطبيق")
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Gateway IP Field + Auto Detect
                        OutlinedTextField(
                            value = gatewayInput,
                            onValueChange = { gatewayInput = it.trim() },
                            label = { Text("عنوان IP للراوتر (Gateway)") },
                            placeholder = { Text("192.168.1.1") },
                            leadingIcon = { Icon(Icons.Default.Dns, contentDescription = null) },
                            trailingIcon = {
                                IconButton(
                                    onClick = {
                                        val refreshed = routerManager.refreshLocalNetworkSnapshot()
                                        gatewayInput = refreshed.gatewayIp
                                    },
                                    modifier = Modifier.testTag("detect_gateway_button")
                                ) {
                                    Icon(Icons.Default.MyLocation, contentDescription = "اكتشاف البوابة تلقائيًا")
                                }
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("gateway_ip_input"),
                            shape = RoundedCornerShape(14.dp)
                        )

                        // Username Field
                        OutlinedTextField(
                            value = usernameInput,
                            onValueChange = { usernameInput = it },
                            label = { Text("اسم المستخدم") },
                            placeholder = { Text("admin") },
                            leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("router_username_input"),
                            shape = RoundedCornerShape(14.dp)
                        )

                        // Password Field
                        OutlinedTextField(
                            value = passwordInput,
                            onValueChange = { passwordInput = it },
                            label = { Text("كلمة مرور صفحة الراوتر") },
                            placeholder = { Text("مطبوعة خلف الراوتر (Web Password)") },
                            leadingIcon = { Icon(Icons.Default.Key, contentDescription = null) },
                            trailingIcon = {
                                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                    Icon(
                                        imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = if (passwordVisible) "إخفاء كلمة المرور" else "إظهار كلمة المرور"
                                    )
                                }
                            },
                            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("router_password_input"),
                            shape = RoundedCornerShape(14.dp)
                        )

                        // Remember / Clear encrypted credentials
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Checkbox(
                                    checked = rememberCredentials,
                                    onCheckedChange = { rememberCredentials = it },
                                    modifier = Modifier.testTag("remember_credentials_checkbox")
                                )
                                Text(
                                    text = "حفظ بيانات الدخول مشفرة",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                            if (hasSavedCreds) {
                                TextButton(
                                    onClick = {
                                        routerManager.clearSavedCredentials()
                                        passwordInput = ""
                                        hasSavedCreds = false
                                        rememberCredentials = false
                                    },
                                    modifier = Modifier.testTag("clear_credentials_button")
                                ) {
                                    Text("مسح", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }

                        // Real status / error feedback
                        val statusBanner: Pair<String, Color>? = when (val st = authState) {
                            is RouterAuthState.CheckingNetwork ->
                                "جارِ فحص الاتصال بالشبكة والبوابة ${st.gatewayIp}..." to MaterialTheme.colorScheme.primary
                            is RouterAuthState.LoadingLoginPage ->
                                "تم العثور على الراوتر — جارِ تحميل صفحة الدخول (${st.url})..." to MaterialTheme.colorScheme.primary
                            is RouterAuthState.AwaitingSslConsent ->
                                "بانتظار موافقتك على شهادة الأمان المحلية للراوتر (${st.host})" to StatusWarning
                            is RouterAuthState.SubmittingCredentials ->
                                "جارِ التحقق من بيانات الدخول لدى الراوتر..." to MaterialTheme.colorScheme.primary
                            is RouterAuthState.Error ->
                                st.message to MaterialTheme.colorScheme.error
                            else -> null
                        }

                        if (statusBanner != null) {
                            Surface(
                                color = statusBanner.second.copy(alpha = 0.12f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    if (isConnecting) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = statusBanner.second
                                        )
                                    } else {
                                        Icon(
                                            Icons.Default.ErrorOutline,
                                            contentDescription = null,
                                            tint = statusBanner.second
                                        )
                                    }
                                    Text(
                                        text = statusBanner.first,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = statusBanner.second,
                                        textAlign = TextAlign.Start,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        // Primary Connect Button
                        Button(
                            onClick = { startRealLogin(forceHttp = false) },
                            enabled = !isConnecting,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("login_connect_button"),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                        ) {
                            if (isConnecting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = Color.White,
                                    strokeWidth = 2.5.dp
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text("جارِ الاتصال بالراوتر...", fontWeight = FontWeight.Bold)
                            } else {
                                Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("اتصال وتسجيل الدخول", fontWeight = FontWeight.Bold)
                            }
                        }

                        // Retry over HTTP if HTTPS failed
                        val currentErr = authState as? RouterAuthState.Error
                        if (currentErr?.canRetryWithHttp == true && !isConnecting) {
                            OutlinedButton(
                                onClick = { startRealLogin(forceHttp = true) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("إعادة المحاولة عبر HTTP")
                            }
                        }

                        // Open real router login page manually (for captcha / firmware variants)
                        OutlinedButton(
                            onClick = {
                                val host = gatewayInput.trim()
                                if (RouterSecurityHelper.isValidPrivateLanIp(host)) {
                                    ensureLocalNetworkPermissionThen {
                                        routerManager.updateGatewayIp(host)
                                        val url = probeResult?.preferredUrl ?: "http://$host"
                                        onOpenManualConsole(url, RouterPageTarget.HOME)
                                    }
                                } else {
                                    routerManager.setAuthState(
                                        RouterAuthState.Error("أدخل عنوان IP صحيح للراوتر أولًا (مثل 192.168.1.1)")
                                    )
                                }
                            },
                            enabled = !isConnecting,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("open_manual_router_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.OpenInBrowser, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("فتح صفحة الراوتر مباشرة")
                        }
                    }
                }

                // Helpful hint card for real WE users
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 560.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "أين أجد بيانات الدخول؟",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = "ستجد اسم المستخدم (عادةً admin) وكلمة مرور الدخول مطبوعة على الملصق خلف راوتر Huawei DN8245V-56. تُحفظ البيانات مشفرة داخل جهازك فقط ولا تغادر شبكتك المحلية.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Diagnostics link
                TextButton(
                    onClick = onShowDebug,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("login_debug_button")
                ) {
                    Icon(Icons.Default.BugReport, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("تفاصيل التشخيص والاتصال")
                }

                Spacer(modifier = Modifier.height(8.dp))
            }

            // Hidden real WebView session engine used ONLY for authenticating directly with the router
            if (loginAttemptUrl != null) {
                Box(
                    modifier = Modifier
                        .size(1.dp)
                        .alpha(0f)
                ) {
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                authWebView = this
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                settings.setGeolocationEnabled(false)
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.javaScriptCanOpenWindowsAutomatically = false
                                settings.loadsImagesAutomatically = true
                                try {
                                    CookieManager.getInstance().setAcceptCookie(true)
                                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                                } catch (_: Exception) {
                                }

                                webChromeClient = object : WebChromeClient() {
                                    override fun onJsAlert(
                                        view: WebView?,
                                        url: String?,
                                        message: String?,
                                        result: JsResult?
                                    ): Boolean {
                                        if (!message.isNullOrBlank()) {
                                            lastJsAlert = message.trim()
                                            routerManager.logMessage("تنبيه JS من الراوتر: ${message.trim()}")
                                        }
                                        result?.confirm()
                                        return true
                                    }

                                    override fun onJsConfirm(
                                        view: WebView?,
                                        url: String?,
                                        message: String?,
                                        result: JsResult?
                                    ): Boolean {
                                        if (!message.isNullOrBlank()) {
                                            lastJsAlert = message.trim()
                                            routerManager.logMessage("تأكيد JS من الراوتر: ${message.trim()}")
                                        }
                                        result?.confirm()
                                        return true
                                    }
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean {
                                        val uri: Uri = request?.url ?: return true
                                        val scheme = uri.scheme?.lowercase() ?: ""
                                        if (scheme != "http" && scheme != "https") return true
                                        return !RouterSecurityHelper.isTrustedLocalHost(
                                            uri.host,
                                            gatewayInput.trim()
                                        )
                                    }

                                    override fun onPageStarted(
                                        view: WebView?,
                                        url: String?,
                                        favicon: Bitmap?
                                    ) {
                                        super.onPageStarted(view, url, favicon)
                                        routerManager.logMessage("بدء تحميل صفحة الدخول: ${url ?: ""}")
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        if (view == null) return
                                        if (url.isNullOrBlank() || url.startsWith("chrome-error://") || url.startsWith("about:")) {
                                            return
                                        }
                                        val base = loginAttemptUrl ?: "http://${gatewayInput.trim()}"
                                        routerManager.logMessage("اكتمل تحميل صفحة الراوتر: $url")
                                        coroutineScope.launch {
                                            delay(600)
                                            inspectAuthPage(view, gatewayInput.trim(), base)
                                        }
                                    }

                                    override fun onReceivedSslError(
                                        view: WebView?,
                                        handler: SslErrorHandler?,
                                        error: SslError?
                                    ) {
                                        if (handler == null) return
                                        val failingUrl = error?.url ?: loginAttemptUrl ?: ""
                                        val parsedHost = Uri.parse(failingUrl).host ?: ""
                                        if (RouterSecurityHelper.isTrustedLocalHost(parsedHost, gatewayInput.trim())) {
                                            routerManager.setAuthState(
                                                RouterAuthState.AwaitingSslConsent(
                                                    host = parsedHost,
                                                    errorCode = error?.primaryError ?: SslError.SSL_UNTRUSTED,
                                                    url = failingUrl
                                                )
                                            )
                                            pendingSslError = SslErrorPrompt(
                                                primaryError = error?.primaryError ?: SslError.SSL_UNTRUSTED,
                                                url = failingUrl,
                                                host = parsedHost,
                                                handler = handler
                                            )
                                            routerManager.logMessage("تم رصد شهادة SSL محلية للراوتر على $parsedHost — بانتظار موافقة المستخدم")
                                        } else {
                                            handler.cancel()
                                            routerManager.logMessage("تم رفض شهادة SSL غير موثوقة على نطاق غير محلي")
                                        }
                                    }

                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?
                                    ) {
                                        super.onReceivedError(view, request, error)
                                        if (request?.isForMainFrame == true) {
                                            val desc = error?.description?.toString() ?: "خطأ غير معروف"
                                            routerManager.logMessage("خطأ في تحميل صفحة الدخول: $desc")
                                            if (desc.contains("LOCAL_NETWORK_PERMISSION", ignoreCase = true)) {
                                                isConnecting = false
                                                loginAttemptUrl = null
                                                routerManager.refreshLocalNetworkSnapshot()
                                                routerManager.setAuthState(
                                                    RouterAuthState.Error(
                                                        "يحتاج التطبيق إلى إذن الوصول للشبكة المحلية (أندرويد 17). اضغط «منح الإذن» بالأعلى أو فعّله من إعدادات التطبيق ثم أعد المحاولة."
                                                    )
                                                )
                                                return
                                            }
                                            if (!triedHttpFallback && loginAttemptUrl?.startsWith("https://") == true) {
                                                triedHttpFallback = true
                                                val httpUrl = "http://${gatewayInput.trim()}"
                                                loginAttemptUrl = httpUrl
                                                routerManager.setAuthState(RouterAuthState.LoadingLoginPage(httpUrl))
                                                routerManager.logMessage("تجربة التحويل التلقائي إلى $httpUrl")
                                                view?.loadUrl(httpUrl)
                                            } else {
                                                isConnecting = false
                                                loginAttemptUrl = null
                                                val diag = probeResult?.diagnosticDetail
                                                val cleartextHint = if (desc.contains("CLEARTEXT", ignoreCase = true)) {
                                                    "\nملاحظة: عنوان البوابة غير مدرج ضمن قائمة HTTP المحلية المسموح بها."
                                                } else ""
                                                val detailSuffix = if (!diag.isNullOrBlank()) "\n[$diag]" else ""
                                                routerManager.setAuthState(
                                                    RouterAuthState.Error(
                                                        message = "تعذر فتح صفحة الراوتر ($desc). تأكد من إيقاف أي VPN أو DNS خاص، ومن أن صفحة http://${gatewayInput.trim()} تفتح من المتصفح.$cleartextHint$detailSuffix",
                                                        canRetryWithHttp = !triedHttpFallback
                                                    )
                                                )
                                            }
                                        }
                                    }
                                }
                                loadUrl(loginAttemptUrl!!)
                            }
                        },
                        onRelease = { wv ->
                            wv.stopLoading()
                            wv.destroy()
                            authWebView = null
                        }
                    )
                }
            }
        }
    }

    // Explicit SSL Certificate Warning Dialog (Never silently bypassed)
    pendingSslError?.let { sslPrompt ->
        val errorDesc = when (sslPrompt.primaryError) {
            SslError.SSL_UNTRUSTED -> "شهادة الراوتر ذاتية التوقيع (Self-Signed) وغير صادرة من جهة تصديق عامة."
            SslError.SSL_IDMISMATCH -> "اسم المضيف لا يتطابق مع الشهادة الرقمية للراوتر."
            SslError.SSL_EXPIRED -> "صلاحية شهادة أمان الراوتر منتهية."
            else -> "تم اكتشاف تحذير في شهادة الأمان الخاصة بالبوابة المحلية."
        }
        AlertDialog(
            onDismissRequest = {
                sslPrompt.handler.cancel()
                pendingSslError = null
                isConnecting = false
                loginAttemptUrl = null
                routerManager.setAuthState(
                    RouterAuthState.Error("تم إلغاء الاتصال لعدم قبول شهادة الأمان الخاصة بالراوتر.", canRetryWithHttp = true)
                )
            },
            icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = StatusWarning) },
            title = { Text("تحذير شهادة أمان الراوتر", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "راوتر Huawei DN8245V-56 على العنوان ${sslPrompt.host} يستخدم شهادة HTTPS محلية:",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = errorDesc,
                            modifier = Modifier.padding(10.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Text(
                        text = "إذا كنت متأكدًا من اتصالك براوترك المنزلي، يمكنك المتابعة الآن أو التحويل إلى HTTP.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        sslPrompt.handler.proceed()
                        routerManager.logMessage("وافق المستخدم على متابعة شهادة الراوتر المحلية على ${sslPrompt.host}")
                        pendingSslError = null
                    }
                ) {
                    Text("متابعة إلى الراوتر")
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = {
                        sslPrompt.handler.cancel()
                        pendingSslError = null
                        isConnecting = false
                        loginAttemptUrl = null
                        routerManager.setAuthState(
                            RouterAuthState.Error("تم إلغاء الاتصال. يمكنك المحاولة عبر HTTP إذا لزم الأمر.", canRetryWithHttp = true)
                        )
                    }
                ) {
                    Text("إلغاء (آمن)")
                }
            }
        )
    }
}
