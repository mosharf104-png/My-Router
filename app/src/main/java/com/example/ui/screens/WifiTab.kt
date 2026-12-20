package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
import com.example.router.RouterManager
import com.example.router.RouterPageTarget
import com.example.ui.theme.Band24Color
import com.example.ui.theme.Band5Color

@Composable
fun WifiTab(
    routerManager: RouterManager,
    onOpenRouterPage: (RouterPageTarget) -> Unit
) {
    val bands by routerManager.liveWifiBands.collectAsState()
    val band24 = bands.firstOrNull { it.bandLabel == "2.4GHz" }
    val band5 = bands.firstOrNull { it.bandLabel == "5GHz" }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "إدارة شبكات الواي فاي الحقيقية",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = "يتم تطبيق كل تعديل (الاسم، كلمة المرور، إخفاء الشبكة، القناة، وعدد الأجهزة) مباشرة على صفحة راوتر Huawei DN8245V-56 لضمان تنفيذه الفعلي دون محاكاة.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        WifiActionCard(
            title = "شبكة 2.4GHz (المدى الأوسع)",
            subtitle = band24?.ssid?.let { "الاسم المقروء حاليًا: $it" }
                ?: "تغيير اسم الشبكة، كلمة المرور، إخفاء SSID، القناة، وقوة الإرسال.",
            icon = Icons.Default.Wifi,
            accent = Band24Color,
            buttonText = "فتح إعدادات 2.4GHz",
            testTag = "wifi_open_24_button",
            onClick = { onOpenRouterPage(RouterPageTarget.WIFI_24) }
        )

        WifiActionCard(
            title = "شبكة 5GHz (السرعة الفائقة)",
            subtitle = band5?.ssid?.let { "الاسم المقروء حاليًا: $it" }
                ?: "تعديل اسم شبكة 5GHz، كلمة المرور، إخفاء الشبكة، وإعدادات النطاق.",
            icon = Icons.Default.WifiTethering,
            accent = Band5Color,
            buttonText = "فتح إعدادات 5GHz",
            testTag = "wifi_open_5_button",
            onClick = { onOpenRouterPage(RouterPageTarget.WIFI_5) }
        )

        WifiActionCard(
            title = "شبكة الضيوف (Guest Wi-Fi)",
            subtitle = "تفعيل أو إيقاف شبكة مستقلة للضيوف وعزلها عن أجهزتك الشخصية.",
            icon = Icons.Default.Group,
            accent = MaterialTheme.colorScheme.primary,
            buttonText = "فتح إعدادات شبكة الضيوف",
            testTag = "wifi_open_guest_button",
            onClick = { onOpenRouterPage(RouterPageTarget.GUEST_WIFI) }
        )

        WifiActionCard(
            title = "خاصية WPS",
            subtitle = "تشغيل أو إيقاف الاتصال السريع عبر زر WPS في الراوتر.",
            icon = Icons.Default.PhonelinkSetup,
            accent = MaterialTheme.colorScheme.primary,
            buttonText = "فتح إعدادات WPS",
            testTag = "wifi_open_wps_button",
            onClick = { onOpenRouterPage(RouterPageTarget.WPS) }
        )
    }
}

@Composable
private fun WifiActionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    buttonText: String,
    testTag: String,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = accent.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.size(42.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(icon, contentDescription = null, tint = accent)
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = accent
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Button(
                onClick = onClick,
                colors = ButtonDefaults.buttonColors(containerColor = accent),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag(testTag)
            ) {
                Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(buttonText, fontWeight = FontWeight.Bold)
            }
        }
    }
}
