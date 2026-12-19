package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.router.RouterManager

sealed class RouterTab(val route: String, val title: String, val icon: ImageVector) {
    object Dashboard : RouterTab("dashboard", "الرئيسية", Icons.Default.Dashboard)
    object Devices : RouterTab("devices", "الأجهزة", Icons.Default.Devices)
    object Wifi : RouterTab("wifi", "الواي فاي", Icons.Default.Wifi)
    object Security : RouterTab("security", "الأمان", Icons.Default.Security)
    object Advanced : RouterTab("advanced", "متقدم", Icons.Default.Tune)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(routerManager: RouterManager) {
    var selectedTab by remember { mutableStateOf<RouterTab>(RouterTab.Dashboard) }
    var showWebView by remember { mutableStateOf(false) }
    var showDebugTrace by remember { mutableStateOf(false) }

    val tabs = listOf(
        RouterTab.Dashboard,
        RouterTab.Devices,
        RouterTab.Wifi,
        RouterTab.Security,
        RouterTab.Advanced
    )

    val primaryPurple = Color(0xFF5C2D91)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Icon(Icons.Default.Router, contentDescription = null, tint = primaryPurple)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "راوتر وي (DN8245V-56)",
                            fontWeight = FontWeight.Bold,
                            color = primaryPurple
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showWebView = true }) {
                        Icon(Icons.Default.Public, contentDescription = "فتح صفحة الراوتر", tint = primaryPurple)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            ) {
                tabs.forEach { tab ->
                    NavigationBarItem(
                        icon = { Icon(tab.icon, contentDescription = tab.title) },
                        label = { Text(tab.title, fontWeight = FontWeight.SemiBold) },
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = primaryPurple,
                            selectedTextColor = primaryPurple,
                            indicatorColor = primaryPurple.copy(alpha = 0.2f)
                        )
                    )
                }
            }
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            when (selectedTab) {
                is RouterTab.Dashboard -> DashboardTab(
                    routerManager = routerManager,
                    onOpenWebView = { showWebView = true },
                    onShowDebug = { showDebugTrace = true }
                )
                is RouterTab.Devices -> DevicesTab(routerManager = routerManager)
                is RouterTab.Wifi -> WifiTab(routerManager = routerManager)
                is RouterTab.Security -> SecurityTab(routerManager = routerManager)
                is RouterTab.Advanced -> AdvancedTab(routerManager = routerManager)
            }
        }
    }

    if (showWebView) {
        RouterWebViewDialog(
            routerManager = routerManager,
            onDismiss = { showWebView = false }
        )
    }

    if (showDebugTrace) {
        DebugTraceModal(
            routerManager = routerManager,
            onDismiss = { showDebugTrace = false }
        )
    }
}
