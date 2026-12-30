package com.kunmade.maxsecretary

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.RemoteViews
import org.json.JSONObject
import java.time.ZonedDateTime

object WidgetRenderer {
    const val ACTION_REFRESH = "com.kunmade.maxsecretary.action.REFRESH"

    fun updateAll(ctx: Context) {
        val mgr = AppWidgetManager.getInstance(ctx)
        val ids = mgr.getAppWidgetIds(ComponentName(ctx, WidgetProvider::class.java))
        if (ids == null || ids.isEmpty()) return
        val views = buildViews(ctx)
        for (id in ids) {
            mgr.updateAppWidget(id, views)
        }
    }

    /** Quick visual feedback when the ↻ button was tapped. */
    fun showSyncing(ctx: Context) {
        try {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, WidgetProvider::class.java))
            if (ids == null || ids.isEmpty()) return
            val views = RemoteViews(ctx.packageName, R.layout.widget_small)
            bindClicks(ctx, views)
            val cached = Prefs.cachedJson(ctx)
            if (cached != null) {
                val result = Summary.fromJson(JSONObject(cached), ZonedDateTime.now(Summary.KST), Prefs.syncedAt(ctx))
                views.setTextViewText(R.id.tvSchedule, result.scheduleLines.joinToString("\n"))
                views.setTextViewText(R.id.tvRealEstate, result.realEstateLine)
                views.setTextViewText(R.id.tvParcel, result.parcelLine)
                views.setTextViewText(R.id.tvFooter, result.updatedLabel)
            }
            views.setTextViewText(R.id.tvWeather, "↻ 동기화 중…")
            for (id in ids) {
                mgr.updateAppWidget(id, views)
            }
        } catch (e: Exception) {
            // ignore
        }
    }

    private fun buildViews(ctx: Context): RemoteViews {
        val views = RemoteViews(ctx.packageName, R.layout.widget_small)
        var weather = "탭하여 불러오기"
        var schedule = "아직 데이터가 없어요.\n↻ 를 눌러 새로고침"
        var realEstate = ""
        var parcel = ""
        var footer = "최종 갱신 —"
        val cached = Prefs.cachedJson(ctx)
        if (cached != null) {
            try {
                val result = Summary.fromJson(JSONObject(cached), ZonedDateTime.now(Summary.KST), Prefs.syncedAt(ctx))
                weather = result.weatherLine
                schedule = result.scheduleLines.joinToString("\n")
                realEstate = result.realEstateLine
                parcel = result.parcelLine
                footer = result.updatedLabel
            } catch (e: Exception) {
                schedule = "데이터를 읽지 못했어요. ↻ 다시 시도"
            }
        }
        views.setTextViewText(R.id.tvWeather, weather)
        views.setTextViewText(R.id.tvSchedule, schedule)
        views.setTextViewText(R.id.tvRealEstate, realEstate)
        views.setTextViewText(R.id.tvParcel, parcel)
        views.setTextViewText(R.id.tvFooter, footer)
        bindClicks(ctx, views)
        return views
    }

    private fun bindClicks(ctx: Context, views: RemoteViews) {
        val openIntent = Intent(Intent.ACTION_VIEW, Uri.parse(DashboardRepository.WEB_URL)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openPi = PendingIntent.getActivity(
            ctx,
            1,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.widget_root, openPi)
        views.setOnClickPendingIntent(R.id.tvTitle, openPi)

        val refreshIntent = Intent(ctx, WidgetProvider::class.java).setAction(ACTION_REFRESH)
        val refreshPi = PendingIntent.getBroadcast(
            ctx,
            2,
            refreshIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.ivRefresh, refreshPi)
    }
}
