package com.example.ui.screens

import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Videocam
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
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import com.example.analytics.AdAnalyticsRepository
import com.example.analytics.AdBanner
import com.example.analytics.AdMediaType
import com.example.analytics.AdScaleMode
import com.example.analytics.ImageCompressHelper
import kotlinx.coroutines.launch

/**
 * Direct advertiser banner supporting:
 * - Uploaded compressed JPEG images (`imageBase64`) or HTTPS image URLs (`imageUrl`)
 * - Inline looping video ads from lightweight uploaded clips (`videoBase64`) or direct HTTPS MP4/WebM URLs (`videoUrl`)
 * - External video links (e.g., YouTube/Reels) with a clean Play overlay
 * - Admin-controlled media height (`displayHeightDp`) and scaling (`CROP` / `FIT`)
 * - Deduplicated unique viewer impression & click tracking
 */
@Composable
fun DirectAdBanner(
    banner: AdBanner,
    repository: AdAnalyticsRepository,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(banner.id, banner.updatedAt?.seconds) {
        if (banner.id.isNotBlank()) {
            repository.recordBannerImpression(banner.id)
        }
    }

    val safeTargetUrl = banner.targetUrl.trim().takeIf { it.startsWith("https://") }
    val safeImageUrl = banner.imageUrl.trim().takeIf { it.startsWith("https://") }
    val safeVideoUrl = banner.videoUrl.trim().takeIf { it.startsWith("https://") }
    val mediaType = AdMediaType.fromWire(banner.mediaType)
    val scaleMode = AdScaleMode.fromWire(banner.contentScaleMode)
    val contentScale = if (scaleMode == AdScaleMode.FIT) ContentScale.Fit else ContentScale.Crop
    val mediaHeight = banner.displayHeightDp.coerceIn(80, 320).dp

    val bannerBitmap = remember(banner.imageBase64) {
        ImageCompressHelper.decodeBase64ToBitmap(banner.imageBase64)
    }

    val isDirectVideoUrl = safeVideoUrl != null && isDirectPlayableVideoUrl(safeVideoUrl)
    val hasInlineBase64Video = mediaType == AdMediaType.VIDEO && banner.videoBase64.isNotBlank()
    val hasDirectPlayableVideo = mediaType == AdMediaType.VIDEO && (hasInlineBase64Video || isDirectVideoUrl)
    val hasExternalVideoLink = mediaType == AdMediaType.VIDEO && safeVideoUrl != null && !isDirectVideoUrl && !hasInlineBase64Video

    var localVideoUri by remember(banner.id, banner.videoBase64.length) { mutableStateOf<Uri?>(null) }
    LaunchedEffect(banner.id, banner.videoBase64) {
        if (hasInlineBase64Video) {
            val file = ImageCompressHelper.decodeBase64VideoToCacheFile(
                context = context,
                cacheKey = "${banner.id}_${banner.videoBase64.hashCode()}",
                rawBase64 = banner.videoBase64
            )
            localVideoUri = file?.let { Uri.fromFile(it) }
        } else {
            localVideoUri = null
        }
    }

    val activeVideoUri: Uri? = when {
        hasInlineBase64Video -> localVideoUri
        isDirectVideoUrl -> safeVideoUrl?.let { Uri.parse(it) }
        else -> null
    }

    val hasVisualMedia = hasDirectPlayableVideo || hasExternalVideoLink || bannerBitmap != null || safeImageUrl != null

    fun openUrl(url: String) {
        scope.launch {
            if (banner.id.isNotBlank()) repository.recordBannerClick(banner.id)
        }
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
        }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (safeTargetUrl != null) {
                    Modifier.clickable { openUrl(safeTargetUrl) }
                } else if (hasExternalVideoLink && safeVideoUrl != null) {
                    Modifier.clickable { openUrl(safeVideoUrl) }
                } else {
                    Modifier
                }
            )
            .testTag("direct_ad_banner_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            when {
                hasDirectPlayableVideo && activeVideoUri != null -> {
                    InlineVideoBannerPlayer(
                        videoUri = activeVideoUri,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(mediaHeight)
                            .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                    )
                }

                hasExternalVideoLink && safeVideoUrl != null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(mediaHeight)
                            .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                            .background(Color.Black.copy(alpha = 0.85f))
                            .clickable { openUrl(safeVideoUrl) },
                        contentAlignment = Alignment.Center
                    ) {
                        if (bannerBitmap != null) {
                            Image(
                                bitmap = bannerBitmap.asImageBitmap(),
                                contentDescription = banner.title,
                                contentScale = contentScale,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else if (safeImageUrl != null) {
                            AsyncImage(
                                model = safeImageUrl,
                                contentDescription = banner.title,
                                contentScale = contentScale,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        Surface(
                            color = Color.Black.copy(alpha = 0.65f),
                            shape = CircleShape,
                            modifier = Modifier.size(56.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = "تشغيل الفيديو",
                                    tint = Color.White,
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                        }
                        Surface(
                            color = Color.Black.copy(alpha = 0.65f),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Default.Videocam, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                                Text("فيديو", style = MaterialTheme.typography.labelSmall, color = Color.White)
                            }
                        }
                    }
                }

                bannerBitmap != null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(mediaHeight)
                            .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                            .background(
                                if (scaleMode == AdScaleMode.FIT) Color.Black.copy(alpha = 0.08f) else Color.Transparent
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            bitmap = bannerBitmap.asImageBitmap(),
                            contentDescription = banner.title,
                            contentScale = contentScale,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                safeImageUrl != null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(mediaHeight)
                            .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                            .background(
                                if (scaleMode == AdScaleMode.FIT) Color.Black.copy(alpha = 0.08f) else Color.Transparent
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        AsyncImage(
                            model = safeImageUrl,
                            contentDescription = banner.title,
                            contentScale = contentScale,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (!hasVisualMedia) {
                    Surface(
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(
                            imageVector = if (mediaType == AdMediaType.VIDEO) Icons.Default.Videocam else Icons.Default.Campaign,
                            contentDescription = "إعلان",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .padding(8.dp)
                                .size(22.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "إعلان",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = banner.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (banner.description.isNotBlank()) {
                        Text(
                            text = banner.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                val actionUrl = safeTargetUrl ?: if (hasExternalVideoLink) safeVideoUrl else null
                if (actionUrl != null) {
                    FilledTonalButton(
                        onClick = { openUrl(actionUrl) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("direct_ad_cta_button")
                    ) {
                        Text(
                            text = banner.ctaLabel.ifBlank { if (hasExternalVideoLink) "مشاهدة" else "فتح" },
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            softWrap = false
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Renders a list of banners matching a placement slot cleanly with spacing.
 */
@Composable
fun DirectAdBannerList(
    banners: List<AdBanner>,
    repository: AdAnalyticsRepository,
    modifier: Modifier = Modifier
) {
    if (banners.isEmpty()) return
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        banners.forEach { banner ->
            key(banner.id) {
                DirectAdBanner(banner = banner, repository = repository)
            }
        }
    }
}

@Composable
private fun InlineVideoBannerPlayer(
    videoUri: Uri,
    modifier: Modifier = Modifier
) {
    var isMuted by remember { mutableStateOf(true) }
    var isPaused by remember { mutableStateOf(false) }
    var hasError by remember(videoUri) { mutableStateOf(false) }
    var mediaPlayerRef by remember { mutableStateOf<MediaPlayer?>(null) }
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }

    Box(modifier = modifier.background(Color.Black)) {
        if (!hasError) {
            AndroidView(
                factory = { ctx ->
                    VideoView(ctx).apply {
                        videoViewRef = this
                        setVideoURI(videoUri)
                        setOnPreparedListener { mp ->
                            mediaPlayerRef = mp
                            mp.isLooping = true
                            val vol = if (isMuted) 0f else 1f
                            mp.setVolume(vol, vol)
                            if (!isPaused) start()
                        }
                        setOnErrorListener { _, _, _ ->
                            hasError = true
                            true
                        }
                    }
                },
                update = { view ->
                    val vol = if (isMuted) 0f else 1f
                    runCatching { mediaPlayerRef?.setVolume(vol, vol) }
                    if (isPaused && view.isPlaying) {
                        runCatching { view.pause() }
                    } else if (!isPaused && !view.isPlaying && mediaPlayerRef != null) {
                        runCatching { view.start() }
                    }
                },
                onRelease = { view ->
                    runCatching { view.stopPlayback() }
                    mediaPlayerRef = null
                    videoViewRef = null
                },
                modifier = Modifier.fillMaxSize()
            )

            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(
                    onClick = { isMuted = !isMuted },
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = Color.Black.copy(alpha = 0.55f),
                        contentColor = Color.White
                    ),
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = if (isMuted) "تشغيل الصوت" else "كتم الصوت",
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = { isPaused = !isPaused },
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = Color.Black.copy(alpha = 0.55f),
                        contentColor = Color.White
                    ),
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                        contentDescription = if (isPaused) "تشغيل الفيديو" else "إيقاف مؤقت",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        } else {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Default.Videocam, contentDescription = null, tint = Color.White.copy(alpha = 0.7f))
                    Text("تعذر تشغيل الفيديو", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

private fun isDirectPlayableVideoUrl(url: String): Boolean {
    val clean = url.substringBefore('?').substringBefore('#').lowercase()
    return clean.endsWith(".mp4") || clean.endsWith(".webm") || clean.endsWith(".mov") ||
        clean.endsWith(".m3u8") || clean.endsWith(".3gp") || clean.endsWith(".mkv")
}
