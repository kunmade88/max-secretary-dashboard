package com.kunmade.maxsecretary

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import org.json.JSONObject
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

object SyncScheduler {
    private const val PERIODIC_NAME = "secretary-periodic-sync"
    private const val ALARM_NAME = "secretary-alarm-check"
    private const val DUE_NAME = "secretary-due-alarm"
    private const val NOW_NAME = "secretary-now-sync"
    private const val YEAR_NAME = "secretary-year-rollover"
    private const val TAG = "secretary"

    /** Hourly background sync while a network is available. */
    fun ensurePeriodic(ctx: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.MINUTES)
            .addTag(TAG)
            .build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
            PERIODIC_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
        scheduleYearRollover(ctx, replace = false)
    }

    /**
     * One-time sync just after KST midnight on Jan 1 so the widget's Year Progress label
     * flips to the new year right away even if the hourly sync is delayed by Doze.
     */
    fun scheduleYearRollover(ctx: Context, replace: Boolean = true) {
        val now = ZonedDateTime.now(Summary.KST)
        var target = now.toLocalDate().withDayOfYear(1).plusYears(1)
            .atStartOfDay(Summary.KST).plusSeconds(5)
        if (!target.isAfter(now)) target = target.plusYears(1)
        val delay = Duration.between(now, target).toMillis().coerceAtLeast(1000L)
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .addTag(TAG)
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(
            YEAR_NAME,
            if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            request
        )
    }

    /**
     * Schedules one one-time sync at the next alarm time.
     * With append=true (called from the alarm worker itself) the next day's check is chained
     * after the current work instead of replacing it.
     */
    fun scheduleAlarmCheck(ctx: Context, append: Boolean = false) {
        val wm = WorkManager.getInstance(ctx)
        if (!Prefs.alarmEnabled(ctx)) {
            wm.cancelUniqueWork(ALARM_NAME)
            return
        }
        val delay = millisUntilNextAlarm(Prefs.alarmHour(ctx), Prefs.alarmMinute(ctx))
        val data = Data.Builder().putBoolean(SyncWorker.KEY_ALARM_CHECK, true).build()
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setInputData(data)
            .addTag(TAG)
            .build()
        val policy = if (append) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE
        wm.enqueueUniqueWork(ALARM_NAME, policy, request)
    }

    /**
     * Schedules one one-time due-alarm worker at the next D-1 19:00 / D-day morning
     * trigger computed from the cached data.json. Cancels it when the toggle is OFF or
     * nothing is due. Called from app launch, every sync, toggle changes and the worker.
     */
    fun scheduleDueAlarmCheck(ctx: Context) {
        val wm = WorkManager.getInstance(ctx)
        if (!Prefs.dueAlarmEnabled(ctx)) {
            wm.cancelUniqueWork(DUE_NAME)
            return
        }
        val cached = Prefs.cachedJson(ctx) ?: run {
            wm.cancelUniqueWork(DUE_NAME)
            return
        }
        val now = ZonedDateTime.now(Summary.KST)
        val reminders = try {
            Summary.dueReminders(JSONObject(cached), now.toLocalDate(), Prefs.dismissedBriefKeys(ctx))
        } catch (e: Exception) {
            emptyList()
        }
        val next = DueAlarmLogic.nextTrigger(
            reminders, now, Prefs.alarmHour(ctx), Prefs.alarmMinute(ctx), Prefs.sentDueKeys(ctx)
        )
        if (next == null) {
            wm.cancelUniqueWork(DUE_NAME)
            return
        }
        val delay = Duration.between(now, next.at).toMillis().coerceAtLeast(1000L)
        val request = OneTimeWorkRequestBuilder<DueWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .addTag(TAG)
            .build()
        wm.enqueueUniqueWork(DUE_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    /**
     * Immediate one-time refresh (widget ↻ button, app open, MY_PACKAGE_REPLACED).
     * Unique + KEEP so a burst of triggers collapses into a single sync and never
     * cancels a sync that is already running.
     */
    fun triggerSyncNow(ctx: Context) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .addTag(TAG)
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(NOW_NAME, ExistingWorkPolicy.KEEP, request)
    }

    fun millisUntilNextAlarm(hour: Int, minute: Int): Long {
        val now = ZonedDateTime.now(Summary.KST)
        var target = now.toLocalDate().atTime(hour, minute).atZone(Summary.KST)
        if (!target.isAfter(now)) target = target.plusDays(1)
        return Duration.between(now, target).toMillis().coerceAtLeast(1000L)
    }
}
