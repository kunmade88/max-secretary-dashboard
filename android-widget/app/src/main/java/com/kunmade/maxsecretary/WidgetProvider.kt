package com.kunmade.maxsecretary

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent

class WidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        WidgetRenderer.updateAll(context)
        SyncScheduler.ensurePeriodic(context)
        SyncScheduler.scheduleDueAlarmCheck(context)
        // launcher re-added / refreshed the widget: pull fresh data right away
        SyncScheduler.triggerSyncNow(context)
    }

    override fun onEnabled(context: Context) {
        SyncScheduler.ensurePeriodic(context)
        SyncScheduler.scheduleAlarmCheck(context)
        SyncScheduler.scheduleDueAlarmCheck(context)
        SyncScheduler.triggerSyncNow(context)
    }

    override fun onDisabled(context: Context) {
        // keep periodic sync running while the app is installed (alarms still work)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            WidgetRenderer.ACTION_REFRESH -> {
                WidgetRenderer.showSyncing(context)
                SyncScheduler.ensurePeriodic(context)
                SyncScheduler.triggerSyncNow(context)
            }
            // v1.5: right after an overwrite update (APK install) drop the old cache view and
            // sync immediately so the previous data's briefing rows never linger on the home screen.
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                SyncScheduler.ensurePeriodic(context)
                SyncScheduler.scheduleAlarmCheck(context)
                SyncScheduler.scheduleDueAlarmCheck(context)
                SyncScheduler.triggerSyncNow(context)
            }
        }
    }
}
