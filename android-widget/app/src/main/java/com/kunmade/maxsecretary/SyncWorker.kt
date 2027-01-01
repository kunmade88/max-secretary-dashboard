package com.kunmade.maxsecretary

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

class SyncWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val fromAlarm = inputData.getBoolean(KEY_ALARM_CHECK, false)
        SyncEngine.sync(applicationContext)
        try {
            SyncScheduler.scheduleYearRollover(applicationContext, replace = true)
        } catch (e: Exception) {
            // rollover scheduling failure should not fail the sync
        }
        try {
            if (fromAlarm) {
                SyncScheduler.scheduleAlarmCheck(applicationContext, append = true)
            } else {
                SyncScheduler.scheduleAlarmCheck(applicationContext, append = false)
            }
        } catch (e: Exception) {
            // scheduling failure should not fail the sync
        }
        return Result.success()
    }

    companion object {
        const val KEY_ALARM_CHECK = "alarm_check"
    }
}
