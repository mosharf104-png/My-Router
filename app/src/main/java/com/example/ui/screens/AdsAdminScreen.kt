package com.example.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.credentials.CredentialManager
import coil.compose.AsyncImage
import com.example.analytics.AdAnalyticsRepository
import com.example.analytics.GoogleAuthHelper
import com.example.analytics.ImageCompressHelper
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
    BANNER("الإعلانات"),
    UPDATE("التحديث"),
    INBOX("الشات")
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
                        PrimaryTabRow(selectedTabIndex = section.ordinal) {
                            AdminSection.entries.forEach { s ->
                                Tab(
                                    selected = section == s,
                                    onClick = { section = s },
                                    modifier = Modifier.testTag("admin_tab_${s.name.lowercase(Locale.US)}"),
                                    text = {
                                        Text(
                                            s.label,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                )
                            }
                        }
                        when (section) {
                            AdminSection.STATS -> AdminStatsSection(repository = repository)
                            AdminSection.BANNER -> AdminBannerEditorSection(repository = repository)
                            AdminSection.UPDATE -> AdminUpdateAndSupportSection(repository = repository)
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

            Text(
                text = "ملاحظة: يتم احتساب المستخدمين المتصلين والنشطين ومشاهدي البانر للحسابات المسجّلة بـ Google داخل التطبيق.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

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
    var imageBase64 by remember { mutableStateOf("") }
    var targetUrl by remember { mutableStateOf("") }
    var ctaLabel by remember { mutableStateOf("عرض التفاصيل") }
    var active by remember { mutableStateOf(false) }

    var loadedOnce by remember { mutableStateOf(false) }
    var compressing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    val bannerImagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            compressing = true
            statusMsg = null
            isError = false
            scope.launch {
                ImageCompressHelper.compressUriToBase64(context, uri)
                    .onSuccess { encoded ->
                        imageBase64 = encoded
                        statusMsg = "تم تجهيز صورة البانر بنجاح. اضغط «حفظ ونشر البانر» لتفعيلها."
                    }
                    .onFailure { err ->
                        isError = true
                        statusMsg = err.localizedMessage ?: "تعذر معالجة الصورة المختارة"
                    }
                compressing = false
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!loadedOnce) {
            repository.fetchBannerForAdmin()?.let { b ->
                title = b.title
                description = b.description
                imageUrl = b.imageUrl
                imageBase64 = b.imageBase64
                targetUrl = b.targetUrl
                ctaLabel = b.ctaLabel.ifBlank { "عرض التفاصيل" }
                active = b.active
            }
            loadedOnce = true
        }
    }

    val previewBitmap = remember(imageBase64) {
        ImageCompressHelper.decodeBase64ToBitmap(imageBase64)
    }
    val safePreviewUrl = imageUrl.trim().takeIf { it.startsWith("https://") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("التحكم في بانر الإعلانات المباشر", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            text = "أي تغيير أو رفع صورة هنا يصل فورًا لكل المستخدمين بدون الحاجة لتحديث APK جديد.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // Show / Hide Ads Toggle Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
                containerColor = if (active) {
                    StatusOnline.copy(alpha = 0.12f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                }
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = if (active) "الإعلانات مفعّلة (ظاهرة)" else "الإعلانات مخفية",
                        fontWeight = FontWeight.Bold,
                        color = if (active) StatusOnline else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "تحكم سريع في إظهار أو إخفاء البانر من التطبيق",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = active,
                    onCheckedChange = { active = it },
                    modifier = Modifier.testTag("admin_banner_active_switch")
                )
            }
        }

        // Upload Banner Image from Phone (zero-permission Photo Picker -> compressed Base64)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("رفع صورة بانر من الهاتف", fontWeight = FontWeight.Bold)
                Text(
                    text = "تُضغط الصورة تلقائيًا لتعمل بسرعة داخل التطبيق بدون الحاجة لرفعها على موقع خارجي.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (previewBitmap != null) {
                    Image(
                        bitmap = previewBitmap.asImageBitmap(),
                        contentDescription = "معاينة صورة البانر المرفوعة",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .clip(RoundedCornerShape(12.dp))
                    )
                } else if (safePreviewUrl != null) {
                    AsyncImage(
                        model = safePreviewUrl,
                        contentDescription = "معاينة رابط صورة البانر",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .clip(RoundedCornerShape(12.dp))
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            bannerImagePicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        enabled = !compressing && !saving,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("admin_upload_banner_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        if (compressing) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("جارٍ الضغط...")
                        } else {
                            Icon(Icons.Default.AddPhotoAlternate, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (imageBase64.isNotBlank()) "تغيير الصورة" else "اختيار صورة")
                        }
                    }

                    if (imageBase64.isNotBlank()) {
                        OutlinedButton(
                            onClick = {
                                imageBase64 = ""
                                statusMsg = "تمت إزالة الصورة المرفوعة (اضغط حفظ لتأكيد التعديل)."
                                isError = false
                            },
                            enabled = !compressing && !saving,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("admin_remove_banner_image_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = "إزالة الصورة", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }

        OutlinedTextField(
            value = title,
            onValueChange = { title = it },
            label = { Text("عنوان الإعلان *") },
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
            label = { Text("نص زر الإعلان") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        )
        OutlinedTextField(
            value = imageUrl,
            onValueChange = { imageUrl = it },
            label = { Text("أو رابط صورة خارجي اختياري (https://)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        )

        Button(
            onClick = {
                saving = true
                statusMsg = null
                isError = false
                scope.launch {
                    val res = repository.saveAdBanner(
                        title = title,
                        description = description,
                        imageUrl = imageUrl,
                        targetUrl = targetUrl,
                        ctaLabel = ctaLabel,
                        active = active,
                        imageBase64 = imageBase64
                    )
                    saving = false
                    res.onSuccess {
                        statusMsg = if (active) {
                            "تم حفظ البانر ونشره للجميع بنجاح"
                        } else {
                            "تم حفظ البانر وإخفاؤه من التطبيق"
                        }
                        Toast.makeText(context, statusMsg, Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        isError = true
                        statusMsg = err.localizedMessage ?: "تعذر حفظ البانر"
                    }
                }
            },
            enabled = !saving && !compressing,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .testTag("admin_save_banner_button"),
            shape = RoundedCornerShape(12.dp)
        ) {
            if (saving) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
            } else {
                Icon(Icons.Default.Publish, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text("حفظ ونشر البانر", fontWeight = FontWeight.Bold)
            }
        }

        statusMsg?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) MaterialTheme.colorScheme.error else StatusOnline
            )
        }
    }
}

@Composable
private fun AdminUpdateAndSupportSection(repository: AdAnalyticsRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var updateEnabled by remember { mutableStateOf(false) }
    var forceUpdate by remember { mutableStateOf(false) }
    var latestVersionCodeText by remember { mutableStateOf("2") }
    var latestVersionName by remember { mutableStateOf("1.1") }
    var updateMessage by remember { mutableStateOf("") }
    var downloadUrl by remember { mutableStateOf("") }

    var waEnabled by remember { mutableStateOf(false) }
    var waNumber by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        repository.fetchUpdateConfig()?.let { cfg ->
            updateEnabled = cfg.enabled
            forceUpdate = cfg.forceUpdate
            latestVersionCodeText = cfg.latestVersionCode.toString()
            latestVersionName = cfg.latestVersionName
            updateMessage = cfg.message
            downloadUrl = cfg.downloadUrl
        }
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
        Text("إشعار تحديث التطبيق للمستخدمين", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            text = "عندما ترفع رقم الإصدار أعلى من إصدار المستخدم (نسخة المستخدمين الأولى رقمها 1 - v1.0) وتفعّل الإشعار، ستظهر لهم نافذة التحديث فور فتح التطبيق.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("تفعيل تنبيه التحديث", fontWeight = FontWeight.SemiBold)
                    Switch(
                        checked = updateEnabled,
                        onCheckedChange = { updateEnabled = it },
                        modifier = Modifier.testTag("admin_update_enabled_switch")
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("تحديث إجباري")
                        Text(
                            "يخفي زر «لاحقًا» عند وجود رابط تحميل صالح",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = forceUpdate,
                        onCheckedChange = { forceUpdate = it },
                        modifier = Modifier.testTag("admin_update_force_switch")
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = latestVersionCodeText,
                        onValueChange = { latestVersionCodeText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("رقم الإصدار (Code)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    )
                    OutlinedTextField(
                        value = latestVersionName,
                        onValueChange = { latestVersionName = it },
                        label = { Text("اسم الإصدار (مثال 1.1)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    )
                }
                OutlinedTextField(
                    value = updateMessage,
                    onValueChange = { updateMessage = it },
                    label = { Text("رسالة التحديث للمستخدمين") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )
                OutlinedTextField(
                    value = downloadUrl,
                    onValueChange = { downloadUrl = it },
                    label = { Text("رابط تحميل النسخة الجديدة (https://)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )
                Button(
                    onClick = {
                        val code = latestVersionCodeText.toIntOrNull() ?: 0
                        if (code < 1) {
                            isError = true
                            statusMsg = "أدخل رقم إصدار صحيح أكبر من 0"
                            return@Button
                        }
                        saving = true
                        statusMsg = null
                        isError = false
                        scope.launch {
                            val res = repository.saveUpdateConfig(
                                enabled = updateEnabled,
                                latestVersionCode = code,
                                latestVersionName = latestVersionName,
                                message = updateMessage,
                                downloadUrl = downloadUrl,
                                forceUpdate = forceUpdate
                            )
                            saving = false
                            res.onSuccess {
                                statusMsg = if (updateEnabled) {
                                    "تم تفعيل إشعار التحديث ($latestVersionName) بنجاح"
                                } else {
                                    "تم حفظ إعدادات التحديث (معطّل حاليًا)"
                                }
                                Toast.makeText(context, statusMsg, Toast.LENGTH_SHORT).show()
                            }.onFailure { err ->
                                isError = true
                                statusMsg = err.localizedMessage ?: "تعذر حفظ إعدادات التحديث"
                            }
                        }
                    },
                    enabled = !saving,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("admin_save_update_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.SystemUpdate, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("حفظ إعدادات التحديث", fontWeight = FontWeight.Bold)
                }
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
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
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        )
        OutlinedButton(
            onClick = {
                saving = true
                statusMsg = null
                isError = false
                scope.launch {
                    val res = repository.saveSupportConfig(waEnabled, waNumber)
                    saving = false
                    res.onSuccess {
                        statusMsg = "تم حفظ إعدادات واتساب الدعم"
                        Toast.makeText(context, statusMsg, Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        isError = true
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
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) MaterialTheme.colorScheme.error else StatusOnline
            )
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
