package com.example.analytics

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties

@Keep
@IgnoreExtraProperties
data class AdBanner(
    @DocumentId val id: String = "",
    val title: String = "",
    val description: String = "",
    val imageUrl: String = "",
    val imageBase64: String = "",
    val targetUrl: String = "",
    val ctaLabel: String = "",
    val active: Boolean = false,
    val updatedBy: String = "",
    val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SupportConfig(
    @DocumentId val id: String = "",
    val whatsappEnabled: Boolean = false,
    val whatsappNumber: String = "",
    val updatedBy: String = "",
    val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AppUpdateConfig(
    @DocumentId val id: String = "",
    val enabled: Boolean = false,
    val latestVersionCode: Int = 1,
    val latestVersionName: String = "",
    val message: String = "",
    val downloadUrl: String = "",
    val forceUpdate: Boolean = false,
    val updatedBy: String = "",
    val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class BannerViewer(
    @DocumentId val id: String = "",
    val userId: String = "",
    val bannerId: String = "",
    val viewCount: Long = 0L,
    val clickCount: Long = 0L,
    val firstViewedAt: Timestamp? = null,
    val lastViewedAt: Timestamp? = null,
    val lastClickedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AppUserPresence(
    @DocumentId val id: String = "",
    val userId: String = "",
    val routerFamily: String = "GENERIC",
    val routerModel: String = "",
    val appVersion: String = "",
    val lastDayKey: String = "",
    val lastMonthKey: String = "",
    val firstSeenAt: Timestamp? = null,
    val lastSeenAt: Timestamp? = null
)

enum class SupportCategory(val wireValue: String, val labelAr: String) {
    SUGGESTION("SUGGESTION", "اقتراح ميزة"),
    CONNECTION("CONNECTION", "مشكلة اتصال"),
    ROUTER_MODEL("ROUTER_MODEL", "موديل راوتر"),
    FEATURE_BUG("FEATURE_BUG", "خلل في أداة"),
    OTHER("OTHER", "أخرى");

    companion object {
        fun fromWire(raw: String?): SupportCategory =
            entries.firstOrNull { it.wireValue == raw } ?: OTHER
    }
}

enum class TicketStatus(val wireValue: String, val labelAr: String) {
    NEW("NEW", "جديدة"),
    IN_REVIEW("IN_REVIEW", "قيد المراجعة"),
    RESOLVED("RESOLVED", "تم الحل");

    companion object {
        fun fromWire(raw: String?): TicketStatus =
            entries.firstOrNull { it.wireValue == raw } ?: NEW
    }
}

@Keep
@IgnoreExtraProperties
data class SupportTicket(
    @DocumentId val id: String = "",
    val userId: String = "",
    val category: String = "OTHER",
    val message: String = "",
    val routerFamily: String = "GENERIC",
    val routerModel: String = "",
    val appVersion: String = "",
    val screenshotBase64: String = "",
    val diagnosticSummary: String = "",
    val status: String = "NEW",
    val adminNote: String = "",
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SupportMessage(
    @DocumentId val id: String = "",
    val ticketId: String = "",
    val ticketOwnerId: String = "",
    val senderId: String = "",
    val senderRole: String = "USER", // "USER" or "ADMIN"
    val text: String = "",
    val screenshotBase64: String = "",
    val createdAt: Timestamp? = null
)

/**
 * Aggregated real metrics computed in the Owner Admin Dashboard from Firestore collections.
 */
data class OwnerAnalyticsSummary(
    val totalUsers: Int = 0,
    val onlineNow: Int = 0,
    val dauToday: Int = 0,
    val mauThisMonth: Int = 0,
    val uniqueBannerViewers: Int = 0,
    val totalBannerImpressions: Long = 0L,
    val totalBannerClicks: Long = 0L,
    val routerFamilyCounts: Map<String, Int> = emptyMap(),
    val openTicketsCount: Int = 0
)
