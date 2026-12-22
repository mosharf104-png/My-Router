package com.example.router

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.UUID

/**
 * Persistent hourly auto-block / auto-unblock schedule for a single LAN/Wi-Fi device.
 * Executed directly against the real Huawei DN8245V-56 MAC Filter rules (no mock state).
 */
data class DeviceSchedule(
    val id: String = UUID.randomUUID().toString(),
    val deviceName: String,
    val macAddress: String,
    val blockHour: Int,
    val blockMinute: Int = 0,
    val unblockHour: Int,
    val unblockMinute: Int = 0,
    val daysOfWeek: Set<Int> = ALL_DAYS,
    val enabled: Boolean = true,
    val lastAction: String? = null, // "BLOCK" or "UNBLOCK"
    val lastExecutedAt: String? = null,
    val lastStatusMessage: String? = null
) {
    companion object {
        val ALL_DAYS: Set<Int> = setOf(
            Calendar.SATURDAY,
            Calendar.SUNDAY,
            Calendar.MONDAY,
            Calendar.TUESDAY,
            Calendar.WEDNESDAY,
            Calendar.THURSDAY,
            Calendar.FRIDAY
        )

        val ORDERED_DAYS_AR: List<Pair<Int, String>> = listOf(
            Calendar.SATURDAY to "سبت",
            Calendar.SUNDAY to "أحد",
            Calendar.MONDAY to "إثنين",
            Calendar.TUESDAY to "ثلاثاء",
            Calendar.WEDNESDAY to "أربعاء",
            Calendar.THURSDAY to "خميس",
            Calendar.FRIDAY to "جمعة"
        )
    }
}

/**
 * Honest probe state for Huawei DN8245V-56 native parentalctrlstatus.asp page.
 */
data class ParentalControlProbeState(
    val checked: Boolean = false,
    val nativeSupported: Boolean = false,
    val sourcePath: String? = null,
    val statusNote: String = "تُنفَّذ الجداول الزمنية مباشرة عبر فلترة MAC الحقيقية داخل الراوتر."
)

/**
 * Pure schedule evaluation utilities supporting daytime and overnight windows (e.g. 23:00 -> 07:00).
 */
object DeviceScheduleEvaluator {

    fun formatTime(hour: Int, minute: Int = 0): String =
        String.format(Locale.US, "%02d:%02d", hour.coerceIn(0, 23), minute.coerceIn(0, 59))

    fun isOvernight(schedule: DeviceSchedule): Boolean {
        val start = schedule.blockHour * 60 + schedule.blockMinute
        val end = schedule.unblockHour * 60 + schedule.unblockMinute
        return start > end
    }

    /**
     * Returns true if [schedule] is enabled and [now] falls inside its block window.
     */
    fun shouldBeBlockedNow(schedule: DeviceSchedule, now: Calendar = Calendar.getInstance()): Boolean {
        if (!schedule.enabled || schedule.daysOfWeek.isEmpty()) return false
        val start = schedule.blockHour * 60 + schedule.blockMinute
        val end = schedule.unblockHour * 60 + schedule.unblockMinute
        if (start == end) return false

        val currentMin = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val today = now.get(Calendar.DAY_OF_WEEK)
        val yesterday = if (today == Calendar.SUNDAY) Calendar.SATURDAY else today - 1

        return if (start < end) {
            // Same-day window, e.g. 14:00 -> 17:00
            today in schedule.daysOfWeek && currentMin in start until end
        } else {
            // Overnight window, e.g. 23:00 -> 07:00
            (today in schedule.daysOfWeek && currentMin >= start) ||
                (yesterday in schedule.daysOfWeek && currentMin < end)
        }
    }

    fun daysSummaryAr(days: Set<Int>): String {
        if (days.size >= 7) return "يوميًا"
        if (days.isEmpty()) return "بدون أيام"
        return DeviceSchedule.ORDERED_DAYS_AR
            .filter { it.first in days }
            .joinToString("، ") { it.second }
    }

    fun windowDescriptionAr(schedule: DeviceSchedule): String {
        val from = formatTime(schedule.blockHour, schedule.blockMinute)
        val to = formatTime(schedule.unblockHour, schedule.unblockMinute)
        return if (isOvernight(schedule)) {
            "حظر $from ← فتح $to (ليلي)"
        } else {
            "حظر $from ← فتح $to"
        }
    }

    fun nextActionHintAr(schedule: DeviceSchedule, now: Calendar = Calendar.getInstance()): String {
        if (!schedule.enabled) return "الجدول متوقف مؤقتًا"
        val from = formatTime(schedule.blockHour, schedule.blockMinute)
        val to = formatTime(schedule.unblockHour, schedule.unblockMinute)
        return if (shouldBeBlockedNow(schedule, now)) {
            "الفتح التلقائي القادم: $to"
        } else {
            "الحظر التلقائي القادم: $from"
        }
    }
}

/**
 * Local durable JSON store for device schedules (contains NO passwords, tokens, or secrets).
 */
class DeviceScheduleStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadAll(): List<DeviceSchedule> {
        val raw = prefs.getString(KEY_SCHEDULES, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val mac = RouterSecurityHelper.normalizeMac(obj.optString("macAddress"))
                    if (!RouterSecurityHelper.isValidMacAddress(mac)) continue
                    val daysArr = obj.optJSONArray("daysOfWeek")
                    val days = if (daysArr != null && daysArr.length() > 0) {
                        (0 until daysArr.length()).map { daysArr.optInt(it) }.filter { it in 1..7 }.toSet()
                    } else {
                        DeviceSchedule.ALL_DAYS
                    }
                    add(
                        DeviceSchedule(
                            id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                            deviceName = obj.optString("deviceName").ifBlank { mac },
                            macAddress = mac,
                            blockHour = obj.optInt("blockHour", 23).coerceIn(0, 23),
                            blockMinute = obj.optInt("blockMinute", 0).coerceIn(0, 59),
                            unblockHour = obj.optInt("unblockHour", 7).coerceIn(0, 23),
                            unblockMinute = obj.optInt("unblockMinute", 0).coerceIn(0, 59),
                            daysOfWeek = days,
                            enabled = obj.optBoolean("enabled", true),
                            lastAction = obj.optString("lastAction").takeIf { it.isNotBlank() && it != "null" },
                            lastExecutedAt = obj.optString("lastExecutedAt").takeIf { it.isNotBlank() && it != "null" },
                            lastStatusMessage = obj.optString("lastStatusMessage").takeIf { it.isNotBlank() && it != "null" }
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveAll(list: List<DeviceSchedule>) {
        val arr = JSONArray()
        for (item in list) {
            val daysArr = JSONArray()
            item.daysOfWeek.sorted().forEach { daysArr.put(it) }
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("deviceName", item.deviceName)
                    .put("macAddress", RouterSecurityHelper.normalizeMac(item.macAddress))
                    .put("blockHour", item.blockHour)
                    .put("blockMinute", item.blockMinute)
                    .put("unblockHour", item.unblockHour)
                    .put("unblockMinute", item.unblockMinute)
                    .put("daysOfWeek", daysArr)
                    .put("enabled", item.enabled)
                    .put("lastAction", item.lastAction ?: JSONObject.NULL)
                    .put("lastExecutedAt", item.lastExecutedAt ?: JSONObject.NULL)
                    .put("lastStatusMessage", item.lastStatusMessage ?: JSONObject.NULL)
            )
        }
        prefs.edit().putString(KEY_SCHEDULES, arr.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "device_schedules_prefs"
        private const val KEY_SCHEDULES = "schedules_json"
    }
}
