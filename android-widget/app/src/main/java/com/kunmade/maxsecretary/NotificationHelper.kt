package com.kunmade.maxsecretary

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.time.ZonedDateTime

object NotificationHelper {
    const val CHANNEL_ID = "secretary_digest"
    private const val NOTIF_ID = 830

    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "맥스 비서실 알람",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "오늘·내일 일정과 긴급 항목을 하루 한 번 알려요."
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    fun hasPermission(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 33) return true
        return ContextCompat.checkSelfPermission(
            ctx,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    /** Called after every sync: fires the daily digest once the alarm time has passed. */
    fun evaluateAndNotify(ctx: Context) {
        if (!Prefs.alarmEnabled(ctx)) return
        val now = ZonedDateTime.now(Summary.KST)
        val nowMinutes = now.hour * 60 + now.minute
        val targetMinutes = Prefs.alarmHour(ctx) * 60 + Prefs.alarmMinute(ctx)
        if (nowMinutes < targetMinutes) return
        val todayStr = now.toLocalDate().toString()
        if (Prefs.lastNotifiedDate(ctx) == todayStr) return
        val cached = Prefs.cachedJson(ctx) ?: return
        val digest: List<String> = try {
            // D-0/D-1 due lines are sent by the dedicated due alarm when it is ON
            Summary.fromJson(
                JSONObject(cached),
                now,
                suppressDueDigest = Prefs.dueAlarmEnabled(ctx),
                dismissed = Prefs.dismissedBriefKeys(ctx)
            ).digestLines
        } catch (e: Exception) {
            emptyList()
        }
        if (digest.isEmpty()) return
        if (!hasPermission(ctx)) return
        post(ctx, digest, test = false)
        Prefs.setLastNotifiedDate(ctx, todayStr)
    }

    fun sendTest(ctx: Context): Boolean {
        val jsonStr = Prefs.cachedJson(ctx) ?: return false
        if (!hasPermission(ctx)) return false
        val digest: List<String> = try {
            Summary.fromJson(JSONObject(jsonStr), dismissed = Prefs.dismissedBriefKeys(ctx)).digestLines
        } catch (e: Exception) {
            emptyList()
        }
        val lines = if (digest.isEmpty()) listOf("오늘은 챙길 일정·마감이 없어요 ✅") else digest
        post(ctx, lines, test = true)
        return true
    }

    private fun post(ctx: Context, lines: List<String>, test: Boolean) {
        if (!hasPermission(ctx)) return
        ensureChannel(ctx)
        val title = (if (test) "[테스트] " else "") + "맥스 비서실 · 챙길 것 ${lines.size}건"
        val big = lines.joinToString("\n")
        val openIntent = Intent(Intent.ACTION_VIEW, Uri.parse(DashboardRepository.WEB_URL)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pi = PendingIntent.getActivity(
            ctx,
            100,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_notify)
            .setContentTitle(title)
            .setContentText(lines.first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(big))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(if (test) NOTIF_ID + 1 else NOTIF_ID, notif)
        } catch (e: SecurityException) {
            // permission revoked between check and notify
        }
    }
}
