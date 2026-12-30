package com.kunmade.maxsecretary

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.time.ZonedDateTime

object WidgetRenderer {
    const val ACTION_REFRESH = "com.kunmade.maxsecretary.action.REFRESH"

    /** v1.4: at most 2 large priority rows; the rest fold into "+N건 더 보기". */
    private const val MAX_PRIORITY_ROWS = 2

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
                bindPriorities(ctx, views, result)
                bindToday(views, result.todayLine)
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
            bindPlaceholder(ctx, views, Summary.Tone.OK, "↻ 눌러서 새로고침해 주세요", "대기")
            bindToday(views, "🗓 오늘 일정을 불러오면 여기에 보여요")
            bindParcel(views, "")
        } else {
            try {
                val result = Summary.fromJson(JSONObject(cached), now, Prefs.syncedAt(ctx))
                weather = result.shortWeather
                footer = result.updatedLabel
                bindMascot(views, result)
                bindPriorities(ctx, views, result)
                bindToday(views, result.todayLine)
                bindParcel(views, result.parcelLine)
            } catch (e: Exception) {
                bindMood(views, Summary.Mood.URGENT)
                views.setTextViewText(R.id.tvBubble, "데이터를 읽지 못했어요. ↻ 다시 시도")
                bindPlaceholder(ctx, views, Summary.Tone.URGENT, "데이터를 읽지 못했어요 · ↻ 다시 시도", "긴급")
                bindToday(views, "")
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

    /** Top 2 priorities with their 3-tone colors + "+N건 더 보기" when more are folded. */
    private fun bindPriorities(ctx: Context, views: RemoteViews, result: Summary.Result) {
        val top = result.topPriorities.take(MAX_PRIORITY_ROWS)
        if (top.isEmpty()) {
            bindRow(ctx, views, 1, Summary.Tone.OK, false, "지금 급한 건 없어요", "정상")
            views.setViewVisibility(R.id.rowPriority2, View.GONE)
        } else {
            bindRow(ctx, views, 1, top[0].tone, top[0].high, top[0].text, top[0].badge)
            if (top.size > 1) {
                views.setViewVisibility(R.id.rowPriority2, View.VISIBLE)
                bindRow(ctx, views, 2, top[1].tone, top[1].high, top[1].text, top[1].badge)
            } else {
                views.setViewVisibility(R.id.rowPriority2, View.GONE)
            }
        }
        if (result.extraPriorityCount > 0) {
            views.setViewVisibility(R.id.tvMore, View.VISIBLE)
            views.setTextViewText(R.id.tvMore, "+${result.extraPriorityCount}건 더 보기")
        } else {
            views.setViewVisibility(R.id.tvMore, View.GONE)
        }
    }

    private fun bindPlaceholder(ctx: Context, views: RemoteViews, tone: Summary.Tone, text: String, badge: String) {
        bindRow(ctx, views, 1, tone, tone == Summary.Tone.URGENT, text, badge)
        views.setViewVisibility(R.id.rowPriority2, View.GONE)
        views.setViewVisibility(R.id.tvMore, View.GONE)
    }

    private fun bindRow(
        ctx: Context,
        views: RemoteViews,
        index: Int,
        tone: Summary.Tone,
        high: Boolean,
        text: String,
        badge: String
    ) {
        val rowId = if (index == 1) R.id.rowPriority1 else R.id.rowPriority2
        val textId = if (index == 1) R.id.tvPriority1 else R.id.tvPriority2
        val badgeId = if (index == 1) R.id.tvBadge1 else R.id.tvBadge2

        val rowBg = when (tone) {
            Summary.Tone.URGENT -> R.drawable.priority_row_urgent
            Summary.Tone.WARN -> R.drawable.priority_row_warn
            Summary.Tone.OK -> R.drawable.priority_row_ok
        }
        views.setInt(rowId, "setBackgroundResource", rowBg)

        val badgeBg: Int
        val badgeColor: Int
        when {
            tone == Summary.Tone.URGENT && high -> {
                badgeBg = R.drawable.badge_solid_urgent
                badgeColor = R.color.st_on_urgent
            }
            tone == Summary.Tone.URGENT -> {
                badgeBg = R.drawable.badge_soft_urgent
                badgeColor = R.color.st_urgent_text
            }
            tone == Summary.Tone.WARN -> {
                badgeBg = R.drawable.badge_warn
                badgeColor = R.color.st_warn_text
            }
            else -> {
                badgeBg = R.drawable.badge_ok
                badgeColor = R.color.st_ok_text
            }
        }
        views.setInt(badgeId, "setBackgroundResource", badgeBg)
        views.setTextColor(badgeId, ContextCompat.getColor(ctx, badgeColor))
        views.setTextViewText(badgeId, badge)
        views.setTextViewText(textId, text)
    }

    private fun bindToday(views: RemoteViews, line: String) {
        if (line.isBlank()) {
            views.setViewVisibility(R.id.tvToday, View.GONE)
        } else {
            views.setViewVisibility(R.id.tvToday, View.VISIBLE)
            views.setTextViewText(R.id.tvToday, line)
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
