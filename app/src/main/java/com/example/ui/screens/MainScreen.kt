package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.analytics.AdAnalyticsRepository
import com.example.analytics.AdBanner
import com.example.analytics.AdPlacement
import com.example.router.HuaweiSessionEngine
import com.example.router.RouterManager
import com.example.router.RouterPageTarget
import com.example.ui.theme.WEPurple
import kotlinx.coroutines.launch

private enum class MainTab(
    val label: String,
    val icon: ImageVector,
    val tag: String
) {
    DASHBOARD("الرئيسية", Icons.Default.Dashboard, "tab_dashboard"),
    DEVICES("الأجهزة", Icons.Default.Devices, "tab_devices"),
    WIFI("الواي فاي", Icons.Default.Wifi, "tab_wifi"),
    SECURITY("الأمان", Icons.Default.Security, "tab_security"),
    ADVANCED("متقدم", Icons.Default.Tune, "tab_advanced")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    routerManager: RouterManager,
    sessionEngine: HuaweiSessionEngine,
    adAnalyticsRepository: AdAnalyticsRepository,
    activeBanners: List<AdBanner>,
    onOpenFallbackPage: (RouterPageTarget) -> Unit,
    onOpenSupportChat: () -> Unit,
    onOpenAdminPanel: () -> Unit,
    onShowDebug: () -> Unit,
    onLogout: (Boolean) -> Unit
) {
    var selectedTab by remember { mutableStateOf(MainTab.DASHBOARD) }
    var showLogoutDialog by remember { mutableStateOf(false) }
    var clearCredsOnLogout by remember { mutableStateOf(false) }
    val actionStatus by routerManager.actionStatus.collectAsState()
    val coroutineScope = rememberCoroutineScope()

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.systemBars,
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = "الراوتر بسهولة",
                                fontWeight = FontWeight.ExtraBold,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "${selectedTab.label} • v${BuildConfig.VERSION_NAME}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.85f)
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = WEPurple,
                        titleContentColor = Color.White,
                        actionIconContentColor = Color.White
                    ),
                    actions = {
                        IconButton(
                            onClick = onOpenSupportChat,
                            modifier = Modifier.testTag("topbar_support_button")
                        ) {
                            Icon(Icons.Default.SupportAgent, contentDescription = "الدعم والاقتراحات")
                        }
                        if (BuildConfig.IS_ADMIN_BUILD) {
                            IconButton(
                                onClick = onOpenAdminPanel,
                                modifier = Modifier.testTag("topbar_admin_button")
                            ) {
                                Icon(Icons.Default.AdminPanelSettings, contentDescription = "لوحة الإدارة")
                            }
                        }
                        IconButton(
                            onClick = {
                                if (!actionStatus.isBusy) {
                                    sessionEngine.launchSyncAll()
                                }
                            },
                            enabled = !actionStatus.isBusy,
                            modifier = Modifier.testTag("topbar_sync_button")
                        ) {
                            Icon(Icons.Default.Sync, contentDescription = "مزامنة بيانات الراوتر")
                        }
                        IconButton(
                            onClick = {
                                clearCredsOnLogout = false
                                showLogoutDialog = true
                            },
                            modifier = Modifier.testTag("topbar_logout_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "تسجيل الخروج")
                        }
                    }
                )
                if (actionStatus.isBusy) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(3.dp),
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
        },
        bottomBar = {
            NavigationBar(
                windowInsets = WindowInsets.navigationBars,
                containerColor = MaterialTheme.colorScheme.surface
            ) {
                MainTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = {
                            Text(
                                text = tab.label,
                                fontWeight = if (selectedTab == tab) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1
                            )
                        },
                        modifier = Modifier.testTag(tab.tag)
                    )
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val tabSlot = when (selectedTab) {
                MainTab.DEVICES -> AdPlacement.DEVICES
                MainTab.WIFI -> AdPlacement.WIFI
                MainTab.SECURITY -> AdPlacement.SECURITY
                MainTab.ADVANCED -> AdPlacement.ADVANCED
                MainTab.DASHBOARD -> null
            }
            if (tabSlot != null) {
                val tabBanners = activeBanners.filter {
                    AdPlacement.fromWire(it.placement) == tabSlot
                }
                if (tabBanners.isNotEmpty()) {
                    DirectAdBannerList(
                        banners = tabBanners,
                        repository = adAnalyticsRepository,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (selectedTab) {
                    MainTab.DASHBOARD -> DashboardTab(
                        routerManager = routerManager,
                        sessionEngine = sessionEngine,
                        adAnalyticsRepository = adAnalyticsRepository,
                        activeBanners = activeBanners,
                        onOpenFallbackPage = onOpenFallbackPage,
                        onShowDebug = onShowDebug
                    )
                    MainTab.DEVICES -> DevicesTab(
                        routerManager = routerManager,
                        sessionEngine = sessionEngine,
                        onOpenFallbackPage = onOpenFallbackPage
                    )
                    MainTab.WIFI -> WifiTab(
                        routerManager = routerManager,
                        sessionEngine = sessionEngine,
                        onOpenFallbackPage = onOpenFallbackPage
                    )
                    MainTab.SECURITY -> SecurityTab(
                        routerManager = routerManager,
                        sessionEngine = sessionEngine,
                        onOpenFallbackPage = onOpenFallbackPage,
                        onLogout = { shouldClear ->
                            clearCredsOnLogout = shouldClear
                            showLogoutDialog = true
                        }
                    )
                    MainTab.ADVANCED -> AdvancedTab(
                        routerManager = routerManager,
                        sessionEngine = sessionEngine,
                        onOpenRouterPage = onOpenFallbackPage
                    )
                }
            }
        }
    }

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            icon = { Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("تسجيل الخروج", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("سيتم إنهاء جلسة الراوتر ومسح ملفات الارتباط (Cookies) من التطبيق.")
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Checkbox(
                            checked = clearCredsOnLogout,
                            onCheckedChange = { clearCredsOnLogout = it },
                            modifier = Modifier.testTag("logout_clear_creds_checkbox")
                        )
                        Text("مسح بيانات الدخول المحفوظة أيضًا", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showLogoutDialog = false
                        onLogout(clearCredsOnLogout)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_logout_button")
                ) { Text("خروج") }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) { Text("إلغاء") }
            }
        )
    }
}
