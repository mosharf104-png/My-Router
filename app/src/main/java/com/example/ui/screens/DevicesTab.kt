package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.router.ConnectedDevice
import com.example.router.HuaweiSessionEngine
import com.example.router.RouterCommandResult
import com.example.router.RouterManager
import com.example.router.RouterPageTarget
import com.example.ui.theme.Band24Color
import com.example.ui.theme.Band5Color
import kotlinx.coroutines.launch

@Composable
fun DevicesTab(
    routerManager: RouterManager,
    sessionEngine: HuaweiSessionEngine,
    onOpenFallbackPage: (RouterPageTarget) -> Unit
) {
    val devices by routerManager.connectedDevices.collectAsState()
    val actionStatus by routerManager.actionStatus.collectAsState()
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var deviceToBlock by remember { mutableStateOf<ConnectedDevice?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "الأجهزة المتصلة بالراوتر",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = if (devices.isEmpty()) "اضغط تحديث لسحب القائمة الحقيقية"
                    else "متصل الآن: ${devices.size} جهاز حقيقي",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            FilledTonalButton(
                onClick = {
                    if (!actionStatus.isBusy) {
                        coroutineScope.launch {
                            sessionEngine.refreshSection(RouterPageTarget.CONNECTED_DEVICES)
                        }
                    }
                },
                enabled = !actionStatus.isBusy,
                modifier = Modifier.heightIn(min = 48.dp).testTag("devices_sync_button"),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("تحديث")
            }
        }

        if (devices.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Default.DevicesOther, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(52.dp))
                    Text("لا توجد أجهزة مقروءة بعد", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        text = "اضغط الزر بالأسفل ليسحب التطبيق قائمة الأجهزة المتصلة فعليًا (الاسم وIP وMAC) ويعرضها هنا مباشرة.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Button(
                        onClick = {
                            if (!actionStatus.isBusy) {
                                coroutineScope.launch {
                                    sessionEngine.refreshSection(RouterPageTarget.CONNECTED_DEVICES)
                                }
                            }
                        },
                        enabled = !actionStatus.isBusy,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.Sync, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("سحب الأجهزة الآن داخل التطبيق", fontWeight = FontWeight.Bold)
                    }
                    TextButton(
                        onClick = { onOpenFallbackPage(RouterPageTarget.CONNECTED_DEVICES) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("عرض الجدول الأصلي (احتياطي)")
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(devices, key = { it.macAddress }) { device ->
                    DeviceCard(
                        device = device,
                        busy = actionStatus.isBusy,
                        onCopy = { value, label ->
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboard?.setPrimaryClip(ClipData.newPlainText(label, value))
                            Toast.makeText(context, "تم نسخ $label", Toast.LENGTH_SHORT).show()
                        },
                        onBlock = { deviceToBlock = device }
                    )
                }
            }
        }
    }

    deviceToBlock?.let { target ->
        AlertDialog(
            onDismissRequest = { deviceToBlock = null },
            icon = { Icon(Icons.Default.Block, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("حظر الجهاز داخل الراوتر", fontWeight = FontWeight.Bold) },
            text = {
                Text("سيضيف التطبيق عنوان MAC التالي إلى قائمة الحظر (MAC Filter) داخل راوترك مباشرة:\n${target.name}\n${target.macAddress}")
            },
            confirmButton = {
                Button(
                    onClick = {
                        deviceToBlock = null
                        coroutineScope.launch {
                            val res = sessionEngine.blockDeviceMac(target.macAddress)
                            val msg = when (res) {
                                is RouterCommandResult.Success -> res.message
                                is RouterCommandResult.Failed -> res.message
                                is RouterCommandResult.SessionExpired -> res.message
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("تأكيد الحظر")
                }
            },
            dismissButton = {
                TextButton(onClick = { deviceToBlock = null }) { Text("إلغاء") }
            }
        )
    }
}

@Composable
private fun DeviceCard(
    device: ConnectedDevice,
    busy: Boolean,
    onCopy: (String, String) -> Unit,
    onBlock: () -> Unit
) {
    val badgeColor = when (device.connectionType) {
        "5GHz" -> Band5Color
        "2.4GHz" -> Band24Color
        else -> MaterialTheme.colorScheme.primary
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (device.connectionType == "LAN") Icons.Default.Computer else Icons.Default.Smartphone,
                        contentDescription = null,
                        tint = badgeColor
                    )
                    Text(text = device.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                Surface(color = badgeColor, shape = RoundedCornerShape(8.dp)) {
                    Text(
                        text = device.connectionType,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(text = "IP: ${device.ipAddress}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(text = "MAC: ${device.macAddress}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { onCopy(device.macAddress, "عنوان MAC") }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("نسخ MAC")
                }
                Spacer(modifier = Modifier.width(4.dp))
                FilledTonalButton(
                    onClick = onBlock,
                    enabled = !busy,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Icon(Icons.Default.Block, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("حظر الجهاز")
                }
            }
        }
    }
}
