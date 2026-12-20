package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.example.router.RouterAuthState
import com.example.router.RouterManager
import com.example.router.RouterPageTarget
import com.example.ui.screens.DebugTraceModal
import com.example.ui.screens.LoginScreen
import com.example.ui.screens.MainScreen
import com.example.ui.screens.RouterWebViewDialog
import com.example.ui.theme.MyApplicationTheme

class MainActivity : ComponentActivity() {

    private lateinit var routerManager: RouterManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        routerManager = RouterManager(applicationContext)

        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MyApplicationTheme {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        val authState by routerManager.authState.collectAsState()
                        var activeConsoleRequest by remember {
                            mutableStateOf<Pair<String?, RouterPageTarget>?>(null)
                        }
                        var showDebugTrace by remember { mutableStateOf(false) }

                        if (authState is RouterAuthState.Authenticated) {
                            MainScreen(
                                routerManager = routerManager,
                                onOpenRouterPage = { target ->
                                    activeConsoleRequest = Pair(
                                        routerManager.activeBaseUrl.value,
                                        target
                                    )
                                },
                                onShowDebug = { showDebugTrace = true },
                                onLogout = { clearCreds ->
                                    activeConsoleRequest = null
                                    routerManager.logout(clearSavedCredentials = clearCreds)
                                }
                            )
                        } else {
                            LoginScreen(
                                routerManager = routerManager,
                                onAuthenticated = {
                                    // State flow already transitioned to Authenticated
                                },
                                onOpenManualConsole = { baseUrl, target ->
                                    activeConsoleRequest = Pair(baseUrl, target)
                                },
                                onShowDebug = { showDebugTrace = true }
                            )
                        }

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
        if (::routerManager.isInitialized) {
            routerManager.dispose()
        }
        super.onDestroy()
    }
}
