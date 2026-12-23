package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.analytics.AdAnalyticsRepository
import com.example.analytics.AdBanner
import com.example.router.HuaweiSessionEngine
import com.example.router.RebootStage
import com.example.router.RouterAuthState
import com.example.router.RouterManager
import com.example.router.RouterPageTarget
import com.example.router.RouterSecurityHelper
import com.example.ui.theme.*
import kotlinx.coroutines.launch

@Composable
fun DashboardTab(
    routerManager: RouterManager,
    sessionEngine: HuaweiSessionEngine,
    adAnalyticsRepository: AdAnalyticsRepository,
    activeBanners: List<AdBanner>,
    onOpenFallbackPage: (RouterPageTarget) -> Unit,
    onShowDebug: () -> Unit
) {
    val info by routerManager.liveRouterInfo.collectAsState()
    val detectedRouter by routerManager.detectedRouterState.collectAsState()
    val snapshot by routerManager.networkSnapshot.collectAsState()
    val probe by routerManager.probeResult.collectAsState()
    val authState by routerManager.authState.collectAsState()
    val gateway by routerManager.gatewayIp.collectAsState()
    val actionStatus by routerManager.actionStatus.collectAsState()
    val devices by routerManager.connectedDevices.collectAsState()
    val bands by routerManager.liveWifiBands.collectAsState()
    val rebootProgress by routerManager.rebootProgress.collectAsState()
    val lastSyncDurationMs by routerManager.lastSyncDurationMs.collectAsState()
    val coroutineScope = rememberCoroutineScope()

    var showRebootConfirm by remember { mutableStateOf(false) }

    val activeUser = (authState as? RouterAuthState.Authenticated)?.username ?: "admin"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Live Session Header Card
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Brush.linearGradient(listOf(WEPurpleDark, WEPurple, WEPurpleLight)))
                .padding(20.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = info.routerModel ?: "${detectedRouter.profile.brand} ${detectedRouter.profile.model}",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White
                        )
                        Text(
                            text = "البوابة: $gateway • المستخدم: $activeUser",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.85f)
                        )
                    }
                    Surface(color = Color.Black.copy(alpha = 0.25f), shape = RoundedCornerShape(50)) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (snapshot.isWifiConnected) StatusOnline else StatusOffline)
                            )
                            Text(
                                text = if (snapshot.isWifiConnected) "متصل" else "منقطع",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }
                }

                // Compact Live Summary Strip
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HeaderStatChip(label = "الأجهزة", value = "${devices.size}", modifier = Modifier.weight(1f))
                    HeaderStatChip(label = "شبكات Wi-Fi", value = "${bands.size}", modifier = Modifier.weight(1f))
                    HeaderStatChip(
                        label = "حالة الخط",
                        value = if (info.snrDownDb != null) info.lineHealthLabel.substringBefore(" ") else "—",
                        modifier = Modifier.weight(1f)
                    )
                }

                if (info.lastUpdatedAt != null) {
                    Text(
                        text = "آخر مزامنة حية: ${info.lastUpdatedAt}" +
                            (lastSyncDurationMs?.let { " • خلال ${it}ms" } ?: ""),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.8f)
                    )
                }
            }
        }

        // Compact Direct Advertiser Banners (DASHBOARD_TOP or ALL_SCREENS)
        val topBanners = activeBanners.filter {
            com.example.analytics.AdPlacement.fromWire(it.placement).matches(com.example.analytics.AdPlacement.DASHBOARD_TOP)
        }
        if (topBanners.isNotEmpty()) {
            DirectAdBannerList(
                banners = topBanners,
                repository = adAnalyticsRepository
            )
        }

        // Real-time background action / sync feedback banner
        actionStatus.message?.let { msg ->
            Surface(
                color = when {
                    actionStatus.isError -> MaterialTheme.colorScheme.errorContainer
                    actionStatus.isBusy -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                    else -> StatusOnline.copy(alpha = 0.14f)
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (actionStatus.isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            imageVector = if (actionStatus.isError) Icons.Default.ErrorOutline else Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = if (actionStatus.isError) MaterialTheme.colorScheme.error else StatusOnline
                        )
                    }
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (actionStatus.isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    if (actionStatus.isBusy) {
                        TextButton(
                            onClick = { sessionEngine.cancelCurrentOperation() },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("dashboard_cancel_sync_button")
                        ) {
                            Text("إيقاف", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // In-App Sync Actions Row (NEVER jumps out of the app!)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    if (!actionStatus.isBusy) {
                        sessionEngine.launchSyncAll()
                    }
                },
                enabled = !actionStatus.isBusy,
                modifier = Modifier.weight(1f).heightIn(min = 50.dp).testTag("dashboard_sync_all_button"),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                if (actionStatus.isBusy) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("جارِ السحب...", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                } else {
                    Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("تحديث البيانات", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            }

            OutlinedButton(
                onClick = {
                    if (!actionStatus.isBusy) {
                        coroutineScope.launch {
                            routerManager.probeGateway(gateway)
                            sessionEngine.refreshSection(RouterPageTarget.DSL_LINE)
                        }
                    }
                },
                enabled = !actionStatus.isBusy,
                modifier = Modifier.weight(1f).heightIn(min = 50.dp).testTag("dashboard_refresh_info_button"),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 10.dp)
            ) {
                Icon(Icons.Default.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("فحص الخط", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
        }

        // Dedicated Always-Visible VDSL2 Speed & SNR Card
        Card(
            modifier = Modifier.fillMaxWidth().testTag("dashboard_dsl_metrics_card"),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Speed, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("السرعة وجودة الخط (VDSL2)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    val healthColor = when {
                        info.lineHealthLabel.startsWith("ممتاز") -> StatusOnline
                        info.lineHealthLabel.startsWith("جيد") -> Band5Color
                        info.lineHealthLabel.startsWith("سيئ") || info.lineHealthLabel.startsWith("ضعيف") -> StatusOffline
                        else -> StatusWarning
                    }
                    Surface(
                        color = healthColor.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = info.lineHealthLabel,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = healthColor
                        )
                    }
                }

                // 2x2 Always-Visible Grid: Download, Upload, SNR Down, SNR Up
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LineSpeedTile(
                        title = "سرعة التنزيل",
                        value = formatSpeedPrimary(info.downstreamRateKbps),
                        subtitle = formatSpeedSubtitle(info.downstreamRateKbps, info.maxDownstreamKbps),
                        icon = Icons.Default.Download,
                        tint = StatusOnline,
                        modifier = Modifier.weight(1f).testTag("metric_download_speed")
                    )
                    LineSpeedTile(
                        title = "سرعة الرفع",
                        value = formatSpeedPrimary(info.upstreamRateKbps),
                        subtitle = formatSpeedSubtitle(info.upstreamRateKbps, info.maxUpstreamKbps),
                        icon = Icons.Default.Upload,
                        tint = Band5Color,
                        modifier = Modifier.weight(1f).testTag("metric_upload_speed")
                    )
                }

                val snrDownColor = snrTintColor(info.snrDownDb)
                val snrUpColor = snrTintColor(info.snrUpDb)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LineSpeedTile(
                        title = "تشويش التنزيل",
                        value = formatSnrDb(info.snrDownDb),
                        subtitle = info.attenuationDownDb?.let { "SNR • التوهين: $it dB" } ?: "SNR • هامش الضوضاء",
                        icon = Icons.Default.SignalCellularAlt,
                        tint = snrDownColor,
                        modifier = Modifier.weight(1f).testTag("metric_snr_down")
                    )
                    LineSpeedTile(
                        title = "تشويش الرفع",
                        value = formatSnrDb(info.snrUpDb),
                        subtitle = info.attenuationUpDb?.let { "SNR • التوهين: $it dB" } ?: "SNR • هامش الضوضاء",
                        icon = Icons.Default.SignalCellularAlt,
                        tint = snrUpColor,
                        modifier = Modifier.weight(1f).testTag("metric_snr_up")
                    )
                }

                // Clear SNR Reference Scale Card requested by the user
                SnrReferenceGuideCard(currentDownSnrRaw = info.snrDownDb)

                if (info.downstreamRateKbps == null && info.upstreamRateKbps == null && info.snrDownDb == null) {
                    Text(
                        text = "اضغط «فحص الخط» لقراءة سرعة التنزيل والرفع والتشويش (SNR) مباشرة من صفحة dslinfo.asp بالراوتر.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                val hasAnyLiveField = listOf(
                    info.softwareVersion, info.hardwareVersion, info.serialNumber,
                    info.uptime, info.wanIp, info.dslStatus,
                    info.downstreamRateKbps, info.upstreamRateKbps, info.snrDownDb
                ).any { !it.isNullOrBlank() }

                if (!hasAnyLiveField) {
                    info.extractionNote?.takeIf { it.isNotBlank() }?.let { note ->
                        Text(
                            text = "آخر فحص: $note",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                } else {
                    InfoRow("الطراز", info.routerModel ?: "Huawei DN8245V-56", Icons.Default.Router)
                    info.serialNumber?.let { InfoRow("الرقم التسلسلي (SN)", it, Icons.Default.QrCode) }
                    info.hardwareVersion?.let { InfoRow("إصدار العتاد", it, Icons.Default.Hardware) }
                    info.softwareVersion?.let { InfoRow("إصدار البرنامج", it, Icons.Default.Memory) }
                    val safeStatus = listOf(info.dslStatus, info.wanStatus)
                        .firstOrNull { RouterSecurityHelper.isValidStatusLabel(it) } ?: "—"
                    InfoRow("حالة خط DSL / WAN", safeStatus, Icons.Default.CheckCircle)
                    info.wanIp?.let { InfoRow("عنوان WAN IP", it, Icons.Default.Language) }
                    info.uptime?.let { InfoRow("مدة التشغيل", it, Icons.Default.Timer) }
                    info.maxDownstreamKbps?.let { InfoRow("أقصى سرعة تنزيل للخط", formatSpeedWithMbps(it), Icons.AutoMirrored.Filled.TrendingUp) }
                    info.maxUpstreamKbps?.let { InfoRow("أقصى سرعة رفع للخط", formatSpeedWithMbps(it), Icons.AutoMirrored.Filled.TrendingUp) }
                    info.attenuationDownDb?.let { InfoRow("التوهين تنزيل (Attenuation)", formatSnrDb(it), Icons.Default.Timeline) }
                    info.attenuationUpDb?.let { InfoRow("التوهين رفع (Attenuation)", formatSnrDb(it), Icons.Default.Timeline) }
                }
            }
        }

        // Real Local Wi-Fi Telemetry Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Wifi, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text("اتصال هاتفك بالراوتر", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                InfoRow("عنوان الهاتف (Local IP)", snapshot.localIp ?: "غير متاح", Icons.Default.PhoneAndroid)
                InfoRow("سرعة ربط الواي فاي", snapshot.wifiLinkSpeedMbps?.let { "$it Mbps" } ?: "—", Icons.Default.Speed)
                InfoRow(
                    "التردد",
                    snapshot.wifiFrequencyMhz?.let { "${if (it >= 4900) "5GHz" else "2.4GHz"} ($it MHz)" } ?: "—",
                    Icons.Default.CellTower
                )
                probe?.let { p ->
                    InfoRow(
                        "استجابة الراوتر",
                        when {
                            p.httpsReachable -> "HTTPS ${p.httpsLatencyMs ?: 0}ms"
                            p.httpReachable -> "HTTP ${p.httpLatencyMs ?: 0}ms"
                            else -> "فحص مباشر"
                        },
                        Icons.Default.NetworkCheck,
                        valueColor = if (p.preferredUrl != null) StatusOnline else StatusWarning
                    )
                }
            }
        }

        // Real In-App Reboot Card (executes directly inside the app!)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f))
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.PowerSettingsNew, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    Text(
                        "إعادة تشغيل الراوتر (Reboot)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Text(
                    text = "يرسل أمر إعادة الإقلاع الحقيقي مباشرة إلى reset.asp ويتحقق من انقطاع الراوتر ثم عودته للعمل.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (rebootProgress.stage != RebootStage.IDLE && !rebootProgress.message.isNullOrBlank()) {
                    Surface(
                        color = when (rebootProgress.stage) {
                            RebootStage.COMPLETED_BACK_ONLINE -> StatusOnline.copy(alpha = 0.16f)
                            RebootStage.FAILED, RebootStage.UNVERIFIED_TIMEOUT -> StatusWarning.copy(alpha = 0.16f)
                            else -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = rebootProgress.message ?: "",
                            modifier = Modifier.padding(10.dp),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                Button(
                    onClick = { showRebootConfirm = true },
                    enabled = !actionStatus.isBusy,
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("dashboard_reboot_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("إعادة تشغيل الراوتر الآن", fontWeight = FontWeight.Bold)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(
                onClick = onShowDebug,
                modifier = Modifier.heightIn(min = 48.dp).testTag("dashboard_debug_button")
            ) {
                Icon(Icons.Default.BugReport, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("سجل التشخيص")
            }
            TextButton(
                onClick = { onOpenFallbackPage(RouterPageTarget.DEVICE_INFO) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("dashboard_fallback_web_button")
            ) {
                Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("الصفحة الأصلية (احتياطي)")
            }
        }

        // Optional Direct Advertiser Banners (DASHBOARD_BOTTOM)
        val bottomBanners = activeBanners.filter {
            com.example.analytics.AdPlacement.fromWire(it.placement) == com.example.analytics.AdPlacement.DASHBOARD_BOTTOM
        }
        if (bottomBanners.isNotEmpty()) {
            DirectAdBannerList(
                banners = bottomBanners,
                repository = adAnalyticsRepository
            )
        }
    }

    if (showRebootConfirm) {
        AlertDialog(
            onDismissRequest = { showRebootConfirm = false },
            icon = { Icon(Icons.Default.PowerSettingsNew, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("تأكيد إعادة تشغيل الراوتر", fontWeight = FontWeight.Bold) },
            text = {
                Text("سيتم إرسال أمر إعادة تشغيل حقيقي مباشرة إلى راوتر Huawei DN8245V-56 الآن. سينقطع الإنترنت لمدة دقيقة تقريبًا.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRebootConfirm = false
                        coroutineScope.launch { sessionEngine.rebootRouter() }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("إعادة التشغيل الآن")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRebootConfirm = false }) { Text("إلغاء") }
            }
        )
    }
}

@Composable
private fun HeaderStatChip(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        color = Color.Black.copy(alpha = 0.22f),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(text = value, color = Color.White, fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            Text(text = label, color = Color.White.copy(alpha = 0.78f), style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

@Composable
fun InfoRow(
    label: String,
    value: String,
    icon: ImageVector,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(0.46f)
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = valueColor,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(0.54f)
        )
    }
}

@Composable
private fun SnrReferenceGuideCard(currentDownSnrRaw: String?) {
    val snrVal = RouterSecurityHelper.normalizeDbMetric(currentDownSnrRaw)?.toDoubleOrNull()
    val tiers = listOf(
        Triple("أقل من 6 dB", "سيئ (تقطيع)", StatusOffline) to (snrVal != null && snrVal < 6.0),
        Triple("6 – 10 dB", "طبيعي / مقبول", StatusWarning) to (snrVal != null && snrVal >= 6.0 && snrVal < 10.0),
        Triple("10 – 15 dB", "جيد ومستقر", Band5Color) to (snrVal != null && snrVal >= 10.0 && snrVal < 15.0),
        Triple("أعلى من 15 dB", "ممتاز", StatusOnline) to (snrVal != null && snrVal >= 15.0)
    )
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().testTag("snr_reference_guide_card")
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "دليل قيم التشويش (SNR Margin) — كلما زاد كان الخط أثبت:",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            tiers.chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    pair.forEach { (meta, isActive) ->
                        val (range, label, color) = meta
                        Surface(
                            color = if (isActive) color.copy(alpha = 0.22f) else MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(color)
                                )
                                Column {
                                    Text(
                                        text = label + if (isActive) " (خطك)" else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (isActive) FontWeight.ExtraBold else FontWeight.SemiBold,
                                        color = if (isActive) color else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = range,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LineSpeedTile(
    title: String,
    value: String,
    subtitle: String? = null,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        color = tint.copy(alpha = 0.12f),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
                Text(
                    title,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
                color = tint,
                maxLines = 1
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

private fun formatSpeedPrimary(raw: String?): String {
    if (raw.isNullOrBlank()) return "—"
    val clean = raw.trim()
    val num = Regex("(\\d+(?:\\.\\d+)?)").find(clean)?.value?.toDoubleOrNull() ?: return clean
    return if (clean.contains("mbps", ignoreCase = true)) {
        String.format(java.util.Locale.US, "%.1f Mbps", num)
    } else {
        val mbps = num / 1000.0
        if (mbps >= 1.0) {
            String.format(java.util.Locale.US, "%.1f Mbps", mbps)
        } else {
            "${num.toLong()} kbps"
        }
    }
}

private fun formatSpeedSubtitle(currentRaw: String?, maxRaw: String?): String {
    val curNum = currentRaw?.let { Regex("(\\d+(?:\\.\\d+)?)").find(it)?.value?.toDoubleOrNull() }
    val maxNum = maxRaw?.let { Regex("(\\d+(?:\\.\\d+)?)").find(it)?.value?.toDoubleOrNull() }
    return when {
        maxNum != null -> {
            val maxMbps = if (maxRaw.contains("mbps", ignoreCase = true)) maxNum else maxNum / 1000.0
            String.format(java.util.Locale.US, "أقصى تحمل للخط: %.1fM", maxMbps)
        }
        curNum != null && !currentRaw.contains("mbps", ignoreCase = true) -> "${curNum.toLong()} kbps"
        else -> "بانتظار القراءة"
    }
}

private fun formatSnrDb(raw: String?): String {
    val norm = RouterSecurityHelper.normalizeDbMetric(raw) ?: return "—"
    return "$norm dB"
}

private fun snrTintColor(raw: String?): Color {
    val num = RouterSecurityHelper.normalizeDbMetric(raw)?.toDoubleOrNull() ?: return StatusWarning
    return when {
        num >= 15.0 -> StatusOnline
        num >= 10.0 -> Band5Color
        num >= 6.0 -> StatusWarning
        else -> StatusOffline
    }
}

private fun formatSpeedWithMbps(raw: String?): String {
    if (raw.isNullOrBlank()) return "—"
    val clean = raw.trim()
    val num = Regex("(\\d+(?:\\.\\d+)?)").find(clean)?.value?.toDoubleOrNull() ?: return clean
    return if (clean.contains("mbps", ignoreCase = true)) {
        String.format(java.util.Locale.US, "%.1f Mbps", num)
    } else {
        // Huawei DSL rates are reported in kbps
        val mbps = num / 1000.0
        if (mbps >= 1.0) {
            String.format(java.util.Locale.US, "%.1f Mbps (%d kbps)", mbps, num.toLong())
        } else {
            "${num.toLong()} kbps"
        }
    }
}
