package com.example.ui.screens

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.analytics.AdAnalyticsRepository
import com.example.analytics.AdBanner
import com.example.analytics.AdMediaType
import com.example.analytics.AdPlacement
import com.example.analytics.AdScaleMode
import com.example.analytics.ImageCompressHelper
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.StatusWarning
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Multi-ad manager inside the Developer Admin Panel:
 * - Lists all ads with live show/hide toggle, placement badge, media badge, Edit & Delete
 * - Supports creating unlimited ads in different screen/tab placements
 * - Supports image upload (fixed ImageDecoder + fallbacks) with resolution/quality/height/scale controls
 * - Supports video ads via direct HTTPS URL (.mp4/.webm/YouTube) or lightweight clip upload (<= 480 KB)
 */
@Composable
internal fun AdminBannerEditorSection(repository: AdAnalyticsRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var banners by remember { mutableStateOf<List<AdBanner>>(emptyList()) }
    var listError by remember { mutableStateOf<String?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var editingBanner by remember { mutableStateOf<AdBanner?>(null) }
    var bannerToDelete by remember { mutableStateOf<AdBanner?>(null) }

    LaunchedEffect(Unit) {
        repository.observeAllBannersForAdmin()
            .catch { err ->
                if (err is CancellationException) throw err
                listError = err.localizedMessage
            }
            .collect { banners = it }
    }

    if (showEditor) {
        AdminSingleBannerForm(
            initialBanner = editingBanner,
            repository = repository,
            onBack = {
                showEditor = false
                editingBanner = null
            }
        )
        return
    }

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
            Column(modifier = Modifier.weight(1f)) {
                Text("إدارة الإعلانات (${banners.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "أضف أكثر من إعلان في أماكن مختلفة بصور أو فيديو مع تحكم كامل في الحجم.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Button(
                onClick = {
                    editingBanner = null
                    showEditor = true
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("admin_add_new_banner_button")
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("إعلان جديد", maxLines = 1, softWrap = false)
            }
        }

        listError?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }

        if (banners.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        Icons.Default.Campaign,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(44.dp)
                    )
                    Text("لا توجد إعلانات حتى الآن", fontWeight = FontWeight.Bold)
                    Text(
                        "اضغط «إعلان جديد» لإضافة بانر صورة أو فيديو واختيار مكان ظهوره.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            banners.forEach { banner ->
                val bmp = remember(banner.imageBase64) {
                    ImageCompressHelper.decodeBase64ToBitmap(banner.imageBase64)
                }
                val placementLabel = AdPlacement.fromWire(banner.placement).labelAr
                val mediaLabel = AdMediaType.fromWire(banner.mediaType).labelAr

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_banner_item_${banner.id}"),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            when {
                                bmp != null -> Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = banner.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(64.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                )
                                banner.imageUrl.startsWith("https://") -> AsyncImage(
                                    model = banner.imageUrl,
                                    contentDescription = banner.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(64.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                )
                                else -> Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.size(64.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            if (banner.mediaType == "VIDEO") Icons.Default.Videocam else Icons.Default.Image,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = banner.title,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "المكان: $placementLabel",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "$mediaLabel • ارتفاع ${banner.displayHeightDp}dp • " +
                                        if (banner.active) "ظاهر الآن" else "مخفي",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (banner.active) StatusOnline else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = banner.active,
                                onCheckedChange = { checked ->
                                    scope.launch {
                                        repository.toggleAdBannerActive(banner.id, checked)
                                            .onFailure { err ->
                                                Toast.makeText(context, err.localizedMessage ?: "تعذر التحديث", Toast.LENGTH_SHORT).show()
                                            }
                                    }
                                },
                                modifier = Modifier.testTag("admin_toggle_banner_${banner.id}")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    editingBanner = banner
                                    showEditor = true
                                },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("تعديل")
                            }
                            OutlinedButton(
                                onClick = { bannerToDelete = banner },
                                modifier = Modifier.heightIn(min = 48.dp),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "حذف الإعلان", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    bannerToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { bannerToDelete = null },
            icon = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("حذف الإعلان؟", fontWeight = FontWeight.Bold) },
            text = { Text("سيتم حذف الإعلان «${target.title}» نهائيًا من التطبيق.") },
            confirmButton = {
                Button(
                    onClick = {
                        val id = target.id
                        bannerToDelete = null
                        scope.launch {
                            repository.deleteAdBanner(id)
                                .onSuccess {
                                    Toast.makeText(context, "تم حذف الإعلان", Toast.LENGTH_SHORT).show()
                                }
                                .onFailure { err ->
                                    Toast.makeText(context, err.localizedMessage ?: "تعذر الحذف", Toast.LENGTH_SHORT).show()
                                }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("حذف") }
            },
            dismissButton = {
                TextButton(onClick = { bannerToDelete = null }) { Text("إلغاء") }
            }
        )
    }
}

@Composable
private fun AdminSingleBannerForm(
    initialBanner: AdBanner?,
    repository: AdAnalyticsRepository,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var title by remember { mutableStateOf(initialBanner?.title.orEmpty()) }
    var description by remember { mutableStateOf(initialBanner?.description.orEmpty()) }
    var mediaType by remember { mutableStateOf(AdMediaType.fromWire(initialBanner?.mediaType)) }
    var placement by remember { mutableStateOf(AdPlacement.fromWire(initialBanner?.placement)) }
    var displayHeightDp by remember { mutableStateOf((initialBanner?.displayHeightDp ?: 140).coerceIn(80, 320)) }
    var scaleMode by remember { mutableStateOf(AdScaleMode.fromWire(initialBanner?.contentScaleMode)) }
    var imageUrl by remember { mutableStateOf(initialBanner?.imageUrl.orEmpty()) }
    var imageBase64 by remember { mutableStateOf(initialBanner?.imageBase64.orEmpty()) }
    var videoUrl by remember { mutableStateOf(initialBanner?.videoUrl.orEmpty()) }
    var videoBase64 by remember { mutableStateOf(initialBanner?.videoBase64.orEmpty()) }
    var targetUrl by remember { mutableStateOf(initialBanner?.targetUrl.orEmpty()) }
    var ctaLabel by remember { mutableStateOf(initialBanner?.ctaLabel?.ifBlank { "عرض التفاصيل" } ?: "عرض التفاصيل") }
    var active by remember { mutableStateOf(initialBanner?.active ?: true) }

    // Keep decoded bitmap in memory while adjusting size/quality sliders so re-compression is instant!
    var rawPickedBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var maxDimPx by remember { mutableStateOf(ImageCompressHelper.DEFAULT_MAX_DIM_PX.toFloat()) }
    var jpegQuality by remember { mutableStateOf(ImageCompressHelper.DEFAULT_QUALITY.toFloat()) }

    var processingMedia by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    var placementMenuExpanded by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            rawPickedBitmap?.let { if (!it.isRecycled) it.recycle() }
            rawPickedBitmap = null
        }
    }

    fun recompressPickedBitmap(dim: Int, quality: Int) {
        val bmp = rawPickedBitmap ?: return
        scope.launch {
            processingMedia = true
            isError = false
            ImageCompressHelper.compressBitmapToBase64(bmp, dim, quality)
                .onSuccess { encoded ->
                    imageBase64 = encoded
                    val kb = ((encoded.length * 3) / 4) / 1024
                    statusMsg = "تم تحديث حجم الصورة: ~${kb} KB (الحد الأقصى ~315 KB)"
                }
                .onFailure { err ->
                    isError = true
                    statusMsg = err.localizedMessage ?: "تعذر ضغط الصورة"
                }
            processingMedia = false
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            processingMedia = true
            statusMsg = null
            isError = false
            scope.launch {
                val decoded = ImageCompressHelper.decodeBitmapFromUri(context, uri, targetMaxPx = 1280)
                decoded.onSuccess { bmp ->
                    rawPickedBitmap?.let { if (it !== bmp && !it.isRecycled) it.recycle() }
                    rawPickedBitmap = bmp
                    val res = ImageCompressHelper.compressBitmapToBase64(bmp, maxDimPx.roundToInt(), jpegQuality.roundToInt())
                    res.onSuccess { encoded ->
                        imageBase64 = encoded
                        videoBase64 = "" // keep doc comfortably below 1 MiB
                        val kb = ((encoded.length * 3) / 4) / 1024
                        statusMsg = "تم قراءة وضغط الصورة بنجاح (~${kb} KB) — يمكنك التحكم في الحجم والارتفاع بالأسفل."
                    }.onFailure { err ->
                        isError = true
                        statusMsg = err.localizedMessage ?: "تعذر ضغط الصورة"
                    }
                }.onFailure { err ->
                    isError = true
                    statusMsg = err.localizedMessage ?: "تعذر قراءة الصورة المختارة"
                }
                processingMedia = false
            }
        }
    }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            processingMedia = true
            statusMsg = null
            isError = false
            scope.launch {
                ImageCompressHelper.readVideoUriToBase64(context, uri)
                    .onSuccess { encoded ->
                        videoBase64 = encoded
                        imageBase64 = "" // avoid exceeding Firestore 1 MiB doc limit
                        val kb = ((encoded.length * 3) / 4) / 1024
                        statusMsg = "تم تجهيز الفيديو بنجاح (~${kb} KB). اضغط «حفظ ونشر الإعلان» لتشغيله في التطبيق."
                    }
                    .onFailure { err ->
                        isError = true
                        statusMsg = err.localizedMessage ?: "تعذر قراءة الفيديو المختار"
                    }
                processingMedia = false
            }
        }
    }

    val previewBitmap = remember(imageBase64) { ImageCompressHelper.decodeBase64ToBitmap(imageBase64) }
    val safePreviewUrl = imageUrl.trim().takeIf { it.startsWith("https://") }
    val previewScale = if (scaleMode == AdScaleMode.FIT) ContentScale.Fit else ContentScale.Crop
    val imageKb = remember(imageBase64) { if (imageBase64.isBlank()) 0 else ((imageBase64.length * 3) / 4) / 1024 }
    val videoKb = remember(videoBase64) { if (videoBase64.isBlank()) 0 else ((videoBase64.length * 3) / 4) / 1024 }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع لقائمة الإعلانات")
            }
            Text(
                text = if (initialBanner == null) "إضافة إعلان جديد" else "تعديل الإعلان",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }

        // Active Switch
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(
                containerColor = if (active) StatusOnline.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (active) "الإعلان مُفعّل (ظاهر)" else "الإعلان مخفي",
                    fontWeight = FontWeight.Bold,
                    color = if (active) StatusOnline else MaterialTheme.colorScheme.onSurface
                )
                Switch(
                    checked = active,
                    onCheckedChange = { active = it },
                    modifier = Modifier.testTag("admin_banner_active_switch")
                )
            }
        }

        // Placement Selector
        Box(modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { placementMenuExpanded = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .testTag("admin_banner_placement_button"),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Place, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "مكان الظهور: ${placement.labelAr}",
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Icon(Icons.Default.ArrowDropDown, contentDescription = null)
            }
            DropdownMenu(
                expanded = placementMenuExpanded,
                onDismissRequest = { placementMenuExpanded = false }
            ) {
                AdPlacement.entries.forEach { slot ->
                    DropdownMenuItem(
                        text = { Text(slot.labelAr) },
                        onClick = {
                            placement = slot
                            placementMenuExpanded = false
                        }
                    )
                }
            }
        }

        // Media Type Selector (IMAGE vs VIDEO)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AdMediaType.entries.forEach { type ->
                FilterChip(
                    selected = mediaType == type,
                    onClick = { mediaType = type },
                    label = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                if (type == AdMediaType.VIDEO) Icons.Default.Videocam else Icons.Default.Image,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(if (type == AdMediaType.VIDEO) "إعلان فيديو" else "إعلان صورة")
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("admin_media_type_${type.name.lowercase()}")
                )
            }
        }

        if (mediaType == AdMediaType.IMAGE) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("صورة البانر والتحكم في حجمها", fontWeight = FontWeight.Bold)

                    // Live Preview honoring exact height & scale mode!
                    if (previewBitmap != null || safePreviewUrl != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(displayHeightDp.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.Black.copy(alpha = 0.08f)),
                            contentAlignment = Alignment.Center
                        ) {
                            if (previewBitmap != null) {
                                Image(
                                    bitmap = previewBitmap.asImageBitmap(),
                                    contentDescription = "معاينة صورة البانر",
                                    contentScale = previewScale,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else if (safePreviewUrl != null) {
                                AsyncImage(
                                    model = safePreviewUrl,
                                    contentDescription = "معاينة صورة البانر",
                                    contentScale = previewScale,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                imagePicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            enabled = !processingMedia && !saving,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("admin_upload_banner_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            if (processingMedia) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("جارٍ المعالجة...")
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
                                    rawPickedBitmap?.let { if (!it.isRecycled) it.recycle() }
                                    rawPickedBitmap = null
                                },
                                modifier = Modifier.heightIn(min = 48.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "إزالة الصورة", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }

                    if (imageKb > 0) {
                        Text(
                            text = "حجم الصورة الحالية: ~$imageKb KB (الحد الأقصى ~315 KB)",
                            style = MaterialTheme.typography.labelSmall,
                            color = StatusOnline
                        )
                    }

                    if (rawPickedBitmap != null) {
                        Text("دقة الصورة (بكسل): ${maxDimPx.roundToInt()}px", style = MaterialTheme.typography.labelMedium)
                        Slider(
                            value = maxDimPx,
                            onValueChange = { maxDimPx = it },
                            valueRange = 360f..1080f,
                            onValueChangeFinished = {
                                recompressPickedBitmap(maxDimPx.roundToInt(), jpegQuality.roundToInt())
                            }
                        )
                        Text("جودة الضغط: ${jpegQuality.roundToInt()}%", style = MaterialTheme.typography.labelMedium)
                        Slider(
                            value = jpegQuality,
                            onValueChange = { jpegQuality = it },
                            valueRange = 35f..90f,
                            onValueChangeFinished = {
                                recompressPickedBitmap(maxDimPx.roundToInt(), jpegQuality.roundToInt())
                            }
                        )
                    }

                    // Scale mode chips
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AdScaleMode.entries.forEach { mode ->
                            FilterChip(
                                selected = scaleMode == mode,
                                onClick = { scaleMode = mode },
                                label = { Text(mode.labelAr, maxLines = 1) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            )
                        }
                    }

                    OutlinedTextField(
                        value = imageUrl,
                        onValueChange = { imageUrl = it },
                        label = { Text("أو رابط صورة خارجي اختياري (https://)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    )
                }
            }
        } else {
            // VIDEO AD CARD
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("إعلان فيديو", fontWeight = FontWeight.Bold)
                    Surface(
                        color = StatusWarning.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = "للرفع المباشر من الهاتف: يدعم مقاطع خفيفة حتى 480 KB فقط (بسبب حدود قاعدة البيانات). للفيديوهات الكبيرة الصق رابط مباشر https://...mp4 أو رابط YouTube بالأسفل.",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                videoPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                                )
                            },
                            enabled = !processingMedia && !saving,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("admin_upload_video_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.VideoLibrary, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (videoBase64.isNotBlank()) "تغيير الفيديو" else "رفع مقطع خفيف")
                        }
                        if (videoBase64.isNotBlank()) {
                            OutlinedButton(
                                onClick = { videoBase64 = "" },
                                modifier = Modifier.heightIn(min = 48.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "إزالة الفيديو", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                    if (videoKb > 0) {
                        Text("تم تحميل مقطع فيديو (~$videoKb KB)", style = MaterialTheme.typography.labelSmall, color = StatusOnline)
                    }
                    OutlinedTextField(
                        value = videoUrl,
                        onValueChange = { videoUrl = it },
                        label = { Text("رابط فيديو (https://...mp4 أو YouTube)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    )
                    OutlinedTextField(
                        value = imageUrl,
                        onValueChange = { imageUrl = it },
                        label = { Text("رابط صورة غلاف للفيديو (اختياري https://)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    )
                }
            }
        }

        // Display height selector (applies to BOTH image & video ads!)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("حجم / ارتفاع الإعلان عند المستخدم: ${displayHeightDp}dp", fontWeight = FontWeight.Bold)
                Slider(
                    value = displayHeightDp.toFloat(),
                    onValueChange = { displayHeightDp = it.roundToInt() },
                    valueRange = 80f..320f
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("صغير" to 100, "متوسط" to 140, "كبير" to 200, "طويل" to 260).forEach { (label, h) ->
                        FilterChip(
                            selected = displayHeightDp == h,
                            onClick = { displayHeightDp = h },
                            label = { Text("$label ($h)") }
                        )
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

        statusMsg?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) MaterialTheme.colorScheme.error else StatusOnline
            )
        }

        Button(
            onClick = {
                saving = true
                statusMsg = null
                isError = false
                scope.launch {
                    val res = repository.saveAdBanner(
                        bannerId = initialBanner?.id,
                        title = title,
                        description = description,
                        imageUrl = imageUrl,
                        targetUrl = targetUrl,
                        ctaLabel = ctaLabel,
                        active = active,
                        imageBase64 = if (mediaType == AdMediaType.IMAGE) imageBase64 else "",
                        mediaType = mediaType.wireValue,
                        videoUrl = if (mediaType == AdMediaType.VIDEO) videoUrl else "",
                        videoBase64 = if (mediaType == AdMediaType.VIDEO) videoBase64 else "",
                        placement = placement.wireValue,
                        displayHeightDp = displayHeightDp,
                        contentScaleMode = scaleMode.wireValue
                    )
                    saving = false
                    res.onSuccess {
                        Toast.makeText(context, "تم حفظ ونشر الإعلان بنجاح", Toast.LENGTH_SHORT).show()
                        onBack()
                    }.onFailure { err ->
                        isError = true
                        statusMsg = err.localizedMessage ?: "تعذر حفظ الإعلان"
                    }
                }
            },
            enabled = !saving && !processingMedia,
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
                Text("حفظ ونشر الإعلان", fontWeight = FontWeight.Bold)
            }
        }
    }
}
