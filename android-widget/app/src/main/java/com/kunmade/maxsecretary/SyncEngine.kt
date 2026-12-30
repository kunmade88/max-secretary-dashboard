package com.kunmade.maxsecretary

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object SyncEngine {
    /**
     * Fetch data.json (fallback: inline DATA in index.html), store it locally,
     * redraw widgets, evaluate the daily local alarm and the due-date alarms,
     * then reschedule the next due-alarm trigger.
     */
    suspend fun sync(ctx: Context): Boolean = withContext(Dispatchers.IO) {
        val json = DashboardRepository.fetch()
        if (json != null) {
            Prefs.saveJson(ctx, json.toString())
            try {
                WidgetRenderer.updateAll(ctx)
            } catch (e: Exception) {
                // widget host may be unavailable
            }
            try {
                NotificationHelper.evaluateAndNotify(ctx)
            } catch (e: Exception) {
                // ignore notification errors
            }
            try {
                DueAlarms.evaluateAndNotify(ctx)
            } catch (e: Exception) {
                // ignore notification errors
            }
            try {
                SyncScheduler.scheduleDueAlarmCheck(ctx)
            } catch (e: Exception) {
                // scheduling failure should not fail the sync
            }
            true
        } else {
            Prefs.setSyncError(ctx, "fetch failed")
            try {
                WidgetRenderer.updateAll(ctx)
            } catch (e: Exception) {
                // ignore
            }
            false
        }
    }
}
