package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.BuildConfig
import com.example.analytics.AdAnalyticsRepository
import com.example.analytics.AdBanner
import com.example.analytics.AdPlacement
import com.example.router.HuaweiSessionEngine
import com.example.router.RouterAuthState
import com.example.router.RouterManager
import com.example.router.RouterPageTarget
import com.example.router.RouterSecurityHelper
import com.example.router.RouterSupportLevel
import com.example.ui.theme.StatusOffline
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.WEPurple
import com.example.ui.theme.WEPurpleDark
import com.example.ui.theme.WEPurpleLight
import kotlinx.coroutines.launch

/**
 * Clean real Arabic Login Screen for الراوتر بسهولة (Vodafone, Orange, Etisalat, WE).
 * Automatically detects the connected router family on Wi-Fi open without credentials.
 */
@Composable
fun LoginScreen(
    routerManager: RouterManager,
    sessionEngine: HuaweiSessionEngine,
    adAnalyticsRepository: AdAnalyticsRepository,
    activeBanners: List<AdBanner>,
    onOpenManualConsole: (String, RouterPageTarget) -> Unit,
    onOpenSupportChat: () -> Unit,
    onOpenAdminPanel: () -> Unit,
    onShowDebug: () -> Unit
) {
    val snapshot by routerManager.networkSnapshot.collectAsState()
    val detectedGateway by routerManager.gatewayIp.collectAsState()
    val detectedRouter by routerManager.detectedRouterState.collectAsState()
    val authState by routerManager.authState.collectAsState()
    val probeResult by routerManager.probeResult.collectAsState()

    val saved = remember { routerManager.loadCredentials() }
    var gatewayInput by remember { mutableStateOf(saved.host.ifBlank { detectedGateway }) }
    var usernameInput by remember { mutableStateOf(saved.username.ifBlank { "admin" }) }
    var passwordInput by remember { mutableStateOf(saved.password) }
    var rememberCredentials by remember { mutableStateOf(saved.rememberEnabled) }
    var passwordVisible by remember { mutableStateOf(false) }
    var hasSavedCreds by remember { mutableStateOf(saved.rememberEnabled && saved.password.isNotEmpty()) }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()

    var pendingActionAfterPerm by remember { mutableStateOf<(() -> Unit)?>(null) }
    var permissionDeniedOnce by remember { mutableStateOf(false) }
    var showRouterCatalog by remember { mutableStateOf(false) }

    val isConnecting = authState is RouterAuthState.CheckingNetwork ||
        authState is RouterAuthState.LoadingLoginPage ||
        authState is RouterAuthState.AwaitingSslConsent ||
        authState is RouterAuthState.SubmittingCredentials

    val localNetworkPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        routerManager.refreshLocalNetworkSnapshot()
        if (granted) {
            permissionDeniedOnce = false
            val pending = pendingActionAfterPerm
            pendingActionAfterPerm = null
            pending?.invoke()
        } else {
            permissionDeniedOnce = true
            pendingActionAfterPerm = null
            routerManager.setAuthState(
                RouterAuthState.Error(
                    "يجب السماح بإذن «الشبكة المحلية / الأجهزة القريبة» للوصول إلى راوتر WE على أندرويد 17."
                )
            )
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

    // Automatically detect router family & model as soon as the app opens on Wi-Fi
    LaunchedEffect(snapshot.isWifiConnected, snapshot.gatewayIp, snapshot.hasLocalNetworkPermission) {
        if (snapshot.isWifiConnected && snapshot.hasLocalNetworkPermission) {
            val result = routerManager.autoDetectRouter(force = false)
            if (!saved.rememberEnabled && usernameInput == "admin" && result.profile.defaultUsername != "admin") {
                usernameInput = result.profile.defaultUsername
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
            routerManager.setAuthState(RouterAuthState.Error("يرجى إدخال كلمة مرور صفحة الراوتر (مطبوعة خلف الراوتر)"))
            return
        }
        ensureLocalNetworkPermissionThen {
            sessionEngine.launchLogin(
                host = host,
                username = usernameInput.trim(),
                password = passwordInput,
                rememberCredentials = rememberCredentials,
                forceHttp = forceHttp
            )
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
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
                    .background(Brush.linearGradient(listOf(WEPurpleDark, WEPurple, WEPurpleLight)))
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
                            contentDescription = "شعار الراوتر بسهولة",
                            tint = Color.White,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                    Text(
                        text = "الراوتر بسهولة",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White
                    )
                    Text(
                        text = "WE • Vodafone • Orange • Etisalat • v${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.88f),
                        textAlign = TextAlign.Center
                    )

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

            // Auto-Detected Router Family Card
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .testTag("detected_router_card"),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column {
                                Text(
                                    text = "${detectedRouter.profile.brand} ${detectedRouter.profile.model}",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "${detectedRouter.profile.category} • ${detectedRouter.detectedIsp ?: detectedRouter.profile.ispHint} • ${detectedRouter.confidenceLabelAr}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (detectedRouter.isScanning) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            val badgeColor = when (detectedRouter.profile.supportLevel) {
                                RouterSupportLevel.FULL_NATIVE -> StatusOnline
                                RouterSupportLevel.SMART_ADAPTER -> MaterialTheme.colorScheme.primary
                                RouterSupportLevel.UNIVERSAL_WEB -> StatusWarning
                            }
                            Surface(
                                color = badgeColor.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = detectedRouter.profile.supportLevel.labelAr,
                                    color = badgeColor,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                ensureLocalNetworkPermissionThen {
                                    coroutineScope.launch {
                                        routerManager.clearManualRouterOverride()
                                        val res = routerManager.autoDetectRouter(force = true)
                                        gatewayInput = routerManager.gatewayIp.value
                                        if (!saved.rememberEnabled) {
                                            usernameInput = res.profile.defaultUsername
                                        }
                                    }
                                }
                            },
                            enabled = !detectedRouter.isScanning,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("redetect_router_button"),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("فحص تلقائي", maxLines = 1, softWrap = false)
                        }
                        FilledTonalButton(
                            onClick = { showRouterCatalog = true },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("open_router_catalog_button"),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Default.List, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("كل الرواترات", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            // Optional Direct Advertiser Banners (LOGIN_TOP or ALL_SCREENS)
            val topLoginBanners = activeBanners.filter {
                AdPlacement.fromWire(it.placement).matches(AdPlacement.LOGIN_TOP)
            }
            if (topLoginBanners.isNotEmpty()) {
                DirectAdBannerList(
                    banners = topLoginBanners,
                    repository = adAnalyticsRepository,
                    modifier = Modifier.widthIn(max = 560.dp)
                )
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
                                text = "يسحب البيانات ويتحكم بالراوتر مباشرة من داخل التطبيق",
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
                                Icon(Icons.Default.WifiOff, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                                Text(
                                    text = if (snapshot.isCellularOnly) {
                                        "أنت تستخدم بيانات الموبايل فقط. اتصل بشبكة واي فاي الراوتر أولًا."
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
                                Icon(Icons.Default.VpnLock, contentDescription = null, tint = StatusWarning)
                                Text(
                                    text = "تم اكتشاف اتصال VPN نشط. أوقفه مؤقتًا إن تعذر الوصول إلى الراوتر.",
                                    style = MaterialTheme.typography.bodySmall,
                                    textAlign = TextAlign.Start,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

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
                                    Icon(Icons.Default.AdminPanelSettings, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Text(
                                        text = "مطلوب إذن الوصول للشبكة المحلية (أندرويد 17)",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                                Text(
                                    text = "يحتاج التطبيق إلى إذن الشبكة المحلية (الأجهزة القريبة) للتواصل مع راوتر 192.168.1.1.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    textAlign = TextAlign.Start
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = { ensureLocalNetworkPermissionThen {} },
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("grant_local_network_button"),
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Text("منح الإذن", fontWeight = FontWeight.Bold)
                                    }
                                    if (permissionDeniedOnce) {
                                        OutlinedButton(
                                            onClick = { openAppSettings() },
                                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("open_app_settings_button"),
                                            shape = RoundedCornerShape(10.dp)
                                        ) {
                                            Text("إعدادات التطبيق")
                                        }
                                    }
                                }
                            }
                        }
                    }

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
                        modifier = Modifier.fillMaxWidth().testTag("gateway_ip_input"),
                        shape = RoundedCornerShape(14.dp)
                    )

                    OutlinedTextField(
                        value = usernameInput,
                        onValueChange = { usernameInput = it },
                        label = { Text("اسم المستخدم") },
                        placeholder = { Text("admin") },
                        leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("router_username_input"),
                        shape = RoundedCornerShape(14.dp)
                    )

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
                        modifier = Modifier.fillMaxWidth().testTag("router_password_input"),
                        shape = RoundedCornerShape(14.dp)
                    )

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
                            Text("حفظ بيانات الدخول مشفرة", style = MaterialTheme.typography.bodyMedium)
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

                    val statusBanner: Pair<String, Color>? = when (val st = authState) {
                        is RouterAuthState.CheckingNetwork ->
                            "جارِ فحص الاتصال بالشبكة والبوابة ${st.gatewayIp}..." to MaterialTheme.colorScheme.primary
                        is RouterAuthState.LoadingLoginPage ->
                            "تم الوصول للراوتر — جارِ الاتصال بجلسة الإدارة (${st.url})..." to MaterialTheme.colorScheme.primary
                        is RouterAuthState.AwaitingSslConsent ->
                            "بانتظار موافقتك على شهادة الأمان المحلية للراوتر (${st.host})" to StatusWarning
                        is RouterAuthState.SubmittingCredentials ->
                            "جارِ التحقق من بيانات الدخول وسحب بيانات الراوتر..." to MaterialTheme.colorScheme.primary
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
                                    Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = statusBanner.second)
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

                    Button(
                        onClick = { startRealLogin(forceHttp = false) },
                        enabled = !isConnecting,
                        modifier = Modifier.fillMaxWidth().height(52.dp).testTag("login_connect_button"),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                    ) {
                        if (isConnecting) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.White, strokeWidth = 2.5.dp)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("جارِ الاتصال وسحب البيانات...", fontWeight = FontWeight.Bold)
                        } else {
                            Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("اتصال وتسجيل الدخول", fontWeight = FontWeight.Bold)
                        }
                    }

                    val currentErr = authState as? RouterAuthState.Error
                    if (currentErr?.canRetryWithHttp == true && !isConnecting) {
                        OutlinedButton(
                            onClick = { startRealLogin(forceHttp = true) },
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("إعادة المحاولة عبر HTTP")
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            val host = gatewayInput.trim()
                            if (RouterSecurityHelper.isValidPrivateLanIp(host)) {
                                ensureLocalNetworkPermissionThen {
                                    routerManager.updateGatewayIp(host)
                                    val url = probeResult?.preferredUrl ?: "https://$host"
                                    onOpenManualConsole(url, RouterPageTarget.HOME)
                                }
                            } else {
                                routerManager.setAuthState(
                                    RouterAuthState.Error("أدخل عنوان IP صحيح للراوتر أولًا (مثل 192.168.1.1)")
                                )
                            }
                        },
                        enabled = !isConnecting,
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("open_manual_router_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.OpenInBrowser, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("تسجيل الدخول يدويًا (احتياطي)")
                    }
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        Text("أين أجد بيانات الدخول؟", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        text = detectedRouter.profile.loginHintAr,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Optional Direct Advertiser Banners (LOGIN_BOTTOM)
            val bottomLoginBanners = activeBanners.filter {
                AdPlacement.fromWire(it.placement) == AdPlacement.LOGIN_BOTTOM
            }
            if (bottomLoginBanners.isNotEmpty()) {
                DirectAdBannerList(
                    banners = bottomLoginBanners,
                    repository = adAnalyticsRepository,
                    modifier = Modifier.widthIn(max = 560.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenSupportChat,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("login_support_chat_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.SupportAgent, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("الدعم والاقتراحات", maxLines = 1, softWrap = false)
                }
                TextButton(
                    onClick = onShowDebug,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("login_debug_button")
                ) {
                    Icon(Icons.Default.BugReport, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("التشخيص", maxLines = 1, softWrap = false)
                }
            }

            if (BuildConfig.IS_ADMIN_BUILD) {
                TextButton(
                    onClick = onOpenAdminPanel,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("login_admin_panel_button")
                ) {
                    Icon(Icons.Default.AdminPanelSettings, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("لوحة الإدارة والإعلانات", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }

    if (showRouterCatalog) {
        RouterCatalogDialog(
            selectedProfileId = detectedRouter.profile.id,
            onSelectProfile = { profile ->
                routerManager.selectRouterProfile(profile, saveOverride = true)
                if (gatewayInput.isBlank()) gatewayInput = profile.defaultGatewayIp
                if (!saved.rememberEnabled) usernameInput = profile.defaultUsername
                showRouterCatalog = false
            },
            onDismiss = { showRouterCatalog = false }
        )
    }
}
