package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.example.analytics.ImageCompressHelper
import kotlinx.coroutines.launch

/**
 * Compact, non-intrusive direct advertiser banner.
 * Tracks deduplicated unique viewers & impressions per signed-in user, supports uploaded Base64
 * banner artwork or HTTPS image URLs, and validates https:// click URLs.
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
    val bannerBitmap = remember(banner.imageBase64) {
        ImageCompressHelper.decodeBase64ToBitmap(banner.imageBase64)
    }
    val hasVisualMedia = bannerBitmap != null || safeImageUrl != null

    Card(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (safeTargetUrl != null) {
                    Modifier.clickable {
                        scope.launch {
                            repository.recordBannerClick(banner.id)
                        }
                        try {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeTargetUrl))
                            context.startActivity(intent)
                        } catch (_: Exception) {
                        }
                    }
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
            if (bannerBitmap != null) {
                Image(
                    bitmap = bannerBitmap.asImageBitmap(),
                    contentDescription = banner.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(128.dp)
                        .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                )
            } else if (safeImageUrl != null) {
                AsyncImage(
                    model = safeImageUrl,
                    contentDescription = banner.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(128.dp)
                        .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                )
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
                            imageVector = Icons.Default.Campaign,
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
                if (safeTargetUrl != null) {
                    FilledTonalButton(
                        onClick = {
                            scope.launch { repository.recordBannerClick(banner.id) }
                            try {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safeTargetUrl)))
                            } catch (_: Exception) {
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("direct_ad_cta_button")
                    ) {
                        Text(
                            text = banner.ctaLabel.ifBlank { "فتح" },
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
