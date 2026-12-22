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
import com.example.router.RouterSecurityHelper
import com.example.ui.theme.Band24Color
import com.example.ui.theme.Band5Color
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.StatusWarning
import kotlinx.coroutines.launch

@Composable
fun DevicesTab(
    routerManager: RouterManager,
    sessionEngine: HuaweiSessionEngine,
    onOpenFallbackPage: (RouterPageTarget) -> Unit
) {
    val devices by routerManager.connectedDevices.collectAsState()
    val devicesIsStale by routerManager.devicesIsStale.collectAsState()
    val devicesErr by routerManager.devicesErrorMessage.collectAsState()
    val macFilterState by routerManager.macFilterState.collectAsState()
    val pendingDeviceMac by routerManager.pendingDeviceMac.collectAsState()
    val actionStatus by routerManager.actionStatus.collectAsState()
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var deviceToConfirm by remember { mutableStateOf<Pair<ConnectedDevice, Boolean>?>(null) } // device to isBlocked
    var deviceToSchedule by remember { mutableStateOf<ConnectedDevice?>(null) }
    var showOnlineOnly by remember { mutableStateOf(true) }

    val onlineDevices = remember(devices) { devices.filter { it.isActive } }
    val displayedDevices = remember(devices, showOnlineOnly, onlineDevices) {
        if (showOnlineOnly) onlineDevices else devices
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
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
                    else "متصل الآن: ${onlineDevices.size} • الإجمالي: ${devices.size} • محظور: ${macFilterState.rules.size}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            FilledTonalButton(
                onClick = {
                    if (!actionStatus.isBusy) {
                        sessionEngine.launchSyncAll()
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

        if (devices.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = showOnlineOnly,
                    onClick = { showOnlineOnly = true },
                    label = { Text("المتصلة الآن (${onlineDevices.size})") },
                    leadingIcon = { Icon(Icons.Default.Wifi, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("devices_filter_online")
                )
                FilterChip(
                    selected = !showOnlineOnly,
                    onClick = { showOnlineOnly = false },
                    label = { Text("الكل (${devices.size})") },
                    leadingIcon = { Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("devices_filter_all")
                )
            }
        }

        if (devicesIsStale || macFilterState.isStale) {
            Surface(
                color = StatusWarning.copy(alpha = 0.14f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.WarningAmber, contentDescription = null, tint = StatusWarning, modifier = Modifier.size(18.dp))
                    Text(
                        text = buildString {
                            append("قد تكون البيانات قديمة (فشل آخر تحديث)")
                            val reason = devicesErr ?: macFilterState.errorMessage
                            if (!reason.isNullOrBlank()) append(": $reason")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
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
                        text = "اضغط الزر بالأسفل ليسحب التطبيق الأجهزة وقواعد الحظر في نفس الوقت مباشرة من الراوتر.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Button(
                        onClick = {
                            if (!actionStatus.isBusy) {
                                sessionEngine.launchSyncAll()
                            }
                        },
                        enabled = !actionStatus.isBusy,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.Sync, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("سحب الأجهزة وقواعد الحظر", fontWeight = FontWeight.Bold)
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
                items(displayedDevices, key = { RouterSecurityHelper.normalizeMac(it.macAddress) }) { device ->
                    val normMac = RouterSecurityHelper.normalizeMac(device.macAddress)
                    val isBlocked = macFilterState.isMacBlocked(normMac)
                    val isThisRowPending = pendingDeviceMac == normMac
                    DeviceCard(
                        device = device,
                        isBlocked = isBlocked,
                        isPending = isThisRowPending,
                        globalCommandBusy = actionStatus.isBusy,
                        onCopy = { value, label ->
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboard?.setPrimaryClip(ClipData.newPlainText(label, value))
                            Toast.makeText(context, "تم نسخ $label", Toast.LENGTH_SHORT).show()
                        },
                        onToggleBlock = { deviceToConfirm = device to isBlocked },
                        onSchedule = { deviceToSchedule = device }
                    )
                }
            }
        }
    }

    deviceToConfirm?.let { (target, currentlyBlocked) ->
        AlertDialog(
            onDismissRequest = { deviceToConfirm = null },
            icon = {
                Icon(
                    imageVector = if (currentlyBlocked) Icons.Default.LockOpen else Icons.Default.Block,
                    contentDescription = null,
                    tint = if (currentlyBlocked) StatusOnline else MaterialTheme.colorScheme.error
                )
            },
            title = {
                Text(
                    text = if (currentlyBlocked) "إلغاء حظر الجهاز" else "حظر الجهاز داخل الراوتر",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    if (currentlyBlocked) {
                        "سيحذف التطبيق قاعدة MAC التالية من الراوتر ويتحقق بإعادة قراءة القائمة:\n${target.name}\n${target.macAddress}"
                    } else {
                        "سيضيف التطبيق عنوان MAC التالي إلى قائمة الحظر، ويفعّل الفلتر إن لزم الأمر، ثم يعيد قراءة القائمة للتأكد من قبول الراوتر:\n${target.name}\n${target.macAddress}"
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        deviceToConfirm = null
                        coroutineScope.launch {
                            val res = if (currentlyBlocked) {
                                sessionEngine.unblockDeviceMac(target.macAddress)
                            } else {
                                sessionEngine.blockDeviceMac(target.macAddress)
                            }
                            val msg = when (res) {
                                is RouterCommandResult.Success -> res.message
                                is RouterCommandResult.Failed -> res.message
                                is RouterCommandResult.SessionExpired -> res.message
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (currentlyBlocked) StatusOnline else MaterialTheme.colorScheme.error
                    )
                ) {
                    Text(if (currentlyBlocked) "تأكيد إلغاء الحظر" else "تأكيد الحظر")
                }
            },
            dismissButton = {
                TextButton(onClick = { deviceToConfirm = null }) { Text("إلغاء") }
            }
        )
    }
    deviceToSchedule?.let { targetDev ->
        val existingSchedule = routerManager.deviceSchedules.collectAsState().value.firstOrNull {
            RouterSecurityHelper.normalizeMac(it.macAddress) == RouterSecurityHelper.normalizeMac(targetDev.macAddress)
        }
        DeviceScheduleDialog(
            initial = existingSchedule,
            preselectedDevice = targetDev,
            devices = devices,
            onDismiss = { deviceToSchedule = null },
            onSave = { saved ->
                routerManager.upsertDeviceSchedule(saved)
                deviceToSchedule = null
                Toast.makeText(
                    context,
                    "تم حفظ موعد ${saved.deviceName}: ${com.example.router.DeviceScheduleEvaluator.windowDescriptionAr(saved)}",
                    Toast.LENGTH_LONG
                ).show()
            }
        )
    }
}

@Composable
private fun DeviceCard(
    device: ConnectedDevice,
    isBlocked: Boolean,
    isPending: Boolean,
    globalCommandBusy: Boolean,
    onCopy: (String, String) -> Unit,
    onToggleBlock: () -> Unit,
    onSchedule: () -> Unit
) {
    val badgeColor = when (device.connectionType) {
        "5GHz" -> Band5Color
        "2.4GHz" -> Band24Color
        else -> MaterialTheme.colorScheme.primary
    }

    Card(
        modifier = Modifier.fillMaxWidth().testTag("device_card_${device.macAddress}"),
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
                        tint = if (isBlocked) MaterialTheme.colorScheme.error else badgeColor
                    )
                    Text(text = device.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (!device.isActive) {
                        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp)) {
                            Text(
                                text = "غير متصل",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    if (isBlocked) {
                        Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(8.dp)) {
                            Text(
                                text = "محظور",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                                fontWeight = FontWeight.Bold
                            )
                        }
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
                TextButton(
                    onClick = onSchedule,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("device_schedule_${device.macAddress}")
                ) {
                    Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("موعد")
                }
                TextButton(onClick = { onCopy(device.macAddress, "عنوان MAC") }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("نسخ")
                }
                Spacer(modifier = Modifier.width(4.dp))
                // Single Block / Unblock action matching live router MAC filter rules; spinner strictly on this row!
                FilledTonalButton(
                    onClick = onToggleBlock,
                    enabled = !isPending && !globalCommandBusy,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("device_toggle_block_${device.macAddress}"),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (isBlocked) StatusOnline.copy(alpha = 0.16f) else MaterialTheme.colorScheme.errorContainer,
                        contentColor = if (isBlocked) StatusOnline else MaterialTheme.colorScheme.error
                    )
                ) {
                    if (isPending) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = if (isBlocked) StatusOnline else MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (isBlocked) "جارِ الفك..." else "جارِ الحظر...")
                    } else {
                        Icon(
                            imageVector = if (isBlocked) Icons.Default.LockOpen else Icons.Default.Block,
                            contentDescription = if (isBlocked) "إلغاء حظر الجهاز" else "حظر الجهاز",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(if (isBlocked) "إلغاء الحظر" else "حظر الجهاز")
                    }
                }
            }
        }
    }
}
