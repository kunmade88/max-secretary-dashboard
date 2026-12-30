package com.kunmade.maxsecretary

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * One-time worker scheduled for the next due-alarm trigger (D-1 19:00 or D-day morning).
 * Syncs fresh data, evaluates the due alarms and schedules the following trigger.
 */
class DueWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        try {
            SyncEngine.sync(applicationContext)
        } catch (e: Exception) {
            // even if the fetch fails, the cached data can still fire due reminders
        }
        try {
            DueAlarms.evaluateAndNotify(applicationContext)
        } catch (e: Exception) {
            // ignore
        }
        try {
            SyncScheduler.scheduleDueAlarmCheck(applicationContext)
        } catch (e: Exception) {
            // ignore
        }
        return Result.success()
    }
}
