package com.kunmade.maxsecretary

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private const val FILE = "secretary_prefs"
    private const val KEY_JSON = "cached_json"
    private const val KEY_SYNCED_AT = "synced_at"
    private const val KEY_SYNC_ERROR = "sync_error"
    private const val KEY_ALARM_ENABLED = "alarm_enabled"
    private const val KEY_ALARM_HOUR = "alarm_hour"
    private const val KEY_ALARM_MINUTE = "alarm_minute"
    private const val KEY_LAST_NOTIFIED = "last_notified_date"
    private const val KEY_DUE_ALARM_ENABLED = "due_alarm_enabled"
    private const val KEY_DUE_SENT_KEYS = "due_sent_keys"
    private const val KEY_DISMISSED_BRIEF_KEYS = "dismissed_brief_keys"

    private fun sp(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun cachedJson(ctx: Context): String? = sp(ctx).getString(KEY_JSON, null)

    fun saveJson(ctx: Context, json: String) {
        sp(ctx).edit()
            .putString(KEY_JSON, json)
            .putLong(KEY_SYNCED_AT, System.currentTimeMillis())
            .putString(KEY_SYNC_ERROR, "")
            .apply()
    }

    fun syncedAt(ctx: Context): Long = sp(ctx).getLong(KEY_SYNCED_AT, 0L)

    fun setSyncError(ctx: Context, message: String) {
        sp(ctx).edit().putString(KEY_SYNC_ERROR, message).apply()
    }

    fun syncError(ctx: Context): String = sp(ctx).getString(KEY_SYNC_ERROR, "") ?: ""

    fun alarmEnabled(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_ALARM_ENABLED, true)

    fun setAlarmEnabled(ctx: Context, enabled: Boolean) {
        sp(ctx).edit().putBoolean(KEY_ALARM_ENABLED, enabled).apply()
    }

    fun alarmHour(ctx: Context): Int = sp(ctx).getInt(KEY_ALARM_HOUR, 8)

    fun alarmMinute(ctx: Context): Int = sp(ctx).getInt(KEY_ALARM_MINUTE, 30)

    fun setAlarmTime(ctx: Context, hour: Int, minute: Int) {
        sp(ctx).edit().putInt(KEY_ALARM_HOUR, hour).putInt(KEY_ALARM_MINUTE, minute).apply()
    }

    fun lastNotifiedDate(ctx: Context): String = sp(ctx).getString(KEY_LAST_NOTIFIED, "") ?: ""

    fun setLastNotifiedDate(ctx: Context, date: String) {
        sp(ctx).edit().putString(KEY_LAST_NOTIFIED, date).apply()
    }

    // ---- v1.3 due-date alarms (D-1 evening + D-day morning) ----

    fun dueAlarmEnabled(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_DUE_ALARM_ENABLED, true)

    fun setDueAlarmEnabled(ctx: Context, enabled: Boolean) {
        sp(ctx).edit().putBoolean(KEY_DUE_ALARM_ENABLED, enabled).apply()
    }

    /** Keys `itemId:phase:dueDate` of due notifications already sent. */
    fun sentDueKeys(ctx: Context): Set<String> =
        sp(ctx).getStringSet(KEY_DUE_SENT_KEYS, emptySet())?.toSet() ?: emptySet()

    fun setSentDueKeys(ctx: Context, keys: Set<String>) {
        sp(ctx).edit().putStringSet(KEY_DUE_SENT_KEYS, keys).apply()
    }

    // ---- v1.5 ☀️ 오늘 브리핑 row dismissals (same stable keys as the web dashboard) ----

    /** Stable brief keys the user excluded with the × button: urgent:… · due:… · cal:… · parcel:…. */
    fun dismissedBriefKeys(ctx: Context): Set<String> =
        sp(ctx).getStringSet(KEY_DISMISSED_BRIEF_KEYS, emptySet())?.toSet() ?: emptySet()

    fun setDismissedBriefKeys(ctx: Context, keys: Set<String>) {
        sp(ctx).edit().putStringSet(KEY_DISMISSED_BRIEF_KEYS, keys).apply()
    }

    fun addDismissedBriefKey(ctx: Context, key: String) {
        if (key.isBlank()) return
        setDismissedBriefKeys(ctx, dismissedBriefKeys(ctx) + key)
    }

    fun removeDismissedBriefKey(ctx: Context, key: String) {
        if (key.isBlank()) return
        setDismissedBriefKeys(ctx, dismissedBriefKeys(ctx) - key)
    }

    fun clearDismissedBriefKeys(ctx: Context) {
        sp(ctx).edit().remove(KEY_DISMISSED_BRIEF_KEYS).apply()
    }
}
