package com.kunmade.maxsecretary

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import org.json.JSONObject
import java.time.ZonedDateTime

object WidgetRenderer {
    const val ACTION_REFRESH = "com.kunmade.maxsecretary.action.REFRESH"
    private const val MAX_WIDGET_LINES = 3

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
            val now = ZonedDateTime.now(Summary.KST)
            bindYear(views, now)
            val cached = Prefs.cachedJson(ctx)
            if (cached != null) {
                val result = Summary.fromJson(JSONObject(cached), now, Prefs.syncedAt(ctx))
                bindMascot(views, result)
                bindSchedule(views, result.dueLines)
                bindParcel(views, result.parcelLine)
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
        val now = ZonedDateTime.now(Summary.KST)
        bindYear(views, now)

        var weather = "탭하여 불러오기"
        var footer = "최종 갱신 —"
        val cached = Prefs.cachedJson(ctx)
        if (cached == null) {
            bindMood(views, Summary.Mood.DAY)
            views.setTextViewText(R.id.tvBubble, "안녕하세요! ↻ 눌러서 새로고침 해 주세요")
            bindSchedule(views, emptyList())
            bindParcel(views, "")
        } else {
            try {
                val result = Summary.fromJson(JSONObject(cached), now, Prefs.syncedAt(ctx))
                weather = result.shortWeather
                footer = result.updatedLabel
                bindMascot(views, result)
                bindSchedule(views, result.dueLines)
                bindParcel(views, result.parcelLine)
            } catch (e: Exception) {
                bindMood(views, Summary.Mood.URGENT)
                views.setTextViewText(R.id.tvBubble, "데이터를 읽지 못했어요. ↻ 다시 시도")
                bindSchedule(views, emptyList())
                bindParcel(views, "")
            }
        }
        views.setTextViewText(R.id.tvWeather, weather)
        views.setTextViewText(R.id.tvFooter, footer)
        bindClicks(ctx, views)
        return views
    }

    private fun bindMascot(views: RemoteViews, result: Summary.Result) {
        bindMood(views, result.mood)
        views.setTextViewText(R.id.tvBubble, result.bubbleText)
    }

    private fun bindMood(views: RemoteViews, mood: Summary.Mood) {
        val res = when (mood) {
            Summary.Mood.DAY -> R.drawable.max_char_day
            Summary.Mood.EVENING -> R.drawable.max_char_evening
            Summary.Mood.NIGHT -> R.drawable.max_char_night
            Summary.Mood.URGENT -> R.drawable.max_char_urgent
        }
        views.setImageViewResource(R.id.ivChar, res)
    }

    private fun bindSchedule(views: RemoteViews, lines: List<String>) {
        if (lines.isEmpty()) {
            views.setViewVisibility(R.id.tvSchedule, View.GONE)
        } else {
            views.setViewVisibility(R.id.tvSchedule, View.VISIBLE)
            views.setTextViewText(R.id.tvSchedule, lines.take(MAX_WIDGET_LINES).joinToString("\n"))
        }
    }

    /** Dedicated slot for active parcels: always visible when there is one, GONE when none. */
    private fun bindParcel(views: RemoteViews, line: String) {
        if (line.isBlank()) {
            views.setViewVisibility(R.id.tvParcel, View.GONE)
        } else {
            views.setViewVisibility(R.id.tvParcel, View.VISIBLE)
            views.setTextViewText(R.id.tvParcel, line)
        }
    }

    private fun bindYear(views: RemoteViews, now: ZonedDateTime) {
        val (permille, pct) = Summary.yearProgress(now)
        views.setProgressBar(R.id.pbYear, 1000, permille, false)
        views.setTextViewText(R.id.tvYear, String.format(java.util.Locale.US, "%d년 %.1f%%", now.year, pct))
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
        views.setOnClickPendingIntent(R.id.tvBubble, openPi)
        views.setOnClickPendingIntent(R.id.tvParcel, openPi)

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
