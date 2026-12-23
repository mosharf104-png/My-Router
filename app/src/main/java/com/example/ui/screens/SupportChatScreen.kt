package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.credentials.CredentialManager
import com.example.BuildConfig
import com.example.analytics.AdAnalyticsRepository
import com.example.analytics.GoogleAuthHelper
import com.example.analytics.ImageCompressHelper
import com.example.analytics.SupportCategory
import com.example.analytics.SupportConfig
import com.example.analytics.SupportMessage
import com.example.analytics.SupportTicket
import com.example.analytics.TicketStatus
import com.example.router.RouterManager
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.StatusWarning
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

/**
 * In-app Suggestions, Bug Reporting & Real-Time Support Chat dialog.
 * - Uses zero-permission Android Photo Picker for screenshots.
 * - Sends internally to the owner's private Firestore inbox so the owner's email is NEVER exposed.
 * - Shows an optional WhatsApp button ONLY if the owner enables and configures a number in Admin Panel.
 */
@Composable
fun SupportChatDialog(
    routerManager: RouterManager,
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
    DisposableEffect(firebaseAvailable) {
        if (!firebaseAvailable) {
            onDispose { }
        } else {
            val listener = FirebaseAuth.AuthStateListener { auth -> currentUser = auth.currentUser }
            Firebase.auth.addAuthStateListener(listener)
            onDispose { Firebase.auth.removeAuthStateListener(listener) }
        }
    }

    val detectedRouter by routerManager.detectedRouterState.collectAsState()
    var supportConfig by remember { mutableStateOf<SupportConfig?>(null) }
    LaunchedEffect(Unit) {
        supportConfig = repository.fetchSupportConfig()
    }

    var activeTicket by remember { mutableStateOf<SupportTicket?>(null) }
    var showNewForm by remember { mutableStateOf(false) }
    var authLoading by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }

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
                // Header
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
                        if (activeTicket != null || showNewForm) {
                            IconButton(
                                onClick = {
                                    activeTicket = null
                                    showNewForm = false
                                }
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                            }
                        } else {
                            Icon(Icons.Default.SupportAgent, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        }
                        Column {
                            Text(
                                text = when {
                                    activeTicket != null -> "محادثة الدعم"
                                    showNewForm -> "إرسال مشكلة أو اقتراح"
                                    else -> "الدعم والاقتراحات"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = "تواصل داخلي مباشر • إرسال لقطات شاشة • بدون كشف بيانات",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "إغلاق")
                    }
                }
                HorizontalDivider()

                val waEnabled = supportConfig?.whatsappEnabled == true && !supportConfig?.whatsappNumber.isNullOrBlank()

                if (!firebaseAvailable) {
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
                            text = "خدمة الدعم السحابي غير مفعّلة",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "هذه النسخة بُنيت بدون ملف إعداد Firebase (google-services.json)، لكن كل ميزات الاتصال والتحكم في الراوتر تعمل بشكل طبيعي.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(onClick = onDismiss, shape = RoundedCornerShape(12.dp)) {
                            Text("حسنًا")
                        }
                    }
                } else if (currentUser == null) {
                    // Friendly Google Sign-In prompt OR optional WhatsApp shortcut
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Default.Chat,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(56.dp)
                        )
                        Text(
                            text = "شات داخلي مع المطور",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "سجّل الدخول بحساب Google لفتح محادثة خاصة وإرسال اقتراحك أو صورة المشكلة، وتوصلك الردود هنا داخل التطبيق فورًا.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        authError?.let { err ->
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = err,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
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
                                .testTag("support_google_signin_button"),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            if (authLoading) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                            } else {
                                Icon(Icons.Default.AccountCircle, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("متابعة بحساب Google لبدء المحادثة", fontWeight = FontWeight.Bold)
                            }
                        }
                        if (waEnabled) {
                            OutlinedButton(
                                onClick = {
                                    openWhatsAppSupport(
                                        context = context,
                                        numberDigits = supportConfig?.whatsappNumber.orEmpty(),
                                        text = "مرحبًا، أحتاج مساعدة في تطبيق الراوتر بسهولة (راوتر: ${detectedRouter.profile.brand} ${detectedRouter.profile.model})"
                                    )
                                },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Default.Forum, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("تواصل سريع عبر واتساب")
                            }
                        }
                    }
                } else if (activeTicket != null) {
                    TicketConversationView(
                        ticket = activeTicket!!,
                        repository = repository,
                        senderRole = "USER"
                    )
                } else if (showNewForm) {
                    NewSupportTicketForm(
                        routerManager = routerManager,
                        repository = repository,
                        whatsappNumber = if (waEnabled) supportConfig?.whatsappNumber else null,
                        onCreated = { created ->
                            showNewForm = false
                            activeTicket = created
                        }
                    )
                } else {
                    val uid = currentUser!!.uid
                    var myTickets by remember(uid) { mutableStateOf<List<SupportTicket>>(emptyList()) }
                    var listError by remember(uid) { mutableStateOf<String?>(null) }

                    LaunchedEffect(uid) {
                        repository.observeMyTickets()
                            .catch { err ->
                                if (err is CancellationException) throw err
                                listError = err.localizedMessage
                            }
                            .collect { myTickets = it }
                    }

                    Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { showNewForm = true },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("new_support_ticket_button"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.AddComment, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("مشكلة أو اقتراح جديد", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                            }
                            if (waEnabled) {
                                OutlinedButton(
                                    onClick = {
                                        openWhatsAppSupport(
                                            context = context,
                                            numberDigits = supportConfig?.whatsappNumber.orEmpty(),
                                            text = "مرحبًا، لدي ملاحظة في تطبيق الراوتر بسهولة (راوتر: ${detectedRouter.profile.brand} ${detectedRouter.profile.model})"
                                        )
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Default.Forum, contentDescription = "واتساب")
                                }
                            }
                        }

                        listError?.let {
                            Text(
                                text = "تعذر تحديث المحادثات: $it",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                            )
                        }

                        if (myTickets.isEmpty()) {
                            Box(
                                modifier = Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        Icons.Default.MarkChatRead,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(48.dp)
                                    )
                                    Text(
                                        text = "لا توجد محادثات سابقة بعد",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "اضغط «مشكلة أو اقتراح جديد» وارفق لقطة شاشة إذا احتجت.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                contentPadding = PaddingValues(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                items(myTickets, key = { it.id }) { ticket ->
                                    SupportTicketListCard(
                                        ticket = ticket,
                                        onClick = { activeTicket = ticket }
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
private fun NewSupportTicketForm(
    routerManager: RouterManager,
    repository: AdAnalyticsRepository,
    whatsappNumber: String?,
    onCreated: (SupportTicket) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val detected by routerManager.detectedRouterState.collectAsState()
    val logs by routerManager.debugLogs.collectAsState()

    var category by remember { mutableStateOf(SupportCategory.CONNECTION) }
    var message by remember { mutableStateOf("") }
    var includeDiagnostics by remember { mutableStateOf(true) }
    var screenshotBase64 by remember { mutableStateOf<String?>(null) }
    var isCompressing by remember { mutableStateOf(false) }
    var isSubmitting by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            isCompressing = true
            errorMsg = null
            scope.launch {
                val res = ImageCompressHelper.compressUriToBase64(context, uri)
                isCompressing = false
                res.onSuccess { screenshotBase64 = it }
                    .onFailure { errorMsg = it.localizedMessage ?: "تعذر إرفاق الصورة" }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("اختر نوع الرسالة:", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SupportCategory.entries.forEach { cat ->
                FilterChip(
                    selected = category == cat,
                    onClick = { category = cat },
                    label = { Text(cat.labelAr, maxLines = 1, softWrap = false) }
                )
            }
        }

        OutlinedTextField(
            value = message,
            onValueChange = { message = it },
            label = { Text("اكتب تفاصيل المشكلة أو الاقتراح") },
            placeholder = { Text("مثال: موديل الراوتر، ماذا حدث بالضبط...") },
            minLines = 4,
            maxLines = 8,
            modifier = Modifier.fillMaxWidth().testTag("support_message_input"),
            shape = RoundedCornerShape(14.dp)
        )

        // Screenshot picker (Android Photo Picker — zero broad storage permissions)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                enabled = !isCompressing,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("attach_screenshot_button"),
                shape = RoundedCornerShape(12.dp)
            ) {
                if (isCompressing) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("جارِ ضغط الصورة...")
                } else {
                    Icon(Icons.Default.AddPhotoAlternate, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (screenshotBase64 == null) "إرفاق لقطة شاشة (اختياري)" else "تغيير الصورة المرفقة")
                }
            }
            if (screenshotBase64 != null) {
                IconButton(onClick = { screenshotBase64 = null }) {
                    Icon(Icons.Default.Delete, contentDescription = "إزالة الصورة", tint = MaterialTheme.colorScheme.error)
                }
            }
        }

        screenshotBase64?.let { b64 ->
            val bmp = remember(b64) { ImageCompressHelper.decodeBase64ToBitmap(b64) }
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "معاينة لقطة الشاشة",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Checkbox(checked = includeDiagnostics, onCheckedChange = { includeDiagnostics = it })
            Text(
                text = "إرفاق نوع الراوتر وآخر سطور تشخيص آمنة (بدون أي كلمة مرور)",
                style = MaterialTheme.typography.bodySmall
            )
        }

        errorMsg?.let { err ->
            Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }

        Button(
            onClick = {
                val diag = if (includeDiagnostics) {
                    buildString {
                        append("router=${detected.profile.brand} ${detected.profile.model} ")
                        append("family=${detected.profile.family.name} ")
                        append("isp=${detected.detectedIsp ?: detected.profile.ispHint}\n")
                        append(logs.takeLast(6).joinToString("\n"))
                    }
                } else null
                isSubmitting = true
                errorMsg = null
                scope.launch {
                    val res = repository.createSupportTicket(
                        category = category,
                        message = message,
                        routerFamily = detected.profile.family.name,
                        routerModel = detected.profile.model,
                        appVersion = BuildConfig.VERSION_NAME,
                        screenshotBase64 = screenshotBase64,
                        diagnosticSummary = diag
                    )
                    isSubmitting = false
                    res.onSuccess { newId ->
                        Toast.makeText(context, "وصلت رسالتك بنجاح! يمكنك متابعة الرد هنا.", Toast.LENGTH_SHORT).show()
                        onCreated(
                            SupportTicket(
                                id = newId,
                                userId = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty(),
                                category = category.wireValue,
                                message = message.trim(),
                                routerFamily = detected.profile.family.name,
                                routerModel = detected.profile.model,
                                appVersion = BuildConfig.VERSION_NAME,
                                screenshotBase64 = screenshotBase64.orEmpty(),
                                status = TicketStatus.NEW.wireValue
                            )
                        )
                    }.onFailure { err ->
                        errorMsg = err.localizedMessage ?: "تعذر الإرسال، تأكد من اتصال الإنترنت."
                    }
                }
            },
            enabled = !isSubmitting && !isCompressing && message.trim().length >= 4,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .testTag("submit_support_ticket_button"),
            shape = RoundedCornerShape(14.dp)
        ) {
            if (isSubmitting) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
            } else {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("إرسال داخلي للمطور", fontWeight = FontWeight.Bold)
            }
        }

        if (!whatsappNumber.isNullOrBlank()) {
            OutlinedButton(
                onClick = {
                    val body = "نوع الرسالة: ${category.labelAr}\nالراوتر: ${detected.profile.brand} ${detected.profile.model}\n\n${message.trim()}"
                    openWhatsAppSupport(context, whatsappNumber, body)
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.Forum, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("إرسال عبر واتساب")
            }
        }
    }
}

@Composable
internal fun TicketConversationView(
    ticket: SupportTicket,
    repository: AdAnalyticsRepository,
    senderRole: String // "USER" or "ADMIN"
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var messages by remember(ticket.id) { mutableStateOf<List<SupportMessage>>(emptyList()) }
    var draft by remember { mutableStateOf("") }
    var attachedB64 by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                ImageCompressHelper.compressUriToBase64(context, uri)
                    .onSuccess { attachedB64 = it }
                    .onFailure { errorMsg = it.localizedMessage }
            }
        }
    }

    LaunchedEffect(ticket.id) {
        repository.observeTicketMessages(ticket.id, ticket.userId)
            .catch { err ->
                if (err is CancellationException) throw err
                errorMsg = err.localizedMessage
            }
            .collect { messages = it }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Initial ticket message bubble
            item(key = "initial_${ticket.id}") {
                ChatBubbleCard(
                    title = "${SupportCategory.fromWire(ticket.category).labelAr} • ${ticket.routerModel.ifBlank { ticket.routerFamily }}",
                    text = ticket.message,
                    screenshotBase64 = ticket.screenshotBase64,
                    isMine = senderRole == "USER"
                )
            }
            items(messages, key = { it.id }) { msg ->
                val isMine = msg.senderRole == senderRole
                ChatBubbleCard(
                    title = if (msg.senderRole == "ADMIN") "رد الدعم الفني" else "رسالة المستخدم",
                    text = msg.text,
                    screenshotBase64 = msg.screenshotBase64,
                    isMine = isMine
                )
            }
        }

        errorMsg?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp)
            )
        }

        HorizontalDivider()
        if (attachedB64 != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("تم إرفاق صورة للإرسال", style = MaterialTheme.typography.labelMedium, color = StatusOnline)
                TextButton(onClick = { attachedB64 = null }) { Text("إزالة") }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            IconButton(
                onClick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
            ) {
                Icon(Icons.Default.AttachFile, contentDescription = "إرفاق لقطة شاشة")
            }
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text(if (senderRole == "ADMIN") "اكتب ردك للمستخدم..." else "اكتب متابعة أو رد...") },
                modifier = Modifier.weight(1f),
                maxLines = 3,
                shape = RoundedCornerShape(18.dp)
            )
            IconButton(
                onClick = {
                    if (draft.isBlank() || sending) return@IconButton
                    sending = true
                    errorMsg = null
                    val textToSend = draft.trim()
                    val imgToSend = attachedB64
                    scope.launch {
                        val res = repository.sendChatMessage(
                            ticketId = ticket.id,
                            ticketOwnerId = ticket.userId,
                            text = textToSend,
                            senderRole = senderRole,
                            screenshotBase64 = imgToSend
                        )
                        sending = false
                        res.onSuccess {
                            draft = ""
                            attachedB64 = null
                        }.onFailure { err ->
                            errorMsg = err.localizedMessage ?: "تعذر إرسال الرد"
                        }
                    }
                },
                enabled = !sending && draft.isNotBlank()
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Send,
                    contentDescription = "إرسال",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun ChatBubbleCard(
    title: String,
    text: String,
    screenshotBase64: String,
    isMine: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            color = if (isMine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.widthIn(max = 300.dp)
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (isMine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(text = text, style = MaterialTheme.typography.bodySmall)
                if (screenshotBase64.isNotBlank()) {
                    val bmp = remember(screenshotBase64) { ImageCompressHelper.decodeBase64ToBitmap(screenshotBase64) }
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "لقطة شاشة مرفقة",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 180.dp)
                                .clip(RoundedCornerShape(10.dp))
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SupportTicketListCard(
    ticket: SupportTicket,
    onClick: () -> Unit
) {
    val status = TicketStatus.fromWire(ticket.status)
    val badgeColor = when (status) {
        TicketStatus.NEW -> StatusWarning
        TicketStatus.IN_REVIEW -> MaterialTheme.colorScheme.primary
        TicketStatus.RESOLVED -> StatusOnline
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = SupportCategory.fromWire(ticket.category).labelAr,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Surface(
                    color = badgeColor.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = status.labelAr,
                        color = badgeColor,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            Text(text = ticket.message, style = MaterialTheme.typography.bodySmall, maxLines = 2)
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${ticket.routerFamily} • ${ticket.routerModel.ifBlank { "عام" }} • v${ticket.appVersion}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (ticket.screenshotBase64.isNotBlank()) {
                    Icon(
                        Icons.Default.Image,
                        contentDescription = "مرفق صورة",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

private fun openWhatsAppSupport(context: android.content.Context, numberDigits: String, text: String) {
    val clean = numberDigits.filter { it.isDigit() }
    if (clean.length !in 8..16) return
    val encoded = Uri.encode(text)
    val uri = Uri.parse("https://wa.me/$clean?text=$encoded")
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
    } catch (_: Exception) {
    }
}
