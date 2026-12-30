package com.kunmade.maxsecretary

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.ZonedDateTime

object SyncEngine {
    /**
     * Fetch data.json (fallback: inline DATA in index.html), store it locally,
     * prune stale brief-dismiss keys, redraw widgets, evaluate the daily local alarm
     * and the due-date alarms, then reschedule the next due-alarm trigger.
     */
    suspend fun sync(ctx: Context): Boolean = withContext(Dispatchers.IO) {
        val json = DashboardRepository.fetch()
        if (json != null) {
            Prefs.saveJson(ctx, json.toString())
            try {
                // Drop dismissed brief keys whose item no longer exists in the data
                // (same cleanup the web dashboard does for localStorage keys).
                val dismissed = Prefs.dismissedBriefKeys(ctx)
                if (dismissed.isNotEmpty()) {
                    val result = Summary.fromJson(
                        JSONObject(json.toString()),
                        ZonedDateTime.now(Summary.KST),
                        Prefs.syncedAt(ctx),
                        dismissed = dismissed
                    )
                    val kept = dismissed.intersect(result.liveBriefKeys)
                    if (kept.size != dismissed.size) Prefs.setDismissedBriefKeys(ctx, kept)
                }
            } catch (e: Exception) {
                // pruning is best effort; never fail the sync over it
            }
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
