package com.example.analytics

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.min

/**
 * Safely compresses a picked screenshot URI into a lightweight Base64 JPEG string
 * (<= 400KB chars) so screenshots fit cleanly inside Firestore documents without needing
 * Firebase Storage or broad storage permissions (uses Android Photo Picker).
 */
object ImageCompressHelper {

    private const val MAX_DIM_PX = 820
    private const val MAX_BASE64_LEN = 420_000

    suspend fun compressUriToBase64(context: Context, uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                ?: error("تعذر قراءة الصورة المختارة")

            var sampleSize = 1
            val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
            while (maxSide / sampleSize > MAX_DIM_PX * 2) {
                sampleSize *= 2
            }

            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: error("تعذر فك ضغط الصورة")

            val scale = min(1f, MAX_DIM_PX.toFloat() / maxOf(decoded.width, decoded.height).toFloat())
            val scaled = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * scale).toInt().coerceAtLeast(1),
                    (decoded.height * scale).toInt().coerceAtLeast(1),
                    true
                ).also { if (it !== decoded) decoded.recycle() }
            } else {
                decoded
            }

            var quality = 72
            var encoded = ""
            while (quality >= 25) {
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                encoded = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                if (encoded.length <= MAX_BASE64_LEN) break
                quality -= 12
            }
            scaled.recycle()
            require(encoded.length <= MAX_BASE64_LEN) {
                "حجم الصورة كبير جدًا بعد الضغط، جرب لقطة شاشة أصغر."
            }
            encoded
        }
    }

    fun decodeBase64ToBitmap(raw: String?): Bitmap? {
        if (raw.isNullOrBlank()) return null
        return try {
            val bytes = Base64.decode(raw, Base64.NO_WRAP)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Exception) {
            null
        }
    }
}
