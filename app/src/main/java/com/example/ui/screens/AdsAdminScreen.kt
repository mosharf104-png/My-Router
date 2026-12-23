package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.credentials.CredentialManager
import com.example.analytics.AdAnalyticsRepository
import com.example.analytics.GoogleAuthHelper
import com.example.analytics.OwnerAnalyticsSummary
import com.example.analytics.SupportTicket
import com.example.analytics.TicketStatus
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.StatusWarning
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import java.util.Locale

private enum class AdminSection(val label: String) {
    STATS("الإحصائيات"),
    BANNER("البانر والواتساب"),
    INBOX("رسائل الدعم")
}

/**
 * Owner-only Admin Panel gated strictly behind Google Sign-In + Firestore isAdmin() rules.
 * Displays: Total Users, Online Now, DAU/MAU, Unique Banner Viewers, Impressions, Clicks, CTR,
 * Router Family Distribution, Remote Banner Editor, WhatsApp Support Setting, and Support Chat Inbox.
 * Never exposes owner email to non-admin users.
 */
@Composable
fun AdsAdminDialog(
    repository: AdAnalyticsRepository,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember {
        runCatching { CredentialManager.create(context) }.getOrNull()
    }
    val firebaseAvailable = repository.isAvailable

    var currentUser by remember {
        mutableStateOf(
            if (firebaseAvailable) runCatching { Firebase.auth.currentUser }.getOrNull() else null
        )
    }
    var isAdmin by remember { mutableStateOf(false) }
    var checkingAdmin by remember { mutableStateOf(false) }
    var authLoading by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }

    DisposableEffect(firebaseAvailable) {
        if (!firebaseAvailable) {
            onDispose { }
        } else {
            val listener = FirebaseAuth.AuthStateListener { auth -> currentUser = auth.currentUser }
            Firebase.auth.addAuthStateListener(listener)
            onDispose { Firebase.auth.removeAuthStateListener(listener) }
        }
    }

    LaunchedEffect(currentUser?.uid) {
        if (currentUser != null) {
            checkingAdmin = true
            isAdmin = repository.checkIsAdmin()
            checkingAdmin = false
        } else {
            isAdmin = false
        }
    }

    var section by remember { mutableStateOf(AdminSection.STATS) }
    var selectedTicket by remember { mutableStateOf<SupportTicket?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (selectedTicket != null) {
                            IconButton(onClick = { selectedTicket = null }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                            }
                        } else {
                            Icon(Icons.Default.AdminPanelSettings, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        }
                        Text(
                            text = if (selectedTicket != null) "الرد على المستخدم" else "لوحة الإدارة والإعلانات",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                    if (currentUser != null && credentialManager != null) {
                        IconButton(
                            onClick = {
                                GoogleAuthHelper.signOut(credentialManager, scope) {
                                    currentUser = null
                                    isAdmin = false
                                }
                            }
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "تسجيل خروج")
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "إغلاق")
                    }
                }
                HorizontalDivider()

                when {
                    !firebaseAvailable -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                Icons.Default.CloudOff,
                                contentDescription = null,
                                tint = StatusWarning,
                                modifier = Modifier.size(56.dp)
                            )
                            Text(
                                text = "لوحة الإدارة غير مفعّلة في هذه النسخة",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "تم بناء التطبيق بدون ملف إعداد Firebase (google-services.json). أضفه كسر GOOGLE_SERVICES_JSON على GitHub لتفعيل الإدارة والإعلانات والدعم.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(onClick = onDismiss, shape = RoundedCornerShape(12.dp)) {
                                Text("حسنًا")
                            }
                        }
                    }

                    currentUser == null -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                Icons.Default.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(56.dp)
                            )
                            Text(
                                text = "دخول المالك فقط",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "سجّل الدخول بحساب Google المالك لعرض الإحصائيات المباشرة، عدد مشاهدي البانر، تعديل الإعلانات، والرد على رسائل الدعم.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            authError?.let {
                                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                            Button(
                                onClick = {
                                    val cm = credentialManager ?: run {
                                        authError = "تعذر تشغيل خدمات Google على هذا الجهاز."
                                        return@Button
                                    }
                                    authLoading = true
                                    authError = null
                                    GoogleAuthHelper.onGoogleSignInClicked(
                                        context = context,
                                        credentialManager = cm,
                                        scope = scope,
                                        onAuthSuccess = {
                                            authLoading = false
                                            currentUser = runCatching { Firebase.auth.currentUser }.getOrNull()
                                        },
                                        onAuthError = { msg ->
                                            authLoading = false
                                            authError = msg
                                        },
                                        onAuthCancelled = { authLoading = false }
                                    )
                                },
                                enabled = !authLoading,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 50.dp)
                                    .testTag("admin_google_signin_button"),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                if (authLoading) {
                                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                                } else {
                                    Icon(Icons.Default.AccountCircle, contentDescription = null)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("تسجيل الدخول بحساب Google", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    checkingAdmin -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }

                    !isAdmin -> {
                        Box(
                            modifier = Modifier.fillMaxSize().padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Default.Block, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(48.dp))
                                Text("هذه اللوحة مخصصة لمالك التطبيق فقط", fontWeight = FontWeight.Bold)
                                Text(
                                    "يمكنك استخدام «الدعم والاقتراحات» لإرسال ملاحظتك أو مشكلة الراوتر.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    selectedTicket != null -> {
                        Column(modifier = Modifier.fillMaxSize()) {
                            // Status quick action bar for owner
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TicketStatus.entries.forEach { st ->
                                    val selected = selectedTicket!!.status == st.wireValue
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            scope.launch {
                                                repository.updateTicketStatus(selectedTicket!!.id, st)
                                                    .onSuccess {
                                                        selectedTicket = selectedTicket!!.copy(status = st.wireValue)
                                                        Toast.makeText(context, "تم تحديث الحالة إلى: ${st.labelAr}", Toast.LENGTH_SHORT).show()
                                                    }
                                            }
                                        },
                                        label = { Text(st.labelAr, maxLines = 1, softWrap = false) }
                                    )
                                }
                            }
                            Box(modifier = Modifier.weight(1f)) {
                                TicketConversationView(
                                    ticket = selectedTicket!!,
                                    repository = repository,
                                    senderRole = "ADMIN"
                                )
                            }
                        }
                    }

                    else -> {
                        TabRow(selectedTabIndex = section.ordinal) {
                            AdminSection.entries.forEach { s ->
                                Tab(
                                    selected = section == s,
                                    onClick = { section = s },
                                    text = { Text(s.label, maxLines = 1, softWrap = false) }
                                )
                            }
                        }
                        when (section) {
                            AdminSection.STATS -> AdminStatsSection(repository = repository)
                            AdminSection.BANNER -> AdminBannerEditorSection(repository = repository)
                            AdminSection.INBOX -> AdminSupportInboxSection(
                                repository = repository,
                                onOpenTicket = { selectedTicket = it }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminStatsSection(repository: AdAnalyticsRepository) {
    var summary by remember { mutableStateOf<OwnerAnalyticsSummary?>(null) }
    var loading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun refresh() {
        loading = true
        errorMsg = null
        scope.launch {
            repository.fetchOwnerAnalytics()
                .onSuccess { summary = it }
                .onFailure { errorMsg = it.localizedMessage ?: "تعذر تحميل الإحصائيات" }
            loading = false
        }
    }

    LaunchedEffect(Unit) { refresh() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("أرقام حية من التطبيق", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            OutlinedButton(onClick = { refresh() }, enabled = !loading, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Spacer(modifier = Modifier.width(4.dp))
                Text("تحديث")
            }
        }

        if (loading) {
            Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        errorMsg?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }

        summary?.let { s ->
            val ctr = if (s.totalBannerImpressions > 0) {
                String.format(Locale.US, "%.1f%%", (s.totalBannerClicks.toDouble() / s.totalBannerImpressions) * 100.0)
            } else "0.0%"

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AdminMetricTile("إجمالي المستخدمين", "${s.totalUsers}", MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                AdminMetricTile("متصلون الآن (5 د)", "${s.onlineNow}", StatusOnline, Modifier.weight(1f))
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AdminMetricTile("نشط اليوم (DAU)", "${s.dauToday}", MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                AdminMetricTile("نشط الشهر (MAU)", "${s.mauThisMonth}", MaterialTheme.colorScheme.secondary, Modifier.weight(1f))
            }

            HorizontalDivider()
            Text("أداء البانر الإعلاني المباشر", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AdminMetricTile("كام واحد شاف البانر", "${s.uniqueBannerViewers}", StatusOnline, Modifier.weight(1f))
                AdminMetricTile("إجمالي المشاهدات", "${s.totalBannerImpressions}", MaterialTheme.colorScheme.primary, Modifier.weight(1f))
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AdminMetricTile("النقرات (Clicks)", "${s.totalBannerClicks}", StatusWarning, Modifier.weight(1f))
                AdminMetricTile("نسبة النقر (CTR)", ctr, MaterialTheme.colorScheme.secondary, Modifier.weight(1f))
            }

            AdminMetricTile("رسائل دعم مفتوحة", "${s.openTicketsCount}", StatusWarning, Modifier.fillMaxWidth())

            if (s.routerFamilyCounts.isNotEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("توزيع عائلات الرواتر بين المستخدمين", fontWeight = FontWeight.Bold)
                        s.routerFamilyCounts.entries.sortedByDescending { it.value }.forEach { (fam, count) ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(fam, style = MaterialTheme.typography.bodySmall)
                                Text("$count", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminMetricTile(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold, color = color)
        }
    }
}

@Composable
private fun AdminBannerEditorSection(repository: AdAnalyticsRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var imageUrl by remember { mutableStateOf("") }
    var targetUrl by remember { mutableStateOf("") }
    var ctaLabel by remember { mutableStateOf("عرض التفاصيل") }
    var active by remember { mutableStateOf(true) }

    var waEnabled by remember { mutableStateOf(false) }
    var waNumber by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        repository.observeActiveBanner().collect { b ->
            if (b != null && title.isBlank()) {
                title = b.title
                description = b.description
                imageUrl = b.imageUrl
                targetUrl = b.targetUrl
                ctaLabel = b.ctaLabel.ifBlank { "عرض التفاصيل" }
                active = b.active
            }
        }
    }
    LaunchedEffect(Unit) {
        repository.fetchSupportConfig()?.let { cfg ->
            waEnabled = cfg.whatsappEnabled
            waNumber = cfg.whatsappNumber
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("إعلان البانر المباشر (يتحدث عند كل المستخدمين فورًا)", fontWeight = FontWeight.Bold)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("إظهار البانر في التطبيق")
            Switch(checked = active, onCheckedChange = { active = it })
        }
        OutlinedTextField(
            value = title,
            onValueChange = { title = it },
            label = { Text("عنوان الإعلان") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        )
        OutlinedTextField(
            value = description,
            onValueChange = { description = it },
            label = { Text("وصف مختصر (اختياري)") },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        )
        OutlinedTextField(
            value = imageUrl,
            onValueChange = { imageUrl = it },
            label = { Text("رابط صورة البانر (https://)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        )
        OutlinedTextField(
            value = targetUrl,
            onValueChange = { targetUrl = it },
            label = { Text("رابط المعلن عند الضغط (https://)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        )
        OutlinedTextField(
            value = ctaLabel,
            onValueChange = { ctaLabel = it },
            label = { Text("نص الزر") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        )
        Button(
            onClick = {
                saving = true
                statusMsg = null
                scope.launch {
                    val res = repository.saveAdBanner(title, description, imageUrl, targetUrl, ctaLabel, active)
                    saving = false
                    res.onSuccess {
                        statusMsg = "تم حفظ البانر المباشر وتفعيله بنجاح"
                        Toast.makeText(context, statusMsg, Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        statusMsg = err.localizedMessage ?: "تعذر حفظ البانر"
                    }
                }
            },
            enabled = !saving,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("حفظ ونشر البانر", fontWeight = FontWeight.Bold)
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
        Text("إعداد واتساب الدعم (اختياري)", fontWeight = FontWeight.Bold)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("إظهار زر واتساب في الدعم")
            Switch(checked = waEnabled, onCheckedChange = { waEnabled = it })
        }
        OutlinedTextField(
            value = waNumber,
            onValueChange = { waNumber = it },
            label = { Text("رقم واتساب بالصيغة الدولية (مثال: 2010XXXXXXXX)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        )
        OutlinedButton(
            onClick = {
                saving = true
                scope.launch {
                    val res = repository.saveSupportConfig(waEnabled, waNumber)
                    saving = false
                    res.onSuccess {
                        statusMsg = "تم حفظ إعدادات واتساب الدعم"
                        Toast.makeText(context, statusMsg, Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        statusMsg = err.localizedMessage ?: "تعذر الحفظ"
                    }
                }
            },
            enabled = !saving,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("حفظ إعدادات الدعم")
        }

        statusMsg?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun AdminSupportInboxSection(
    repository: AdAnalyticsRepository,
    onOpenTicket: (SupportTicket) -> Unit
) {
    var tickets by remember { mutableStateOf<List<SupportTicket>>(emptyList()) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        repository.observeAllTicketsForAdmin()
            .catch { err ->
                if (err is CancellationException) throw err
                errorMsg = err.localizedMessage
            }
            .collect { tickets = it }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        errorMsg?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(14.dp))
        }
        if (tickets.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("لا توجد رسائل دعم أو اقتراحات حتى الآن", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(tickets, key = { it.id }) { ticket ->
                    SupportTicketListCard(ticket = ticket, onClick = { onOpenTicket(ticket) })
                }
            }
        }
    }
}
