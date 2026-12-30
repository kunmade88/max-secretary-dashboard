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
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

object SyncScheduler {
    private const val PERIODIC_NAME = "secretary-periodic-sync"
    private const val ALARM_NAME = "secretary-alarm-check"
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

    /** Immediate one-time refresh (widget ↻ button, app button). */
    fun triggerSyncNow(ctx: Context) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .addTag(TAG)
            .build()
        WorkManager.getInstance(ctx).enqueue(request)
    }

    fun millisUntilNextAlarm(hour: Int, minute: Int): Long {
        val now = ZonedDateTime.now(Summary.KST)
        var target = now.toLocalDate().atTime(hour, minute).atZone(Summary.KST)
        if (!target.isAfter(now)) target = target.plusDays(1)
        return Duration.between(now, target).toMillis().coerceAtLeast(1000L)
    }
}
