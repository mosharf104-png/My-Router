package com.example.ui.screens

import android.widget.Toast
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.router.ConnectedDevice
import com.example.router.DeviceSchedule
import com.example.router.DeviceScheduleEvaluator
import com.example.router.HuaweiSessionEngine
import com.example.router.RouterCommandResult
import com.example.router.RouterManager
import com.example.router.RouterPageTarget
import com.example.router.RouterSecurityHelper
import com.example.ui.theme.StatusOffline
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.StatusWarning
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ParentalControlCard(
    routerManager: RouterManager,
    sessionEngine: HuaweiSessionEngine,
    onOpenFallbackPage: (RouterPageTarget) -> Unit
) {
    val context = LocalContext.current
    val schedules by routerManager.deviceSchedules.collectAsState()
    val devices by routerManager.connectedDevices.collectAsState()
    val macState by routerManager.macFilterState.collectAsState()
    val probeState by routerManager.parentalControlStatus.collectAsState()
    val actionStatus by routerManager.actionStatus.collectAsState()
    val coroutineScope = rememberCoroutineScope()

    var showDialog by remember { mutableStateOf(false) }
    var editingSchedule by remember { mutableStateOf<DeviceSchedule?>(null) }
    var deleteCandidate by remember { mutableStateOf<DeviceSchedule?>(null) }

    fun showToast(res: RouterCommandResult) {
        val msg = when (res) {
            is RouterCommandResult.Success -> res.message
            is RouterCommandResult.Failed -> res.message
            is RouterCommandResult.SessionExpired -> res.message
        }
        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
    }

    Card(
        modifier = Modifier.fillMaxWidth().testTag("parental_control_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                    Icon(Icons.Default.ChildCare, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column {
                        Text(
                            text = "الرقابة الأبوية وجدولة الأجهزة",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (schedules.isEmpty()) "حفظ المواعيد داخل الراوتر لتعمل بدون التطبيق"
                            else "${schedules.count { it.enabled }} جدول نشط • ${schedules.count { it.routerSyncedAt != null }} محفوظ بالراوتر",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(
                    onClick = {
                        if (!actionStatus.isBusy) {
                            coroutineScope.launch {
                                showToast(sessionEngine.probeParentalControlPage())
                            }
                        }
                    },
                    enabled = !actionStatus.isBusy,
                    modifier = Modifier.testTag("parental_probe_button")
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "فحص حالة الرقابة الأبوية")
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Schedule, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Text(
                        text = probeState.statusNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            if (schedules.isEmpty()) {
                Text(
                    text = "لا توجد مواعيد محفوظة بعد. أضف موعدًا لتحديد وقت الحظر/الفتح ثم اضغط «حفظ بالراوتر» ليعمل تلقائيًا بدون ما يكون التطبيق مفتوحًا.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val now = Calendar.getInstance()
                schedules.forEach { schedule ->
                    val shouldBlock = DeviceScheduleEvaluator.shouldBeBlockedNow(schedule, now)
                    val actuallyBlocked = !schedule.isAllDevices && macState.isMacBlocked(schedule.macAddress)
                    val allowedSummary = DeviceScheduleEvaluator.allowedWindowsSummaryAr(schedule)
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().testTag("schedule_item_${schedule.macAddress}")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = schedule.deviceName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (schedule.isAllDevices) "النطاق: كل الأجهزة" else schedule.macAddress,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = schedule.enabled,
                                    onCheckedChange = { routerManager.toggleDeviceSchedule(schedule.id, it) },
                                    modifier = Modifier.testTag("schedule_toggle_${schedule.macAddress}")
                                )
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    color = if (shouldBlock && schedule.enabled) StatusOffline.copy(alpha = 0.16f) else StatusOnline.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = when {
                                            !schedule.enabled -> "متوقف"
                                            shouldBlock -> "وقت الحظر الآن"
                                            else -> "وقت السماح الآن"
                                        },
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (!schedule.enabled) MaterialTheme.colorScheme.onSurfaceVariant else if (shouldBlock) StatusOffline else StatusOnline
                                    )
                                }
                                if (schedule.routerSyncedAt != null) {
                                    Surface(
                                        color = StatusOnline.copy(alpha = 0.16f),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(
                                            text = "محفوظ بالراوتر • ${schedule.routerSyncedAt}",
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = StatusOnline
                                        )
                                    }
                                } else if (!schedule.isAllDevices) {
                                    Surface(
                                        color = if (actuallyBlocked) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surface,
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(
                                            text = if (actuallyBlocked) "بالراوتر: محظور" else "بالراوتر: مفتوح",
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (actuallyBlocked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            Text(
                                text = "${DeviceScheduleEvaluator.windowDescriptionAr(schedule)} • ${DeviceScheduleEvaluator.daysSummaryAr(schedule.daysOfWeek)}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "مسموح بالنت على الراوتر: $allowedSummary",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = DeviceScheduleEvaluator.nextActionHintAr(schedule, now) +
                                    (schedule.lastExecutedAt?.let { " • آخر تنفيذ: $it" } ?: ""),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Button(
                                    onClick = {
                                        if (!actionStatus.isBusy) {
                                            coroutineScope.launch {
                                                showToast(sessionEngine.syncScheduleToRouterNativeParentalControl(schedule))
                                            }
                                        }
                                    },
                                    enabled = !actionStatus.isBusy && schedule.enabled,
                                    modifier = Modifier.weight(1.2f).heightIn(min = 48.dp).testTag("schedule_sync_router_${schedule.macAddress}"),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp)
                                ) {
                                    Icon(Icons.Default.Router, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("حفظ بالراوتر", maxLines = 1, softWrap = false)
                                }
                                if (!schedule.isAllDevices) {
                                    FilledTonalButton(
                                        onClick = {
                                            if (!actionStatus.isBusy) {
                                                coroutineScope.launch {
                                                    showToast(sessionEngine.applyScheduleNow(schedule))
                                                }
                                            }
                                        },
                                        enabled = !actionStatus.isBusy && schedule.enabled,
                                        modifier = Modifier.weight(0.9f).heightIn(min = 48.dp).testTag("schedule_apply_${schedule.macAddress}"),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 6.dp)
                                    ) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(2.dp))
                                        Text("فوري", maxLines = 1, softWrap = false)
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        editingSchedule = schedule
                                        showDialog = true
                                    },
                                    modifier = Modifier.testTag("schedule_edit_${schedule.macAddress}")
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = "تعديل الموعد")
                                }
                                IconButton(
                                    onClick = { deleteCandidate = schedule },
                                    modifier = Modifier.testTag("schedule_delete_${schedule.macAddress}")
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "حذف الموعد", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        editingSchedule = null
                        showDialog = true
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("parental_add_schedule_button"),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Default.AddAlarm, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("إضافة موعد جديد", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                }
                OutlinedButton(
                    onClick = { onOpenFallbackPage(RouterPageTarget.PARENTAL_CONTROL) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("parental_open_router_page_button"),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Default.OpenInBrowser, contentDescription = "فتح صفحة الرقابة الأبوية بالراوتر", modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("صفحة الراوتر", maxLines = 1, softWrap = false)
                }
            }
        }
    }

    if (showDialog) {
        DeviceScheduleDialog(
            initial = editingSchedule,
            preselectedDevice = null,
            devices = devices,
            onDismiss = { showDialog = false },
            onSave = { saved ->
                routerManager.upsertDeviceSchedule(saved)
                showDialog = false
                Toast.makeText(
                    context,
                    "تم حفظ موعد ${saved.deviceName}: ${DeviceScheduleEvaluator.windowDescriptionAr(saved)}",
                    Toast.LENGTH_LONG
                ).show()
            }
        )
    }

    deleteCandidate?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            title = { Text("حذف الموعد", fontWeight = FontWeight.Bold) },
            text = { Text("هل تريد حذف الجدول الزمني للجهاز ${target.deviceName}؟") },
            confirmButton = {
                Button(
                    onClick = {
                        routerManager.deleteDeviceSchedule(target.id)
                        deleteCandidate = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("حذف") }
            },
            dismissButton = {
                TextButton(onClick = { deleteCandidate = null }) { Text("إلغاء") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeviceScheduleDialog(
    initial: DeviceSchedule? = null,
    preselectedDevice: ConnectedDevice? = null,
    devices: List<ConnectedDevice>,
    onDismiss: () -> Unit,
    onSave: (DeviceSchedule) -> Unit
) {
    var applyScope by remember {
        mutableStateOf(
            if (preselectedDevice != null) DeviceSchedule.SCOPE_SPECIFIED
            else initial?.applyScope ?: DeviceSchedule.SCOPE_SPECIFIED
        )
    }
    var deviceName by remember {
        mutableStateOf(initial?.deviceName ?: preselectedDevice?.name ?: "")
    }
    var macInput by remember {
        mutableStateOf(
            if (initial?.isAllDevices == true) ""
            else initial?.macAddress ?: preselectedDevice?.macAddress ?: ""
        )
    }
    var blockHour by remember { mutableIntStateOf(initial?.blockHour ?: 23) }
    var blockMinute by remember { mutableIntStateOf(initial?.blockMinute ?: 0) }
    var unblockHour by remember { mutableIntStateOf(initial?.unblockHour ?: 7) }
    var unblockMinute by remember { mutableIntStateOf(initial?.unblockMinute ?: 0) }
    var selectedDays by remember { mutableStateOf(initial?.daysOfWeek ?: DeviceSchedule.ALL_DAYS) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (initial == null) "إضافة موعد حظر وفتح تلقائي" else "تعديل موعد الجهاز",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("تطبيق الموعد على:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = applyScope == DeviceSchedule.SCOPE_SPECIFIED,
                        onClick = { applyScope = DeviceSchedule.SCOPE_SPECIFIED; errorMsg = null },
                        label = { Text("جهاز محدد") },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                    FilterChip(
                        selected = applyScope == DeviceSchedule.SCOPE_ALL,
                        onClick = {
                            applyScope = DeviceSchedule.SCOPE_ALL
                            if (deviceName.isBlank()) deviceName = "كل الأجهزة"
                            errorMsg = null
                        },
                        label = { Text("كل الأجهزة") },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }

                if (applyScope == DeviceSchedule.SCOPE_SPECIFIED && initial == null && preselectedDevice == null && devices.isNotEmpty()) {
                    Text("اختر جهازًا متصلًا:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        devices.take(6).forEach { dev ->
                            val isSel = RouterSecurityHelper.normalizeMac(macInput) == RouterSecurityHelper.normalizeMac(dev.macAddress)
                            FilterChip(
                                selected = isSel,
                                onClick = {
                                    deviceName = dev.name
                                    macInput = dev.macAddress
                                    errorMsg = null
                                },
                                label = { Text(dev.name.take(16), maxLines = 1) }
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = deviceName,
                    onValueChange = { deviceName = it },
                    label = { Text(if (applyScope == DeviceSchedule.SCOPE_ALL) "وصف الموعد" else "اسم الجهاز") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("schedule_name_input"),
                    shape = RoundedCornerShape(10.dp)
                )
                if (applyScope == DeviceSchedule.SCOPE_SPECIFIED) {
                    OutlinedTextField(
                        value = macInput,
                        onValueChange = { macInput = it; errorMsg = null },
                        label = { Text("عنوان MAC") },
                        placeholder = { Text("AA:BB:CC:DD:EE:FF") },
                        singleLine = true,
                        isError = errorMsg != null,
                        supportingText = errorMsg?.let { { Text(it) } },
                        modifier = Modifier.fillMaxWidth().testTag("schedule_mac_input"),
                        shape = RoundedCornerShape(10.dp)
                    )
                } else if (errorMsg != null) {
                    Text(
                        text = errorMsg.orEmpty(),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.labelSmall
                    )
                }

                // Quick time presets
                Text("قوالب جاهزة:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AssistChip(
                        onClick = { blockHour = 23; blockMinute = 0; unblockHour = 7; unblockMinute = 0 },
                        label = { Text("نوم 23→07") }
                    )
                    AssistChip(
                        onClick = { blockHour = 15; blockMinute = 0; unblockHour = 18; unblockMinute = 0 },
                        label = { Text("مذاكرة 15→18") }
                    )
                    AssistChip(
                        onClick = { blockHour = 0; blockMinute = 0; unblockHour = 6; unblockMinute = 0 },
                        label = { Text("فجر 00→06") }
                    )
                }

                HourStepperRow(
                    label = "ساعة الحظر",
                    hour = blockHour,
                    minute = blockMinute,
                    accent = StatusOffline,
                    onHourChange = { blockHour = it },
                    onToggleMinute = { blockMinute = if (blockMinute == 0) 30 else 0 }
                )
                HourStepperRow(
                    label = "ساعة الفتح",
                    hour = unblockHour,
                    minute = unblockMinute,
                    accent = StatusOnline,
                    onHourChange = { unblockHour = it },
                    onToggleMinute = { unblockMinute = if (unblockMinute == 0) 30 else 0 }
                )

                Text("الأيام:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilterChip(
                        selected = selectedDays.size == 7,
                        onClick = { selectedDays = DeviceSchedule.ALL_DAYS },
                        label = { Text("كل يوم") }
                    )
                    DeviceSchedule.ORDERED_DAYS_AR.forEach { (calDay, labelAr) ->
                        val active = calDay in selectedDays
                        FilterChip(
                            selected = active,
                            onClick = {
                                selectedDays = if (active && selectedDays.size > 1) selectedDays - calDay else selectedDays + calDay
                            },
                            label = { Text(labelAr) }
                        )
                    }
                }

                val preview = DeviceSchedule(
                    deviceName = deviceName.ifBlank { if (applyScope == DeviceSchedule.SCOPE_ALL) "كل الأجهزة" else "الجهاز" },
                    macAddress = if (applyScope == DeviceSchedule.SCOPE_ALL) DeviceSchedule.ALL_DEVICES_MAC else macInput.ifBlank { DeviceSchedule.ALL_DEVICES_MAC },
                    blockHour = blockHour,
                    blockMinute = blockMinute,
                    unblockHour = unblockHour,
                    unblockMinute = unblockMinute,
                    daysOfWeek = selectedDays,
                    applyScope = applyScope
                )
                Surface(
                    color = StatusWarning.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "${DeviceScheduleEvaluator.windowDescriptionAr(preview)} • ${DeviceScheduleEvaluator.daysSummaryAr(selectedDays)}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "على الراوتر (مسموح بالنت): ${DeviceScheduleEvaluator.allowedWindowsSummaryAr(preview)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val isAll = applyScope == DeviceSchedule.SCOPE_ALL
                    val normMac = if (isAll) {
                        DeviceSchedule.ALL_DEVICES_MAC
                    } else {
                        val m = RouterSecurityHelper.normalizeMac(macInput)
                        if (!RouterSecurityHelper.isValidMacAddress(m)) {
                            errorMsg = "أدخل عنوان MAC صحيح مثل AA:BB:CC:DD:EE:FF"
                            return@Button
                        }
                        m
                    }
                    if (blockHour == unblockHour && blockMinute == unblockMinute) {
                        errorMsg = "يجب أن تختلف ساعة الحظر عن ساعة الفتح"
                        return@Button
                    }
                    onSave(
                        DeviceSchedule(
                            id = initial?.id ?: UUID.randomUUID().toString(),
                            deviceName = deviceName.trim().ifBlank { if (isAll) "كل الأجهزة" else normMac },
                            macAddress = normMac,
                            blockHour = blockHour,
                            blockMinute = blockMinute,
                            unblockHour = unblockHour,
                            unblockMinute = unblockMinute,
                            daysOfWeek = selectedDays,
                            enabled = initial?.enabled ?: true,
                            applyScope = applyScope,
                            lastAction = initial?.lastAction,
                            lastExecutedAt = initial?.lastExecutedAt,
                            lastStatusMessage = initial?.lastStatusMessage,
                            routerSyncedAt = initial?.routerSyncedAt,
                            routerSyncNote = initial?.routerSyncNote
                        )
                    )
                },
                modifier = Modifier.testTag("schedule_save_button")
            ) { Text("حفظ الموعد") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("إلغاء") }
        }
    )
}

@Composable
private fun HourStepperRow(
    label: String,
    hour: Int,
    minute: Int,
    accent: androidx.compose.ui.graphics.Color,
    onHourChange: (Int) -> Unit,
    onToggleMinute: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = accent)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onClick = { onHourChange((hour + 23) % 24) }) {
                Icon(Icons.Default.Remove, contentDescription = "إنقاص الساعة")
            }
            TextButton(
                onClick = onToggleMinute,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(
                    text = DeviceScheduleEvaluator.formatTime(hour, minute),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = accent
                )
            }
            IconButton(onClick = { onHourChange((hour + 1) % 24) }) {
                Icon(Icons.Default.Add, contentDescription = "زيادة الساعة")
            }
        }
    }
}
