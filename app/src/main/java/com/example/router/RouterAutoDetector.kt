package com.example.router

import android.net.Network
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Automatic, zero-credential local Wi-Fi router fingerprinter.
 * Runs right when the app opens on Wi-Fi to detect router family, model, ISP, and login hint.
 * Never sends passwords or modifies router state; strictly reads the public LAN login page header/title.
 */
object RouterAutoDetector {

    private val TITLE_REGEX = Regex("(?is)<title[^>]*>(.*?)</title>")

    suspend fun detect(
        gatewayIp: String,
        wifiNetwork: Network?
    ): DetectedRouterState = withContext(Dispatchers.IO) {
        val now = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        if (!RouterSecurityHelper.isValidPrivateLanIp(gatewayIp)) {
            return@withContext DetectedRouterState(
                isScanning = false,
                isDetected = false,
                profile = RouterCatalog.GENERIC_PROFILE,
                confidenceLabelAr = "عنوان غير صالح",
                lastCheckedAt = now
            )
        }

        val probeUrls = listOf(
            "http://$gatewayIp/",
            "http://$gatewayIp/index.asp",
            "http://$gatewayIp/login.html",
            "http://$gatewayIp/html/index.html"
        )

        var bestProfile: RouterProfile? = null
        var bestIsp: String? = null
        var bestTitle: String? = null
        var bestProtocol = "HTTP"

        for (rawUrl in probeUrls) {
            val res = fetchLocalSignature(rawUrl, wifiNetwork) ?: continue
            val (profile, isp) = RouterCatalog.matchSignature(
                title = res.title,
                bodySnippet = res.bodySnippet,
                serverHeader = res.serverHeader,
                wwwAuthHeader = res.wwwAuthHeader,
                locationHeader = res.locationHeader,
                gatewayIp = gatewayIp
            )
            if (res.title.isNotBlank() && bestTitle == null) {
                bestTitle = res.title.take(64)
            }
            if (res.locationHeader.startsWith("https://", ignoreCase = true)) {
                bestProtocol = "HTTPS"
            }
            if (profile.family != RouterFamily.GENERIC) {
                bestProfile = profile
                bestIsp = isp
                break
            } else if (bestProfile == null) {
                bestProfile = profile
                bestIsp = isp
            }
        }

        val finalProfile = bestProfile ?: if (gatewayIp == "192.168.100.1") {
            RouterCatalog.findById("huawei_eg8145v5")
        } else {
            RouterCatalog.GENERIC_PROFILE
        }
        val detected = finalProfile.family != RouterFamily.GENERIC
        DetectedRouterState(
            isScanning = false,
            isDetected = detected,
            isManualOverride = false,
            profile = finalProfile,
            detectedIsp = bestIsp,
            detectedProtocol = bestProtocol,
            detectedTitle = bestTitle,
            confidenceLabelAr = when {
                detected && bestTitle != null -> "اكتشاف مؤكد"
                detected -> "اكتشاف تلقائي"
                else -> "تعرّف عام — يمكنك التحديد يدويًا"
            },
            lastCheckedAt = now
        )
    }

    private data class HttpSignature(
        val title: String = "",
        val bodySnippet: String = "",
        val serverHeader: String = "",
        val wwwAuthHeader: String = "",
        val locationHeader: String = ""
    )

    private fun fetchLocalSignature(rawUrl: String, wifiNetwork: Network?): HttpSignature? {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(rawUrl)
            conn = (if (wifiNetwork != null) {
                wifiNetwork.openConnection(url)
            } else {
                url.openConnection()
            }) as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 2200
            conn.readTimeout = 2200
            conn.requestMethod = "GET"
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml")

            val serverHeader = conn.getHeaderField("Server").orEmpty()
            val wwwAuthHeader = conn.getHeaderField("WWW-Authenticate").orEmpty()
            val locationHeader = conn.getHeaderField("Location").orEmpty()

            val stream = try {
                if (conn.responseCode in 200..399) conn.inputStream else conn.errorStream
            } catch (_: Exception) {
                null
            }
            val bodySnippet = if (stream != null) {
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                    val sb = StringBuilder()
                    val buf = CharArray(2048)
                    var total = 0
                    while (total < 16384) {
                        val read = reader.read(buf)
                        if (read <= 0) break
                        sb.append(buf, 0, read)
                        total += read
                    }
                    sb.toString()
                }
            } else {
                ""
            }
            val title = TITLE_REGEX.find(bodySnippet)?.groupValues?.getOrNull(1)
                ?.replace(Regex("\\s+"), " ")
                ?.trim()
                .orEmpty()

            if (serverHeader.isBlank() && wwwAuthHeader.isBlank() && locationHeader.isBlank() && bodySnippet.isBlank()) {
                null
            } else {
                HttpSignature(
                    title = title,
                    bodySnippet = bodySnippet,
                    serverHeader = serverHeader,
                    wwwAuthHeader = wwwAuthHeader,
                    locationHeader = locationHeader
                )
            }
        } catch (_: Exception) {
            null
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }
    }
}
