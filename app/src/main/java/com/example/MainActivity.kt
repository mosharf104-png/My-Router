package com.example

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
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.router.HuaweiSessionEngine
import com.example.router.RouterAuthState
import com.example.router.RouterManager
import com.example.router.RouterPageTarget
import com.example.ui.screens.DebugTraceModal
import com.example.ui.screens.LoginScreen
import com.example.ui.screens.MainScreen
import com.example.ui.screens.RouterWebViewDialog
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.StatusWarning
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var routerManager: RouterManager
    private lateinit var sessionEngine: HuaweiSessionEngine

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        routerManager = RouterManager(applicationContext)
        sessionEngine = HuaweiSessionEngine(applicationContext, routerManager)

        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MyApplicationTheme {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        val authState by routerManager.authState.collectAsState()
                        val pendingSslPrompt by sessionEngine.pendingSslPrompt.collectAsState()
                        val coroutineScope = rememberCoroutineScope()

                        var activeConsoleRequest by remember {
                            mutableStateOf<Pair<String?, RouterPageTarget>?>(null)
                        }
                        var showDebugTrace by remember { mutableStateOf(false) }

                        if (authState is RouterAuthState.Authenticated) {
                            MainScreen(
                                routerManager = routerManager,
                                sessionEngine = sessionEngine,
                                onOpenFallbackPage = { target ->
                                    activeConsoleRequest = Pair(
                                        routerManager.activeBaseUrl.value,
                                        target
                                    )
                                },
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
                                onOpenManualConsole = { baseUrl, target ->
                                    activeConsoleRequest = Pair(baseUrl, target)
                                },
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
                                    coroutineScope.launch { sessionEngine.syncAllData() }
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
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        if (::sessionEngine.isInitialized) {
            sessionEngine.dispose()
        }
        if (::routerManager.isInitialized) {
            routerManager.dispose()
        }
        super.onDestroy()
    }
}
