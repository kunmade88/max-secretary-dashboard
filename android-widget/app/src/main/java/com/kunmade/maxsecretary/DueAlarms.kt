package com.kunmade.maxsecretary

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.json.JSONObject
import java.time.ZonedDateTime

/**
 * Fires the due-date local alarms: D-1 evening (19:00 KST) and D-day morning
 * (configured morning alarm time) once each, deduplicated via SharedPreferences keys.
 */
object DueAlarms {
    const val CHANNEL_ID = "secretary_due"
    private const val BASE_NOTIF_ID = 2840

    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "맥스 비서실 기한 알림",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "기한(due)이 있는 입금·프로젝트·마감을 전날 저녁과 당일 아침에 한 번씩 알려요."
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    /** Posts every due notification whose window is open now. Returns how many were sent. */
    fun evaluateAndNotify(ctx: Context, now: ZonedDateTime = ZonedDateTime.now(Summary.KST)): Int {
        if (!Prefs.dueAlarmEnabled(ctx)) return 0
        val cached = Prefs.cachedJson(ctx) ?: return 0
        val reminders: List<Summary.DueReminder> = try {
            Summary.dueReminders(JSONObject(cached), now.toLocalDate(), Prefs.dismissedBriefKeys(ctx))
        } catch (e: Exception) {
            emptyList()
        }
        val sent = Prefs.sentDueKeys(ctx)
        val pending = DueAlarmLogic.dueNow(
            reminders, now, Prefs.alarmHour(ctx), Prefs.alarmMinute(ctx), sent
        )
        if (pending.isEmpty()) {
            // keep the sent-key set tidy even when there is nothing to send
            val pruned = DueAlarmLogic.prune(sent, now.toLocalDate())
            if (pruned.size != sent.size) Prefs.setSentDueKeys(ctx, pruned)
            return 0
        }
        if (!NotificationHelper.hasPermission(ctx)) return 0
        ensureChannel(ctx)
        val newly = ArrayList<String>()
        for (t in pending) {
            try {
                post(ctx, t)
                newly.add(t.key)
            } catch (e: Exception) {
                // ignore a single notification failure; it can be retried next sync
            }
        }
        if (newly.isNotEmpty()) {
            Prefs.setSentDueKeys(ctx, DueAlarmLogic.prune(sent + newly, now.toLocalDate()))
        }
        return newly.size
    }

    /** Test notification for the app screen (does not mark any key as sent). */
    fun sendTest(ctx: Context): Boolean {
        if (!NotificationHelper.hasPermission(ctx)) return false
        ensureChannel(ctx)
        val title = "[테스트] 기한 맞춤 알람"
        val body = "기한이 있는 항목은 전날 19:00와 당일 아침 알람 시각에 한 번씩 알려드려요."
        postRaw(ctx, BASE_NOTIF_ID + 1, title, body)
        return true
    }

    private fun post(ctx: Context, t: DueAlarmLogic.Trigger) {
        postRaw(ctx, BASE_NOTIF_ID + (t.key.hashCode() and 0x7fffffff) % 100000, DueAlarmLogic.titleFor(t), DueAlarmLogic.bodyFor(t))
    }

    private fun postRaw(ctx: Context, id: Int, title: String, body: String) {
        val openIntent = Intent(Intent.ACTION_VIEW, Uri.parse(DashboardRepository.WEB_URL)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pi = PendingIntent.getActivity(
            ctx,
            101,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_notify)
            .setContentTitle(title)
            .setContentText(body.lineSequence().first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(id, notif)
        } catch (e: SecurityException) {
            // permission revoked between check and notify
        }
    }
}
