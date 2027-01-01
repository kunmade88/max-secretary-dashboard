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
import java.util.Locale

object WidgetRenderer {
    const val ACTION_REFRESH = "com.kunmade.maxsecretary.action.REFRESH"

    /** v1.5: 4 slim rows — at most 2 priority rows (+N건 folded), today row, active parcel row. */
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
            bindYear(views, now.year.toString(), Summary.yearProgress(now))
            val cached = Prefs.cachedJson(ctx)
            if (cached != null) {
                try {
                    val result = Summary.fromJson(
                        JSONObject(cached), now, Prefs.syncedAt(ctx),
                        dismissed = Prefs.dismissedBriefKeys(ctx)
                    )
                    bindResult(ctx, views, result)
                } catch (e: Exception) {
                    bindEmpty(ctx, views)
                }
            } else {
                bindEmpty(ctx, views)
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
        bindYear(views, now.year.toString(), Summary.yearProgress(now))
        val cached = Prefs.cachedJson(ctx)
        if (cached == null) {
            bindEmpty(ctx, views)
        } else {
            try {
                val result = Summary.fromJson(
                    JSONObject(cached), now, Prefs.syncedAt(ctx),
                    dismissed = Prefs.dismissedBriefKeys(ctx)
                )
                bindResult(ctx, views, result)
            } catch (e: Exception) {
                bindError(ctx, views)
            }
        }
        bindClicks(ctx, views)
        return views
    }

    /** Render one data.json snapshot into the widget (dismissed rows already filtered out). */
    private fun bindResult(ctx: Context, views: RemoteViews, result: Summary.Result) {
        views.setTextViewText(R.id.tvWeather, result.shortWeather)
        bindPriorities(ctx, views, result)
        bindToday(ctx, views, result.todayRow)
        bindParcel(ctx, views, result.parcelRow)
        bindYear(views, result.yearShort, result.yearPermille to result.yearPercent)
        views.setTextViewText(R.id.tvFooter, result.updatedHm)
    }

    private fun bindEmpty(ctx: Context, views: RemoteViews) {
        bindPriorityRow(ctx, views, 1, Summary.Tone.OK, false, "↻ 눌러서 새로고침해 주세요", "대기")
        views.setViewVisibility(R.id.rowPriority2, View.GONE)
        views.setViewVisibility(R.id.tvMore, View.GONE)
        views.setViewVisibility(R.id.tvTodayBadge, View.GONE)
        views.setTextViewText(R.id.tvToday, "🗓 오늘 일정을 불러오면 여기에 보여요")
        views.setViewVisibility(R.id.rowParcel, View.GONE)
        views.setTextViewText(R.id.tvWeather, "탭하여 불러오기")
        views.setTextViewText(R.id.tvFooter, "—")
    }

    private fun bindError(ctx: Context, views: RemoteViews) {
        bindPriorityRow(ctx, views, 1, Summary.Tone.URGENT, true, "데이터를 읽지 못했어요 · ↻ 다시 시도", "긴급")
        views.setViewVisibility(R.id.rowPriority2, View.GONE)
        views.setViewVisibility(R.id.tvMore, View.GONE)
        views.setViewVisibility(R.id.tvTodayBadge, View.GONE)
        views.setTextViewText(R.id.tvToday, "🗓 오늘 일정을 불러오면 여기에 보여요")
        views.setViewVisibility(R.id.rowParcel, View.GONE)
        views.setTextViewText(R.id.tvWeather, "탭하여 불러오기")
        views.setTextViewText(R.id.tvFooter, "—")
    }

