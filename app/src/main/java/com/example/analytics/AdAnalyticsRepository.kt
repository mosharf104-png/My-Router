package com.example.analytics

import android.content.Context
import android.util.Log
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Single Firestore repository for:
 * 1. Direct advertiser banner config (remote-editable without rebuilding APK)
 * 2. Exact deduplicated unique banner viewers, impressions, and clicks
 * 3. Anonymous app presence telemetry (installs, online now, DAU/MAU, router family distribution)
 * 4. Internal two-way support chat tickets & messages (optional screenshots, owner email hidden)
 *
 * ALWAYS uses R.string.firestore_database_id — never parameterless getInstance().
 */
class AdAnalyticsRepository private constructor(
    private val db: FirebaseFirestore?,
    private val auth: FirebaseAuth?
) {

    constructor(db: FirebaseFirestore) : this(
        db = db,
        auth = try {
            Firebase.auth
        } catch (_: Exception) {
            null
        }
    )

    constructor(context: Context) : this(
        db = createSafeFirestore(context),
        auth = createSafeAuth(context)
    )

    val isAvailable: Boolean
        get() = db != null && auth != null

    val isSignedIn: Boolean
        get() = try {
            auth?.currentUser != null
        } catch (_: Exception) {
            false
        }

    companion object {
        const val ACTIVE_BANNER_ID = "current"
        const val SUPPORT_CONFIG_ID = "support"
        const val UPDATE_CONFIG_ID = "update"
        private const val ONLINE_WINDOW_MS = 5 * 60 * 1000L
        private const val OWNER_ADMIN_EMAIL = "mosharf104@gmail.com"
        private const val UNAVAILABLE_MSG = "الخدمات السحابية غير مفعّلة في هذه النسخة (يلزم ملف google-services.json)."

        private fun createSafeFirestore(context: Context): FirebaseFirestore? {
            val appCtx = context.applicationContext
            return try {
                if (FirebaseApp.getApps(appCtx).isEmpty()) {
                    FirebaseApp.initializeApp(appCtx)
                }
                if (FirebaseApp.getApps(appCtx).isEmpty()) {
                    Log.w("AdAnalyticsRepo", "FirebaseApp not initialized; cloud features disabled for this build.")
                    return null
                }
                FirebaseFirestore.getInstance(appCtx.getString(R.string.firestore_database_id))
            } catch (e: Exception) {
                Log.w("AdAnalyticsRepo", "FirebaseFirestore unavailable: ${e.message}")
                null
            }
        }

        private fun createSafeAuth(context: Context): FirebaseAuth? {
            val appCtx = context.applicationContext
            return try {
                if (FirebaseApp.getApps(appCtx).isEmpty()) return null
                Firebase.auth
            } catch (e: Exception) {
                Log.w("AdAnalyticsRepo", "FirebaseAuth unavailable: ${e.message}")
                null
            }
        }
    }

    private fun <T> unavailableFailure(): Result<T> =
        Result.failure(IllegalStateException(UNAVAILABLE_MSG))

    private fun requireUserId(): String =
        auth?.currentUser?.uid
            ?: throw IllegalStateException("يرجى تسجيل الدخول بحساب Google أولًا.")

    fun isCurrentUserAdminSync(): Boolean {
        val user = auth?.currentUser ?: return false
        return user.email.equals(OWNER_ADMIN_EMAIL, ignoreCase = true) && user.isEmailVerified
    }

    suspend fun checkIsAdmin(): Boolean {
        val firestore = db ?: return false
        val user = auth?.currentUser ?: return false
        if (isCurrentUserAdminSync()) return true
        return try {
            val doc = firestore.collection("admins").document(user.uid).get().await()
            doc.exists()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    private fun utcDayKey(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date())
    }

    private fun utcMonthKey(): String {
        val fmt = SimpleDateFormat("yyyy-MM", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date())
    }

    // === 1. PUBLIC NON-PII DIRECT AD BANNER & SUPPORT CONFIG ===

    fun observeActiveBanners(): Flow<List<AdBanner>> {
        val firestore = db ?: return flowOf(emptyList())
        return firestore.collection("ad_banners")
            .whereEqualTo("active", true)
            .snapshots()
            .map { snap ->
                snap.toObjects(AdBanner::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    .filter { it.active && it.title.isNotBlank() }
                    .sortedByDescending { it.updatedAt?.toDate()?.time ?: 0L }
            }
            .catch { error ->
                val fsErr = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (fsErr == null && error is CancellationException) throw error
                if (fsErr != null && fsErr.code != FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    handleFirestoreError(fsErr, OperationType.LIST, "ad_banners")
                }
                emit(emptyList())
            }
    }

    fun observeActiveBanner(): Flow<AdBanner?> =
        observeActiveBanners().map { it.firstOrNull() }

    fun observeAllBannersForAdmin(): Flow<List<AdBanner>> = flow {
        val firestore = db ?: return@flow emit(emptyList())
        requireUserId()
        emitAll(
            firestore.collection("ad_banners")
                .snapshots()
                .map { snap ->
                    snap.toObjects(AdBanner::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.updatedAt?.toDate()?.time ?: 0L }
                }
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsErr == null && error is CancellationException) throw error
                    if (fsErr != null) {
                        handleFirestoreError(fsErr, OperationType.LIST, "ad_banners")
                    }
                    throw error
                }
        )
    }

    suspend fun fetchBannerForAdmin(bannerId: String = ACTIVE_BANNER_ID): AdBanner? {
        val firestore = db ?: return null
        return try {
            val snap = firestore.collection("ad_banners").document(bannerId).get().await()
            snap.toObject(AdBanner::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    suspend fun fetchSupportConfig(): SupportConfig? {
        val firestore = db ?: return null
        return try {
            val snap = firestore.collection("app_config").document(SUPPORT_CONFIG_ID).get().await()
            snap.toObject(SupportConfig::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    fun observeUpdateConfig(): Flow<AppUpdateConfig?> {
        val firestore = db ?: return flowOf(null)
        return firestore.collection("app_config").document(UPDATE_CONFIG_ID)
            .snapshots()
            .map { snap ->
                snap.toObject(AppUpdateConfig::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
            .catch { error ->
                val fsErr = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (fsErr == null && error is CancellationException) throw error
                if (fsErr != null && fsErr.code != FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    handleFirestoreError(fsErr, OperationType.GET, "app_config/$UPDATE_CONFIG_ID")
                }
                emit(null)
            }
    }

    suspend fun fetchUpdateConfig(): AppUpdateConfig? {
        val firestore = db ?: return null
        return try {
            val snap = firestore.collection("app_config").document(UPDATE_CONFIG_ID).get().await()
            snap.toObject(AppUpdateConfig::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    // === 2. APP PRESENCE TELEMETRY (INSTALLS / ONLINE / DAU / MAU) ===

    suspend fun recordPresence(
        routerFamily: String,
        routerModel: String?,
        appVersion: String
    ): Result<Unit> {
        val firestore = db ?: return Result.success(Unit)
        val uid = auth?.currentUser?.uid ?: return Result.success(Unit)
        val path = "app_users/$uid"
        return try {
            val validFamily = routerFamily.takeIf {
                it in setOf("HUAWEI", "ZTE", "TPLINK", "NOKIA", "DLINK", "TENDA_ZYXEL", "GENERIC")
            } ?: "GENERIC"
            val docRef = firestore.collection("app_users").document(uid)
            val snap = docRef.get().await()
            val modelClean = routerModel?.take(80).orEmpty()
            if (!snap.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "routerFamily" to validFamily,
                    "routerModel" to modelClean.ifBlank { null },
                    "appVersion" to appVersion.take(24),
                    "lastDayKey" to utcDayKey(),
                    "lastMonthKey" to utcMonthKey(),
                    "firstSeenAt" to FieldValue.serverTimestamp(),
                    "lastSeenAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.set(payload).await()
            } else {
                val payload = mapOf(
                    "routerFamily" to validFamily,
                    "routerModel" to modelClean.ifBlank { null },
                    "appVersion" to appVersion.take(24),
                    "lastDayKey" to utcDayKey(),
                    "lastMonthKey" to utcMonthKey(),
                    "lastSeenAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.update(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // === 3. DEDUPLICATED BANNER IMPRESSIONS, UNIQUE VIEWERS & CLICKS ===

    suspend fun recordBannerImpression(bannerId: String): Result<Unit> {
        val firestore = db ?: return Result.success(Unit)
        val uid = auth?.currentUser?.uid ?: return Result.success(Unit)
        if (bannerId.isBlank()) return Result.success(Unit)
        val path = "ad_banners/$bannerId/viewers/$uid"
        return try {
            val docRef = firestore.collection("ad_banners").document(bannerId).collection("viewers").document(uid)
            val snap = docRef.get().await()
            if (!snap.exists()) {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "bannerId" to bannerId,
                        "viewCount" to 1L,
                        "clickCount" to 0L,
                        "firstViewedAt" to FieldValue.serverTimestamp(),
                        "lastViewedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                val currentViews = (snap.data?.get("viewCount") as? Number)?.toLong() ?: 1L
                docRef.update(
                    mapOf(
                        "viewCount" to (currentViews + 1L),
                        "lastViewedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun recordBannerClick(bannerId: String): Result<Unit> {
        val firestore = db ?: return Result.success(Unit)
        val uid = auth?.currentUser?.uid ?: return Result.success(Unit)
        if (bannerId.isBlank()) return Result.success(Unit)
        val path = "ad_banners/$bannerId/viewers/$uid"
        return try {
            val docRef = firestore.collection("ad_banners").document(bannerId).collection("viewers").document(uid)
            val snap = docRef.get().await()
            if (!snap.exists()) {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "bannerId" to bannerId,
                        "viewCount" to 1L,
                        "clickCount" to 1L,
                        "firstViewedAt" to FieldValue.serverTimestamp(),
                        "lastViewedAt" to FieldValue.serverTimestamp(),
                        "lastClickedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                val currentClicks = (snap.data?.get("clickCount") as? Number)?.toLong() ?: 0L
                docRef.update(
                    mapOf(
                        "clickCount" to (currentClicks + 1L),
                        "lastClickedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // === 4. OWNER ADMIN CONTROLS & REAL ANALYTICS ===

    suspend fun saveAdBanner(
        bannerId: String? = null,
        title: String,
        description: String,
        imageUrl: String,
        targetUrl: String,
        ctaLabel: String,
        active: Boolean,
        imageBase64: String = "",
        mediaType: String = "IMAGE",
        videoUrl: String = "",
        videoBase64: String = "",
        placement: String = "ALL_SCREENS",
        displayHeightDp: Int = 140,
        contentScaleMode: String = "CROP"
    ): Result<String> {
        val firestore = db ?: return unavailableFailure()
        val targetId = bannerId?.takeIf { it.isNotBlank() && it.matches(Regex("^[a-zA-Z0-9_\\-]{1,128}$")) }
            ?: "ad_${System.currentTimeMillis()}"
        val path = "ad_banners/$targetId"
        return try {
            val uid = requireUserId()
            val cleanTitle = title.trim().take(120)
            require(cleanTitle.isNotEmpty()) { "يرجى إدخال عنوان الإعلان" }
            val cleanImg = imageUrl.trim()
            val cleanVideoUrl = videoUrl.trim()
            val cleanUrl = targetUrl.trim()
            val cleanBase64 = imageBase64.trim()
            val cleanVideoBase64 = videoBase64.trim()
            val validMediaType = AdMediaType.fromWire(mediaType).wireValue
            val validPlacement = AdPlacement.fromWire(placement).wireValue
            val validScaleMode = AdScaleMode.fromWire(contentScaleMode).wireValue
            val safeHeight = displayHeightDp.coerceIn(80, 320)

            require(cleanImg.isEmpty() || cleanImg.startsWith("https://")) { "رابط الصورة يجب أن يبدأ بـ https://" }
            require(cleanVideoUrl.isEmpty() || cleanVideoUrl.startsWith("https://")) { "رابط الفيديو يجب أن يبدأ بـ https://" }
            require(cleanUrl.isEmpty() || cleanUrl.startsWith("https://")) { "رابط الإعلان يجب أن يبدأ بـ https://" }
            require(cleanBase64.length <= 450_000) { "حجم صورة البانر كبير جدًا بعد الضغط" }
            require(cleanVideoBase64.length <= 700_000) { "حجم الفيديو كبير جدًا، استخدم رابط https:// مباشر" }
            require(cleanBase64.length + cleanVideoBase64.length <= 800_000) {
                "إجمالي حجم الوسائط يتجاوز الحد المسموح (اختر صورة أو فيديو فقط)."
            }

            val docRef = firestore.collection("ad_banners").document(targetId)
            val payload = mapOf(
                "title" to cleanTitle,
                "description" to description.trim().take(300),
                "mediaType" to validMediaType,
                "imageUrl" to cleanImg.take(500),
                "imageBase64" to cleanBase64,
                "videoUrl" to cleanVideoUrl.take(500),
                "videoBase64" to cleanVideoBase64,
                "placement" to validPlacement,
                "displayHeightDp" to safeHeight,
                "contentScaleMode" to validScaleMode,
                "targetUrl" to cleanUrl.take(500),
                "ctaLabel" to ctaLabel.trim().take(40),
                "active" to active,
                "updatedBy" to uid,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            val snap = docRef.get().await()
            if (snap.exists()) {
                docRef.update(payload).await()
            } else {
                docRef.set(payload).await()
            }
            Result.success(targetId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun toggleAdBannerActive(bannerId: String, active: Boolean): Result<Unit> {
        val firestore = db ?: return unavailableFailure()
        val path = "ad_banners/$bannerId"
        return try {
            val uid = requireUserId()
            firestore.collection("ad_banners").document(bannerId).update(
                mapOf(
                    "active" to active,
                    "updatedBy" to uid,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteAdBanner(bannerId: String): Result<Unit> {
        val firestore = db ?: return unavailableFailure()
        val path = "ad_banners/$bannerId"
        return try {
            requireUserId()
            firestore.collection("ad_banners").document(bannerId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun saveSupportConfig(whatsappEnabled: Boolean, whatsappNumber: String): Result<Unit> {
        val firestore = db ?: return unavailableFailure()
        val path = "app_config/$SUPPORT_CONFIG_ID"
        return try {
            val uid = requireUserId()
            val digits = whatsappNumber.filter { it.isDigit() }
            if (whatsappEnabled && digits.length !in 8..16) {
                error("أدخل رقم واتساب صحيح بالصيغة الدولية (مثال: 201012345678)")
            }
            val docRef = firestore.collection("app_config").document(SUPPORT_CONFIG_ID)
            val payload = mapOf(
                "whatsappEnabled" to whatsappEnabled,
                "whatsappNumber" to digits,
                "updatedBy" to uid,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            val snap = docRef.get().await()
            if (snap.exists()) docRef.update(payload).await() else docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun saveUpdateConfig(
        enabled: Boolean,
        latestVersionCode: Int,
        latestVersionName: String,
        message: String,
        downloadUrl: String,
        forceUpdate: Boolean,
        guidePdfName: String = "",
        guidePdfUrl: String = "",
        guidePdfBase64: String = ""
    ): Result<Unit> {
        val firestore = db ?: return unavailableFailure()
        val path = "app_config/$UPDATE_CONFIG_ID"
        return try {
            val uid = requireUserId()
            require(latestVersionCode in 1..999_999) { "رقم الإصدار (Version Code) يجب أن يكون رقمًا صحيحًا أكبر من 0" }
            val cleanUrl = downloadUrl.trim()
            val cleanPdfUrl = guidePdfUrl.trim()
            val cleanPdfBase64 = guidePdfBase64.trim()
            require(cleanUrl.isEmpty() || cleanUrl.startsWith("https://")) { "رابط التحميل يجب أن يبدأ بـ https://" }
            require(cleanPdfUrl.isEmpty() || cleanPdfUrl.startsWith("https://")) { "رابط ملف PDF يجب أن يبدأ بـ https://" }
            require(cleanPdfBase64.length <= 700_000) { "حجم ملف PDF يتجاوز الحد المسموح للرفع المباشر" }

            val docRef = firestore.collection("app_config").document(UPDATE_CONFIG_ID)
            val payload = mapOf(
                "enabled" to enabled,
                "latestVersionCode" to latestVersionCode,
                "latestVersionName" to latestVersionName.trim().take(24),
                "message" to message.trim().take(500),
                "downloadUrl" to cleanUrl.take(500),
                "guidePdfName" to guidePdfName.trim().take(80),
                "guidePdfUrl" to cleanPdfUrl.take(500),
                "guidePdfBase64" to cleanPdfBase64,
                "forceUpdate" to forceUpdate,
                "updatedBy" to uid,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            val snap = docRef.get().await()
            if (snap.exists()) docRef.update(payload).await() else docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun fetchOwnerAnalytics(): Result<OwnerAnalyticsSummary> {
        val firestore = db ?: return unavailableFailure()
        return try {
            requireUserId()
            val usersSnap = firestore.collection("app_users").get().await()
            val viewersSnap = firestore.collection("ad_banners").document(ACTIVE_BANNER_ID).collection("viewers").get().await()
            val ticketsSnap = firestore.collection("support_tickets").get().await()

            val nowMs = System.currentTimeMillis()
            val today = utcDayKey()
            val month = utcMonthKey()
            var online = 0
            var dau = 0
            var mau = 0
            val familyCounts = mutableMapOf<String, Int>()

            for (doc in usersSnap.documents) {
                val lastSeen = doc.getTimestamp("lastSeenAt")?.toDate()?.time ?: 0L
                if (nowMs - lastSeen <= ONLINE_WINDOW_MS) online++
                if (doc.getString("lastDayKey") == today) dau++
                if (doc.getString("lastMonthKey") == month) mau++
                val fam = doc.getString("routerFamily") ?: "GENERIC"
                familyCounts[fam] = (familyCounts[fam] ?: 0) + 1
            }

            var impressions = 0L
            var clicks = 0L
            for (doc in viewersSnap.documents) {
                impressions += (doc.data?.get("viewCount") as? Number)?.toLong() ?: 0L
                clicks += (doc.data?.get("clickCount") as? Number)?.toLong() ?: 0L
            }

            val openTickets = ticketsSnap.documents.count {
                it.getString("status") != TicketStatus.RESOLVED.wireValue
            }

            Result.success(
                OwnerAnalyticsSummary(
                    totalUsers = usersSnap.size(),
                    onlineNow = online,
                    dauToday = dau,
                    mauThisMonth = mau,
                    uniqueBannerViewers = viewersSnap.size(),
                    totalBannerImpressions = impressions,
                    totalBannerClicks = clicks,
                    routerFamilyCounts = familyCounts,
                    openTicketsCount = openTickets
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, "owner_analytics")
            Result.failure(e)
        }
    }

    // === 5. INTERNAL TWO-WAY SUPPORT CHAT & TICKETS (OWNER EMAIL NEVER EXPOSED) ===

    fun observeMyTickets(): Flow<List<SupportTicket>> = flow {
        val firestore = db ?: return@flow emit(emptyList())
        val uid = requireUserId()
        emitAll(
            firestore.collection("support_tickets")
                .whereEqualTo("userId", uid)
                .snapshots()
                .map { snap ->
                    snap.toObjects(SupportTicket::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.updatedAt?.toDate()?.time ?: 0L }
                }
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsErr == null && error is CancellationException) throw error
                    if (fsErr != null && auth?.currentUser?.uid == uid) {
                        handleFirestoreError(fsErr, OperationType.LIST, "support_tickets")
                    }
                    throw error
                }
        )
    }

    fun observeAllTicketsForAdmin(): Flow<List<SupportTicket>> = flow {
        val firestore = db ?: return@flow emit(emptyList())
        requireUserId()
        emitAll(
            firestore.collection("support_tickets")
                .snapshots()
                .map { snap ->
                    snap.toObjects(SupportTicket::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.updatedAt?.toDate()?.time ?: 0L }
                }
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsErr == null && error is CancellationException) throw error
                    if (fsErr != null) {
                        handleFirestoreError(fsErr, OperationType.LIST, "support_tickets")
                    }
                    throw error
                }
        )
    }

    fun observeTicketMessages(ticketId: String, ticketOwnerId: String): Flow<List<SupportMessage>> = flow {
        val firestore = db ?: return@flow emit(emptyList())
        val uid = requireUserId()
        val isAdmin = isCurrentUserAdminSync()
        val baseQuery: Query = firestore.collection("support_tickets").document(ticketId).collection("messages")
        val scopedQuery = if (isAdmin) baseQuery else baseQuery.whereEqualTo("ticketOwnerId", uid)
        emitAll(
            scopedQuery
                .snapshots()
                .map { snap ->
                    snap.toObjects(SupportMessage::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedBy { it.createdAt?.toDate()?.time ?: Long.MAX_VALUE }
                }
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsErr == null && error is CancellationException) throw error
                    if (fsErr != null) {
                        handleFirestoreError(fsErr, OperationType.LIST, "support_tickets/$ticketId/messages")
                    }
                    throw error
                }
        )
    }

    suspend fun createSupportTicket(
        category: SupportCategory,
        message: String,
        routerFamily: String,
        routerModel: String?,
        appVersion: String,
        screenshotBase64: String?,
        diagnosticSummary: String?
    ): Result<String> {
        val firestore = db ?: return unavailableFailure()
        var path = "support_tickets"
        return try {
            val uid = requireUserId()
            val cleanMsg = message.trim()
            require(cleanMsg.length in 4..2000) { "اكتب تفاصيل المشكلة أو الاقتراح (4 أحرف على الأقل)." }
            val validFamily = routerFamily.takeIf {
                it in setOf("HUAWEI", "ZTE", "TPLINK", "NOKIA", "DLINK", "TENDA_ZYXEL", "GENERIC")
            } ?: "GENERIC"

            val docRef = firestore.collection("support_tickets").document()
            path = docRef.path
            val payload = mapOf(
                "userId" to uid,
                "category" to category.wireValue,
                "message" to cleanMsg,
                "routerFamily" to validFamily,
                "routerModel" to routerModel?.take(80)?.ifBlank { null },
                "appVersion" to appVersion.take(24),
                "screenshotBase64" to screenshotBase64?.takeIf { it.isNotBlank() && it.length <= 450_000 },
                "diagnosticSummary" to diagnosticSummary?.take(2400)?.ifBlank { null },
                "status" to TicketStatus.NEW.wireValue,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun sendChatMessage(
        ticketId: String,
        ticketOwnerId: String,
        text: String,
        senderRole: String, // "USER" or "ADMIN"
        screenshotBase64: String? = null
    ): Result<Unit> {
        val firestore = db ?: return unavailableFailure()
        val path = "support_tickets/$ticketId/messages"
        return try {
            val uid = requireUserId()
            val cleanText = text.trim()
            require(cleanText.isNotEmpty() && cleanText.length <= 1500) { "اكتب رسالة صالحة." }
            val role = if (senderRole == "ADMIN") "ADMIN" else "USER"
            val msgRef = firestore.collection("support_tickets").document(ticketId).collection("messages").document()
            val payload = mapOf(
                "ticketId" to ticketId,
                "ticketOwnerId" to ticketOwnerId,
                "senderId" to uid,
                "senderRole" to role,
                "text" to cleanText,
                "screenshotBase64" to screenshotBase64?.takeIf { it.isNotBlank() && it.length <= 450_000 },
                "createdAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            msgRef.set(payload).await()
            firestore.collection("support_tickets").document(ticketId).update(
                mapOf("updatedAt" to FieldValue.serverTimestamp())
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateTicketStatus(
        ticketId: String,
        status: TicketStatus,
        adminNote: String? = null
    ): Result<Unit> {
        val firestore = db ?: return unavailableFailure()
        val path = "support_tickets/$ticketId"
        return try {
            requireUserId()
            val updates = mutableMapOf<String, Any>(
                "status" to status.wireValue,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (adminNote != null) {
                updates["adminNote"] = adminNote.trim().take(500)
            }
            firestore.collection("support_tickets").document(ticketId).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteTicket(ticketId: String): Result<Unit> {
        val firestore = db ?: return unavailableFailure()
        val path = "support_tickets/$ticketId"
        return try {
            requireUserId()
            firestore.collection("support_tickets").document(ticketId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }
}
