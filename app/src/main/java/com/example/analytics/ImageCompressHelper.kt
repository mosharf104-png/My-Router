package com.example.analytics

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import kotlin.math.min

/**
 * Safely decodes and compresses picked images (supporting JPEG, PNG, WebP, HEIC/HEIF via ImageDecoder
 * + FileDescriptor/ByteArray fallbacks for Android Photo Picker & Gallery URIs) and lightweight
 * video clips (<= 500 KB raw so Base64 fits inside Firestore documents without Firebase Storage).
 */
object ImageCompressHelper {

    const val DEFAULT_MAX_DIM_PX = 820
    const val DEFAULT_QUALITY = 72
    const val MAX_IMAGE_BASE64_LEN = 420_000
    const val MAX_VIDEO_RAW_BYTES = 500_000
    const val MAX_VIDEO_BASE64_LEN = 700_000
    const val MAX_PDF_RAW_BYTES = 500_000
    const val MAX_PDF_BASE64_LEN = 700_000

    suspend fun decodeBitmapFromUri(context: Context, uri: Uri, targetMaxPx: Int = 1280): Result<Bitmap> =
        withContext(Dispatchers.IO) {
            runCatching {
                val resolver = context.contentResolver
                val safeMax = targetMaxPx.coerceIn(320, 2048)

                // 1) Read bytes cleanly (handles single-pass streams & content providers)
                val bytes: ByteArray? = try {
                    resolver.openInputStream(uri)?.use { it.readBytes() }
                } catch (_: Exception) {
                    null
                } ?: try {
                    resolver.openFileDescriptor(uri, "r")?.use { pfd ->
                        FileInputStream(pfd.fileDescriptor).use { it.readBytes() }
                    }
                } catch (_: Exception) {
                    null
                }

                // 2) Try ImageDecoder first on Android 9+ (decodes HEIC/HEIF/WebP + EXIF rotation!)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    try {
                        val source = if (bytes != null && bytes.isNotEmpty()) {
                            ImageDecoder.createSource(bytes)
                        } else {
                            ImageDecoder.createSource(resolver, uri)
                        }
                        val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                            val maxSide = maxOf(info.size.width, info.size.height)
                            if (maxSide > safeMax) {
                                val factor = maxSide.toFloat() / safeMax.toFloat()
                                val w = (info.size.width / factor).toInt().coerceAtLeast(1)
                                val h = (info.size.height / factor).toInt().coerceAtLeast(1)
                                decoder.setTargetSize(w, h)
                            }
                        }
                        return@runCatching decoded
                    } catch (_: Throwable) {
                        // Fall through to BitmapFactory fallbacks below
                    }
                }

                // 3) BitmapFactory from raw ByteArray
                if (bytes != null && bytes.isNotEmpty()) {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, safeMax)
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.let {
                        return@runCatching it
                    }
                }

                // 4) BitmapFactory directly from ParcelFileDescriptor
                try {
                    resolver.openFileDescriptor(uri, "r")?.use { pfd ->
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, bounds)
                        val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, safeMax)
                        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                        BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, opts)?.let {
                            return@runCatching it
                        }
                    }
                } catch (_: Throwable) {
                }

                // 5) Final stream fallback
                resolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)?.let { return@runCatching it }
                }

                error("تعذر فك ترميز الصورة المختارة. جرّب اختيار صورة بصيغة JPG أو PNG من المعرض.")
            }
        }

    suspend fun compressBitmapToBase64(
        source: Bitmap,
        maxDimPx: Int = DEFAULT_MAX_DIM_PX,
        targetQuality: Int = DEFAULT_QUALITY
    ): Result<String> = withContext(Dispatchers.Default) {
        runCatching {
            val safeDim = maxDimPx.coerceIn(240, 1280)
            val scale = min(1f, safeDim.toFloat() / maxOf(source.width, source.height).toFloat())
            val scaled = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    source,
                    (source.width * scale).toInt().coerceAtLeast(1),
                    (source.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else {
                source
            }

            var quality = targetQuality.coerceIn(25, 92)
            var encoded = ""
            while (quality >= 22) {
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                encoded = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                if (encoded.length <= MAX_IMAGE_BASE64_LEN) break
                quality -= 10
            }

            if (scaled !== source && !scaled.isRecycled) {
                scaled.recycle()
            }

            require(encoded.isNotEmpty() && encoded.length <= MAX_IMAGE_BASE64_LEN) {
                "حجم الصورة كبير جدًا حتى بعد الضغط، قلّل دقة أو حجم الصورة قليلًا."
            }
            encoded
        }
    }

    suspend fun compressUriToBase64(
        context: Context,
        uri: Uri,
        maxDimPx: Int = DEFAULT_MAX_DIM_PX,
        targetQuality: Int = DEFAULT_QUALITY
    ): Result<String> {
        val decoded = decodeBitmapFromUri(context, uri, targetMaxPx = maxOf(maxDimPx, 1024))
            .getOrElse { return Result.failure(it) }
        val result = compressBitmapToBase64(decoded, maxDimPx, targetQuality)
        if (!decoded.isRecycled) {
            decoded.recycle()
        }
        return result
    }

    suspend fun readVideoUriToBase64(context: Context, uri: Uri): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val resolver = context.contentResolver
                val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: resolver.openFileDescriptor(uri, "r")?.use { pfd ->
                        FileInputStream(pfd.fileDescriptor).use { it.readBytes() }
                    }
                    ?: error("تعذر قراءة ملف الفيديو المختار.")

                if (bytes.isEmpty()) error("ملف الفيديو فارغ.")
                if (bytes.size > MAX_VIDEO_RAW_BYTES) {
                    val mb = String.format(Locale.US, "%.2f", bytes.size / (1024f * 1024f))
                    error(
                        "حجم الفيديو (${mb} MB) أكبر من الحد المسموح للرفع المباشر داخل التطبيق (480 KB). " +
                            "يمكنك رفعه على استضافة مباشرة ووضع رابط الفيديو (https://...mp4 أو YouTube) بالأسفل ليظهر فورًا للمستخدمين."
                    )
                }
                val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
                require(encoded.length <= MAX_VIDEO_BASE64_LEN) {
                    "حجم الفيديو بعد التحويل يتجاوز الحد المسموح، استخدم رابط https:// مباشر."
                }
                encoded
            }
        }

    fun decodeBase64ToBitmap(raw: String?): Bitmap? {
        if (raw.isNullOrBlank()) return null
        return try {
            val bytes = Base64.decode(raw, Base64.NO_WRAP)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun decodeBase64VideoToCacheFile(
        context: Context,
        cacheKey: String,
        rawBase64: String?
    ): File? = withContext(Dispatchers.IO) {
        if (rawBase64.isNullOrBlank()) return@withContext null
        try {
            val safeKey = cacheKey.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(64)
            val file = File(context.cacheDir, "ad_vid_${safeKey}.mp4")
            val bytes = Base64.decode(rawBase64, Base64.NO_WRAP)
            if (!file.exists() || file.length() != bytes.size.toLong()) {
                file.writeBytes(bytes)
            }
            file
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun readPdfUriToBase64(context: Context, uri: Uri): Result<Pair<String, String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val resolver = context.contentResolver
                val displayName = try {
                    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }
                } catch (_: Exception) {
                    null
                }?.takeIf { it.isNotBlank() }?.take(80) ?: "update_guide.pdf"

                val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: resolver.openFileDescriptor(uri, "r")?.use { pfd ->
                        FileInputStream(pfd.fileDescriptor).use { it.readBytes() }
                    }
                    ?: error("تعذر قراءة ملف PDF المختار.")

                if (bytes.isEmpty()) error("ملف PDF فارغ.")
                if (bytes.size > MAX_PDF_RAW_BYTES) {
                    val mb = String.format(Locale.US, "%.2f", bytes.size / (1024f * 1024f))
                    error(
                        "حجم ملف PDF (${mb} MB) أكبر من الحد المسموح للرفع المباشر داخل قاعدة البيانات (480 KB). " +
                            "ارفعه على Google Drive أو أي رابط https:// وضعه في خانة رابط الـ PDF."
                    )
                }
                val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
                require(encoded.length <= MAX_PDF_BASE64_LEN) {
                    "حجم ملف PDF بعد التحويل يتجاوز الحد المسموح."
                }
                displayName to encoded
            }
        }

    suspend fun decodeBase64PdfToCacheFile(
        context: Context,
        fileName: String,
        rawBase64: String?
    ): File? = withContext(Dispatchers.IO) {
        if (rawBase64.isNullOrBlank()) return@withContext null
        try {
            val safeName = fileName.replace(Regex("[^a-zA-Z0-9._\\-]"), "_")
                .ifBlank { "update_guide.pdf" }
                .let { if (it.endsWith(".pdf", ignoreCase = true)) it else "$it.pdf" }
            val file = File(context.cacheDir, "guide_$safeName")
            val bytes = Base64.decode(rawBase64, Base64.NO_WRAP)
            if (!file.exists() || file.length() != bytes.size.toLong()) {
                file.writeBytes(bytes)
            }
            file
        } catch (_: Throwable) {
            null
        }
    }

    private fun computeInSampleSize(outW: Int, outH: Int, maxPx: Int): Int {
        if (outW <= 0 || outH <= 0) return 1
        var sample = 1
        val maxSide = maxOf(outW, outH)
        while (maxSide / sample > maxPx * 2) {
            sample *= 2
        }
        return sample
    }
}