    /** Top 2 priorities (dismissed excluded) with their 3-tone row/pill colors + "+N건" folded count. */
    private fun bindPriorities(ctx: Context, views: RemoteViews, result: Summary.Result) {
        val top = result.topPriorities.take(MAX_PRIORITY_ROWS)
        if (top.isEmpty()) {
            bindPriorityRow(ctx, views, 1, Summary.Tone.OK, false, "지금 급한 건 없어요", "정상")
            views.setViewVisibility(R.id.rowPriority2, View.GONE)
        } else {
            bindPriorityRow(ctx, views, 1, top[0].tone, top[0].high, top[0].text, top[0].badge)
            if (top.size > 1) {
                views.setViewVisibility(R.id.rowPriority2, View.VISIBLE)
                bindPriorityRow(ctx, views, 2, top[1].tone, top[1].high, top[1].text, top[1].badge)
            } else {
                views.setViewVisibility(R.id.rowPriority2, View.GONE)
            }
        }
        if (result.extraPriorityCount > 0) {
            views.setViewVisibility(R.id.tvMore, View.VISIBLE)
            views.setTextViewText(R.id.tvMore, "+${result.extraPriorityCount}건")
        } else {
            views.setViewVisibility(R.id.tvMore, View.GONE)
        }
    }

    private fun bindPriorityRow(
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
            Summary.Tone.URGENT -> R.drawable.brief_row_urgent
            Summary.Tone.WARN -> R.drawable.brief_row_warn
            Summary.Tone.OK -> R.drawable.brief_row_ok
        }
        views.setInt(rowId, "setBackgroundResource", rowBg)

        val badgeBg: Int
        val badgeColor: Int
        when {
            tone == Summary.Tone.URGENT && high -> {
                badgeBg = R.drawable.badge_urgent_solid
                badgeColor = R.color.st_on_urgent
            }
            tone == Summary.Tone.URGENT -> {
                badgeBg = R.drawable.badge_urgent_soft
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

    /** Today schedule row: "🗓 경제공부" + green pill "22:00" (or next upcoming / none). */
    private fun bindToday(ctx: Context, views: RemoteViews, row: Summary.BriefItem) {
        views.setTextViewText(R.id.tvToday, row.lineText)
        val badgeId = R.id.tvTodayBadge
        if (row.badge.isBlank()) {
            views.setViewVisibility(badgeId, View.GONE)
        } else {
            views.setViewVisibility(badgeId, View.VISIBLE)
            views.setInt(badgeId, "setBackgroundResource", R.drawable.badge_ok)
            views.setTextColor(badgeId, ContextCompat.getColor(ctx, R.color.st_ok_text))
            views.setTextViewText(badgeId, row.badge)
        }
    }

    /** Active parcel slim row: visible only when an active (and not dismissed) parcel exists. */
    private fun bindParcel(ctx: Context, views: RemoteViews, row: Summary.BriefItem?) {
        if (row == null) {
            views.setViewVisibility(R.id.rowParcel, View.GONE)
            return
        }
        views.setViewVisibility(R.id.rowParcel, View.VISIBLE)
        views.setTextViewText(R.id.tvParcel, row.lineText)
        val badgeId = R.id.tvParcelBadge
        if (row.badge.isBlank()) {
            views.setViewVisibility(badgeId, View.GONE)
        } else {
            views.setViewVisibility(badgeId, View.VISIBLE)
            views.setInt(badgeId, "setBackgroundResource", R.drawable.badge_blue)
            views.setTextColor(badgeId, ContextCompat.getColor(ctx, R.color.pill_blue_text))
            views.setTextViewText(badgeId, row.badge)
        }
    }

    /** Slim footer: current KST year (e.g. 2027) · 6dp pill bar · 99.7% · updated HH:mm. */
    private fun bindYear(views: RemoteViews, yearLabel: String, progress: Pair<Int, Double>) {
        val (permille, pct) = progress
        views.setProgressBar(R.id.pbYear, 1000, permille, false)
        views.setTextViewText(R.id.tvYear, yearLabel)
        views.setTextViewText(R.id.tvYearPct, String.format(Locale.US, "%.1f%%", pct))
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
        views.setOnClickPendingIntent(R.id.tvWeather, openPi)
        views.setOnClickPendingIntent(R.id.rowToday, openPi)
        views.setOnClickPendingIntent(R.id.rowParcel, openPi)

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
