package com.example

import android.content.Intent
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import androidx.credentials.CredentialManager
import com.example.analytics.AdAnalyticsRepository
import com.example.analytics.GoogleAuthHelper
import com.example.analytics.ImageCompressHelper
import com.example.router.HuaweiSessionEngine
import com.example.router.RouterAppViewModel
import com.example.router.RouterAuthState
import com.example.router.RouterManager
import com.example.router.RouterPageTarget
import com.example.ui.screens.AdsAdminDialog
import com.example.ui.screens.DebugTraceModal
import com.example.ui.screens.LoginScreen
import com.example.ui.screens.MainScreen
import com.example.ui.screens.RouterWebViewDialog
import com.example.ui.screens.SupportChatDialog
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.StatusWarning
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val appViewModel: RouterAppViewModel by lazy {
        ViewModelProvider(this)[RouterAppViewModel::class.java]
    }
    private val routerManager: RouterManager get() = appViewModel.routerManager
    private val sessionEngine: HuaweiSessionEngine get() = appViewModel.sessionEngine
    private val adAnalyticsRepository: AdAnalyticsRepository get() = appViewModel.adAnalyticsRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Touch ViewModel once so session survives rotation/configuration changes
        appViewModel

        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MyApplicationTheme {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        val authState by routerManager.authState.collectAsState()
                        val pendingSslPrompt by sessionEngine.pendingSslPrompt.collectAsState()
                        val detectedRouter by routerManager.detectedRouterState.collectAsState()
                        val activeBanners by adAnalyticsRepository.observeActiveBanners()
                            .collectAsState(initial = emptyList())
                        val updateConfig by adAnalyticsRepository.observeUpdateConfig()
                            .collectAsState(initial = null)
                        val coroutineScope = rememberCoroutineScope()
                        val credentialManager = remember {
                            runCatching { CredentialManager.create(this@MainActivity) }.getOrNull()
                        }

                        LaunchedEffect(Unit) {
                            if (adAnalyticsRepository.isAvailable && credentialManager != null) {
                                GoogleAuthHelper.attemptAutoSignIn(
                                    context = this@MainActivity,
                                    credentialManager = credentialManager,
                                    scope = coroutineScope,
                                    onAuthSuccess = {
                                        coroutineScope.launch {
                                            adAnalyticsRepository.recordPresence(
                                                routerFamily = detectedRouter.profile.family.name,
                                                routerModel = detectedRouter.profile.model,
                                                appVersion = BuildConfig.VERSION_NAME
                                            )
                                        }
                                    },
                                    onUnauthenticated = {}
                                )
                            }
                        }

                        LaunchedEffect(detectedRouter.profile.id) {
                            if (adAnalyticsRepository.isSignedIn) {
                                adAnalyticsRepository.recordPresence(
                                    routerFamily = detectedRouter.profile.family.name,
                                    routerModel = detectedRouter.profile.model,
                                    appVersion = BuildConfig.VERSION_NAME
                                )
                            }
                        }

                        var activeConsoleRequest by remember {
                            mutableStateOf<Pair<String?, RouterPageTarget>?>(null)
                        }
                        var showDebugTrace by remember { mutableStateOf(false) }
                        var showSupportChat by remember { mutableStateOf(false) }
                        var showAdminPanel by remember { mutableStateOf(false) }
                        var dismissedUpdateVersion by remember { mutableStateOf<Int?>(null) }

                        if (authState is RouterAuthState.Authenticated) {
                            MainScreen(
                                routerManager = routerManager,
                                sessionEngine = sessionEngine,
                                adAnalyticsRepository = adAnalyticsRepository,
                                activeBanners = activeBanners,
                                onOpenFallbackPage = { target ->
                                    activeConsoleRequest = Pair(
                                        routerManager.activeBaseUrl.value,
                                        target
                                    )
                                },
                                onOpenSupportChat = { showSupportChat = true },
                                onOpenAdminPanel = { showAdminPanel = true },
                                onShowDebug = { showDebugTrace = true },
                                onLogout = { clearCreds ->
                                    activeConsoleRequest = null
                                    sessionEngine.logout(clearSavedCreds = clearCreds)
                                }
                            )
                        } else {
                            LoginScreen(
                                routerManager = routerManager,
                                sessionEngine = sessionEngine,
                                adAnalyticsRepository = adAnalyticsRepository,
                                activeBanners = activeBanners,
                                onOpenManualConsole = { baseUrl, target ->
                                    activeConsoleRequest = Pair(baseUrl, target)
                                },
                                onOpenSupportChat = { showSupportChat = true },
                                onOpenAdminPanel = { showAdminPanel = true },
                                onShowDebug = { showDebugTrace = true }
                            )
                        }

                        // Explicit SSL Certificate Warning Dialog shared across login & background sync
                        pendingSslPrompt?.let { sslPrompt ->
                            val errorDesc = when (sslPrompt.primaryError) {
                                SslError.SSL_UNTRUSTED -> "شهادة الراوتر ذاتية التوقيع (Self-Signed) وغير صادرة من جهة تصديق عامة."
                                SslError.SSL_IDMISMATCH -> "اسم المضيف لا يتطابق مع الشهادة الرقمية للراوتر."
                                SslError.SSL_EXPIRED -> "صلاحية شهادة أمان الراوتر منتهية."
                                else -> "تم اكتشاف تحذير في شهادة الأمان الخاصة بالبوابة المحلية."
                            }
                            AlertDialog(
                                onDismissRequest = {
                                    sessionEngine.cancelSslCertificate()
                                    routerManager.setAuthState(
                                        RouterAuthState.Error("تم إلغاء الاتصال لعدم قبول شهادة الأمان الخاصة بالراوتر.", canRetryWithHttp = true)
                                    )
                                },
                                icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = StatusWarning) },
                                title = { Text("تحذير شهادة أمان الراوتر", fontWeight = FontWeight.Bold) },
                                text = {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            text = "الراوتر ${detectedRouter.profile.brand} ${detectedRouter.profile.model} على العنوان ${sslPrompt.host} يستخدم شهادة HTTPS محلية:",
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
                                            text = "وافق فقط إذا كنت متصلاً براوتر منزلك الخاص.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                },
                                confirmButton = {
                                    Button(onClick = { sessionEngine.approveSslCertificate() }) {
                                        Text("متابعة إلى الراوتر")
                                    }
                                },
                                dismissButton = {
                                    OutlinedButton(onClick = {
                                        sessionEngine.cancelSslCertificate()
                                        routerManager.setAuthState(
                                            RouterAuthState.Error("تم إلغاء الاتصال. يمكنك المحاولة عبر HTTP إذا لزم الأمر.", canRetryWithHttp = true)
                                        )
                                    }) {
                                        Text("إلغاء (آمن)")
                                    }
                                }
                            )
                        }

                        // Optional secondary fallback console (used only when explicitly requested)
                        activeConsoleRequest?.let { (baseUrl, target) ->
                            RouterWebViewDialog(
                                routerManager = routerManager,
                                initialBaseUrl = baseUrl,
                                targetPage = target,
                                onAuthenticatedFromConsole = {
                                    if (routerManager.authState.value !is RouterAuthState.Authenticated) {
                                        val gw = routerManager.gatewayIp.value
                                        val resolvedBase = routerManager.activeBaseUrl.value ?: baseUrl ?: "https://$gw"
                                        routerManager.setAuthState(
                                            RouterAuthState.Authenticated(
                                                gatewayIp = gw,
                                                baseUrl = resolvedBase,
                                                username = routerManager.loadCredentials().username
                                            )
                                        )
                                    }
                                    // Trigger in-app background data pull after manual console auth
                                    sessionEngine.launchSyncAll()
                                },
                                onDismiss = { activeConsoleRequest = null }
                            )
                        }

                        if (showDebugTrace) {
                            DebugTraceModal(
                                routerManager = routerManager,
                                onDismiss = { showDebugTrace = false }
                            )
                        }

                        if (showSupportChat) {
                            SupportChatDialog(
                                routerManager = routerManager,
                                repository = adAnalyticsRepository,
                                onDismiss = { showSupportChat = false }
                            )
                        }

                        if (BuildConfig.IS_ADMIN_BUILD && showAdminPanel) {
                            AdsAdminDialog(
                                repository = adAnalyticsRepository,
                                onDismiss = { showAdminPanel = false }
                            )
                        }

                        // Remote in-app update dialog controlled from Developer Panel (app_config/update)
                        val activeUpdate = updateConfig?.takeIf { cfg ->
                            cfg.enabled &&
                                cfg.latestVersionCode > BuildConfig.VERSION_CODE &&
                                (cfg.forceUpdate || dismissedUpdateVersion != cfg.latestVersionCode)
                        }
                        activeUpdate?.let { cfg ->
                            val safeDownloadUrl = cfg.downloadUrl.trim().takeIf { it.startsWith("https://") }
                            val safePdfUrl = cfg.guidePdfUrl.trim().takeIf { it.startsWith("https://") }
                            val hasPdf = cfg.guidePdfBase64.isNotBlank() || safePdfUrl != null
                            val versionLabel = cfg.latestVersionName.trim().ifBlank { "#${cfg.latestVersionCode}" }
                            val canDismissLater = !cfg.forceUpdate || safeDownloadUrl == null
                            AlertDialog(
                                onDismissRequest = {
                                    if (canDismissLater) {
                                        dismissedUpdateVersion = cfg.latestVersionCode
                                    }
                                },
                                icon = {
                                    Icon(
                                        Icons.Default.SystemUpdate,
                                        contentDescription = "تحديث متاح",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                },
                                title = {
                                    Text("يتوفر تحديث جديد ($versionLabel)", fontWeight = FontWeight.Bold)
                                },
                                text = {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            text = cfg.message.trim().ifBlank {
                                                "تم إصدار نسخة أحدث من التطبيق تتضمن تحسينات ومزايا جديدة."
                                            },
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                        if (hasPdf) {
                                            OutlinedButton(
                                                onClick = {
                                                    if (cfg.guidePdfBase64.isNotBlank()) {
                                                        coroutineScope.launch {
                                                            val file = ImageCompressHelper.decodeBase64PdfToCacheFile(
                                                                context = this@MainActivity,
                                                                fileName = cfg.guidePdfName,
                                                                rawBase64 = cfg.guidePdfBase64
                                                            )
                                                            if (file != null) {
                                                                runCatching {
                                                                    val contentUri = FileProvider.getUriForFile(
                                                                        this@MainActivity,
                                                                        "${BuildConfig.APPLICATION_ID}.fileprovider",
                                                                        file
                                                                    )
                                                                    val intent = Intent(Intent.ACTION_VIEW).apply {
                                                                        setDataAndType(contentUri, "application/pdf")
                                                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                                    }
                                                                    startActivity(intent)
                                                                }
                                                            }
                                                        }
                                                    } else if (safePdfUrl != null) {
                                                        runCatching {
                                                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safePdfUrl)))
                                                        }
                                                    }
                                                }
                                            ) {
                                                Text(
                                                    text = if (cfg.guidePdfName.isNotBlank()) {
                                                        "عرض ملف PDF (${cfg.guidePdfName})"
                                                    } else {
                                                        "عرض ملف PDF المرفق"
                                                    }
                                                )
                                            }
                                        }
                                        if (cfg.forceUpdate && safeDownloadUrl != null) {
                                            Surface(
                                                color = MaterialTheme.colorScheme.errorContainer,
                                                shape = RoundedCornerShape(10.dp)
                                            ) {
                                                Text(
                                                    text = "هذا التحديث مهم ويفضّل تثبيته الآن للاستمرار بأفضل أداء.",
                                                    modifier = Modifier.padding(10.dp),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onErrorContainer
                                                )
                                            }
                                        }
                                        Text(
                                            text = "إصدارك الحالي: v${BuildConfig.VERSION_NAME}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                },
                                confirmButton = {
                                    if (safeDownloadUrl != null) {
                                        Button(
                                            onClick = {
                                                try {
                                                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safeDownloadUrl)))
                                                } catch (_: Exception) {
                                                }
                                            }
                                        ) {
                                            Text("تحديث الآن")
                                        }
                                    } else {
                                        Button(onClick = { dismissedUpdateVersion = cfg.latestVersionCode }) {
                                            Text("حسنًا")
                                        }
                                    }
                                },
                                dismissButton = {
                                    if (canDismissLater && safeDownloadUrl != null) {
                                        OutlinedButton(
                                            onClick = { dismissedUpdateVersion = cfg.latestVersionCode }
                                        ) {
                                            Text("لاحقًا")
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
