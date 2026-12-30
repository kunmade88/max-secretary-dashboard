package com.kunmade.maxsecretary

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.TimePickerDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.View
import android.view.WindowInsets
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.ProgressBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.random.Random

class MainActivity : Activity() {

    private lateinit var cvChar: MaxCharacterView
    private lateinit var tvBubble: TextView
    private lateinit var tvYearLabel: TextView
    private lateinit var pbYear: ProgressBar
    private lateinit var tvSyncStatus: TextView
    private lateinit var tvWeather: TextView
    private lateinit var tvSchedule: TextView
    private lateinit var tvParcels: TextView
    private lateinit var btnRefresh: Button
    private lateinit var btnNotify: Button
    private lateinit var btnPin: Button
    private lateinit var btnWeb: Button
    private lateinit var swAlarm: Switch
    private lateinit var swDueAlarm: Switch
    private lateinit var btnTime: Button
    private lateinit var btnPreset0830: Button
    private lateinit var btnPreset2000: Button

    private var updatingUi = false
    private var syncing = false

    // mascot animation state
    private val mainHandler = Handler(Looper.getMainLooper())
    private var breathX: ObjectAnimator? = null
    private var breathY: ObjectAnimator? = null
    private var wobble: ObjectAnimator? = null
    private var zzAnim: ObjectAnimator? = null
    private var blinkAnim: ObjectAnimator? = null
    private var lastMood: Summary.Mood? = null
    private var lastBubble: String? = null

    private val blinkRunnable = object : Runnable {
        override fun run() {
            blinkAnim?.cancel()
            blinkAnim = ObjectAnimator.ofFloat(cvChar, "eyeOpen", 1f, 0f, 1f).apply {
                duration = 240
                interpolator = AccelerateDecelerateInterpolator()
                start()
            }
            // sometimes a quick double blink
            val delay = if (Random.nextFloat() < 0.18f) 230L else Random.nextLong(2400L, 4800L)
            mainHandler.postDelayed(this, delay)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        NotificationHelper.ensureChannel(this)
        DueAlarms.ensureChannel(this)
        SyncScheduler.ensurePeriodic(this)
        SyncScheduler.scheduleAlarmCheck(this)
        SyncScheduler.scheduleDueAlarmCheck(this)

        val root = findViewById<View>(R.id.rootScroll)
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                v.setPadding(0, bars.top, 0, bars.bottom)
                insets
            }
        }

        cvChar = findViewById(R.id.cvChar)
        tvBubble = findViewById(R.id.tvBubble)
        tvYearLabel = findViewById(R.id.tvYearLabel)
        pbYear = findViewById(R.id.pbYear)
        tvSyncStatus = findViewById(R.id.tvSyncStatus)
        tvWeather = findViewById(R.id.tvWeather)
        tvSchedule = findViewById(R.id.tvSchedule)
        tvParcels = findViewById(R.id.tvParcels)
        btnRefresh = findViewById(R.id.btnRefresh)
        btnNotify = findViewById(R.id.btnNotify)
        btnPin = findViewById(R.id.btnPin)
        btnWeb = findViewById(R.id.btnWeb)
        swAlarm = findViewById(R.id.swAlarm)
        swDueAlarm = findViewById(R.id.swDueAlarm)
        btnTime = findViewById(R.id.btnTime)
        btnPreset0830 = findViewById(R.id.btnPreset0830)
        btnPreset2000 = findViewById(R.id.btnPreset2000)

        btnRefresh.setOnClickListener { doRefresh() }
        btnNotify.setOnClickListener { onNotifyButton() }
        btnPin.setOnClickListener { requestPinWidget() }
        btnWeb.setOnClickListener { openWeb() }
        btnTime.setOnClickListener { pickTime() }
        btnPreset0830.setOnClickListener { setAlarmTime(8, 30) }
        btnPreset2000.setOnClickListener { setAlarmTime(20, 0) }
        swAlarm.setOnCheckedChangeListener { _, checked ->
            if (updatingUi) return@setOnCheckedChangeListener
            Prefs.setAlarmEnabled(this, checked)
            SyncScheduler.scheduleAlarmCheck(this)
            val msg = if (checked) "알람 사용 · ${timeLabel()}" else "알람 꺼짐"
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
        swDueAlarm.setOnCheckedChangeListener { _, checked ->
            if (updatingUi) return@setOnCheckedChangeListener
            Prefs.setDueAlarmEnabled(this, checked)
            if (checked) {
                try {
                    DueAlarms.evaluateAndNotify(this)
                } catch (e: Exception) {
                    // ignore
                }
            }
            SyncScheduler.scheduleDueAlarmCheck(this)
            val msg = if (checked) "기한 맞춤 알람 사용 · D-1 19:00 · 당일 ${timeLabel()}" else "기한 맞춤 알람 꺼짐"
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        try {
            DueAlarms.evaluateAndNotify(this)
        } catch (e: Exception) {
            // ignore
        }
        SyncScheduler.scheduleDueAlarmCheck(this)
        refreshUi()
        startBreathing()
        mainHandler.postDelayed(blinkRunnable, 1200L)
    }

    override fun onPause() {
        super.onPause()
        mainHandler.removeCallbacks(blinkRunnable)
        breathX?.cancel(); breathY?.cancel()
        wobble?.cancel(); zzAnim?.cancel(); blinkAnim?.cancel()
        breathX = null; breathY = null; wobble = null; zzAnim = null; blinkAnim = null
        cvChar.eyeOpen = 1f
        cvChar.rotation = 0f
        cvChar.zzPhase = 0f
    }

    private fun startBreathing() {
        breathX?.cancel(); breathY?.cancel()
        breathX = ObjectAnimator.ofFloat(cvChar, View.SCALE_X, 1f, 1.045f).apply {
            duration = 1400
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
        breathY = ObjectAnimator.ofFloat(cvChar, View.SCALE_Y, 1f, 0.965f).apply {
            duration = 1400
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    private fun applyMoodAnimation(mood: Summary.Mood) {
        cvChar.mood = mood
        if (lastMood == mood) return
        lastMood = mood
        wobble?.cancel(); wobble = null
        zzAnim?.cancel(); zzAnim = null
        cvChar.rotation = 0f
        cvChar.zzPhase = 0f
        when (mood) {
            Summary.Mood.URGENT -> {
                wobble = ObjectAnimator.ofFloat(cvChar, View.ROTATION, -4f, 4f).apply {
                    duration = 260
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    interpolator = AccelerateDecelerateInterpolator()
                    start()
                }
            }
            Summary.Mood.NIGHT -> {
                zzAnim = ObjectAnimator.ofFloat(cvChar, "zzPhase", 0f, 1f).apply {
                    duration = 1800
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.RESTART
                    start()
                }
            }
            else -> {
                // day / evening: breathing + blinking only
            }
        }
    }

    private fun setBubble(now: ZonedDateTime, mainText: String, yearCheer: String, tone: Summary.Tone? = null) {
        val sb = SpannableStringBuilder()
        val mainStart = sb.length
        sb.append(mainText)
        sb.setSpan(StyleSpan(Typeface.BOLD), mainStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(RelativeSizeSpan(1.08f), mainStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val mainColor = if (tone != null) toneColor(tone) else ContextCompat.getColor(this, R.color.ui_text)
        sb.setSpan(ForegroundColorSpan(mainColor), mainStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.append("\n")
        val subStart = sb.length
        sb.append("🌱 ").append(yearCheer)
        sb.setSpan(RelativeSizeSpan(0.86f), subStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        tvBubble.text = sb
        if (lastBubble != mainText) {
            lastBubble = mainText
            // little pop when the message changes
            tvBubble.scaleX = 0.94f
            tvBubble.scaleY = 0.94f
            tvBubble.animate().scaleX(1f).scaleY(1f)
                .setDuration(280)
                .setInterpolator(OvershootInterpolator(2.2f))
                .start()
        }
    }

    private fun toneColor(tone: Summary.Tone): Int = when (tone) {
        Summary.Tone.URGENT -> ContextCompat.getColor(this, R.color.st_urgent_text)
        Summary.Tone.WARN -> ContextCompat.getColor(this, R.color.st_warn_text)
        Summary.Tone.OK -> ContextCompat.getColor(this, R.color.st_ok_text)
    }

    /** ☀️ Today briefing: top 2 priorities (3 status colors) + "+N건" + today's schedule line. */
    private fun buildBrief(r: Summary.Result): CharSequence {
        val sb = SpannableStringBuilder()
        if (r.priorities.isEmpty()) {
            val s = sb.length
            sb.append("● 정상  지금 급한 건 없어요 ✅")
            sb.setSpan(ForegroundColorSpan(toneColor(Summary.Tone.OK)), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(StyleSpan(Typeface.BOLD), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.append("\n")
        } else {
            r.topPriorities.forEach { p ->
                val s = sb.length
                sb.append("● ${p.badge}")
                sb.setSpan(ForegroundColorSpan(toneColor(p.tone)), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(StyleSpan(Typeface.BOLD), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.append("  ")
                val ts = sb.length
                sb.append(p.text)
                sb.setSpan(StyleSpan(Typeface.BOLD), ts, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.append("\n")
            }
            if (r.extraPriorityCount > 0) {
                val s = sb.length
                sb.append("＋${r.extraPriorityCount}건 더 있어요")
                sb.setSpan(
                    ForegroundColorSpan(ContextCompat.getColor(this, R.color.ui_muted)),
                    s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                sb.setSpan(RelativeSizeSpan(0.92f), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.append("\n")
            }
        }
        val ts = sb.length
        sb.append(r.todayLine)
        sb.setSpan(ForegroundColorSpan(toneColor(Summary.Tone.OK)), ts, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(StyleSpan(Typeface.BOLD), ts, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return sb
    }

    private fun bindYear(now: ZonedDateTime) {
        val (permille, pct) = Summary.yearProgress(now)
        pbYear.max = 1000
        pbYear.progress = permille
        tvYearLabel.text = String.format(Locale.US, "Year Progress · %d년 %.1f%%", now.year, pct)
    }

    private fun refreshUi() {
        updatingUi = true
        swAlarm.isChecked = Prefs.alarmEnabled(this)
        swDueAlarm.isChecked = Prefs.dueAlarmEnabled(this)
        updatingUi = false
        btnTime.text = "알람 시간 ${timeLabel()}"
        updateNotifyButton()

        val now = ZonedDateTime.now(Summary.KST)
        bindYear(now)

        val synced = Prefs.syncedAt(this)
        if (synced > 0L) {
            val hm = DateTimeFormatter.ofPattern("MM/dd HH:mm")
                .withZone(Summary.KST)
                .format(Instant.ofEpochMilli(synced))
            tvSyncStatus.text = "최근 동기화: $hm"
        } else {
            tvSyncStatus.text = "최근 동기화: 아직 없음"
        }

        val jsonStr = Prefs.cachedJson(this)
        if (jsonStr.isNullOrEmpty()) {
            applyMoodAnimation(moodForHour(now))
            setBubble(now, "안녕하세요, 맥스예요!", String.format(Locale.US, "%d년도 %.1f%% 지나갔어요 🌱", now.year, Summary.yearProgress(now).second))
            tvWeather.text = "🌤 날씨 —"
            tvSchedule.text = "↻ 지금 새로고침을 눌러 데이터를 받아 오세요."
            tvParcels.visibility = View.GONE
            return
        }
        try {
            val r = Summary.fromJson(JSONObject(jsonStr), now, synced)
            applyMoodAnimation(r.mood)
            setBubble(now, r.bubbleText, r.yearCheer, r.bubbleTone)
            tvWeather.text = "🌤 " + r.weatherLine
            tvSchedule.text = buildBrief(r)
            if (r.parcelChip.isBlank()) {
                tvParcels.visibility = View.GONE
            } else {
                tvParcels.visibility = View.VISIBLE
                tvParcels.text = r.parcelChip
            }
        } catch (e: Exception) {
            applyMoodAnimation(Summary.Mood.URGENT)
            setBubble(now, "저장된 데이터를 읽지 못했어요. 새로고침을 눌러 주세요.", r_yearCheer(now), Summary.Tone.URGENT)
            tvSchedule.text = ""
            tvParcels.visibility = View.GONE
        }
    }

    private fun r_yearCheer(now: ZonedDateTime): String =
        String.format(Locale.US, "%d년도 %.1f%% 지나갔어요 🌱", now.year, Summary.yearProgress(now).second)

    private fun moodForHour(now: ZonedDateTime): Summary.Mood = when (now.hour) {
        in 6..17 -> Summary.Mood.DAY
        in 18..21 -> Summary.Mood.EVENING
        else -> Summary.Mood.NIGHT
    }

    private fun doRefresh() {
        if (syncing) return
        syncing = true
        btnRefresh.isEnabled = false
        btnRefresh.text = "⏳ 동기화 중…"
        WidgetRenderer.showSyncing(this)
        Thread {
            val ok = runBlocking { SyncEngine.sync(applicationContext) }
            if (ok) {
                try {
                    SyncScheduler.scheduleAlarmCheck(applicationContext)
                    SyncScheduler.scheduleDueAlarmCheck(applicationContext)
                } catch (e: Exception) {
                    // ignore
                }
            }
            runOnUiThread {
                syncing = false
                btnRefresh.isEnabled = true
                btnRefresh.text = "🔄 지금 새로고침"
                refreshUi()
                val msg = if (ok) "새로고침 완료" else "불러오지 못했어요. 네트워크를 확인해 주세요."
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    private fun onNotifyButton() {
        if (Build.VERSION.SDK_INT >= 33 && !NotificationHelper.hasPermission(this)) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
            return
        }
        val sent = NotificationHelper.sendTest(this)
        val msg = if (sent) "테스트 알림을 보냈어요" else "먼저 지금 새로고침을 눌러 데이터를 받아 오세요"
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_NOTIFICATIONS) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            updateNotifyButton()
            val msg = if (granted) {
                "알림 권한 허용됨 · 다시 누르면 테스트 알림을 보내요"
            } else {
                "알림 권한이 거부되어 알림을 표시할 수 없어요"
            }
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        }
    }

    private fun updateNotifyButton() {
        btnNotify.text = if (NotificationHelper.hasPermission(this)) {
            "📨 테스트 알림 보내기"
        } else {
            "🔔 알림 권한 허용"
        }
    }

    private fun requestPinWidget() {
        val mgr = AppWidgetManager.getInstance(this)
        if (mgr.isRequestPinAppWidgetSupported) {
            val provider = ComponentName(this, WidgetProvider::class.java)
            val ok = mgr.requestPinAppWidget(provider, null, null)
            if (!ok) {
                Toast.makeText(this, "홈 화면을 길게 눌러 위젯 → 맥스 비서실을 선택해 주세요", Toast.LENGTH_LONG).show()
            }
        } else {
            Toast.makeText(this, "홈 화면을 길게 눌러 위젯 → 맥스 비서실을 선택해 주세요", Toast.LENGTH_LONG).show()
        }
    }

    private fun openWeb() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(DashboardRepository.WEB_URL)))
        } catch (e: Exception) {
            Toast.makeText(this, "브라우저를 열지 못했어요: ${DashboardRepository.WEB_URL}", Toast.LENGTH_LONG).show()
        }
    }

    private fun pickTime() {
        TimePickerDialog(
            this,
            { _, hour, minute -> setAlarmTime(hour, minute) },
            Prefs.alarmHour(this),
            Prefs.alarmMinute(this),
            false
        ).show()
    }

    private fun setAlarmTime(hour: Int, minute: Int) {
        Prefs.setAlarmTime(this, hour, minute)
        btnTime.text = "알람 시간 ${timeLabel()}"
        SyncScheduler.scheduleAlarmCheck(this)
        SyncScheduler.scheduleDueAlarmCheck(this)
        val tail = if (Prefs.alarmEnabled(this)) "" else " · 알람이 꺼져 있어요"
        Toast.makeText(this, "알람 시간 ${timeLabel()}$tail", Toast.LENGTH_SHORT).show()
    }

    private fun timeLabel(): String =
        String.format(Locale.US, "%02d:%02d", Prefs.alarmHour(this), Prefs.alarmMinute(this))

    companion object {
        private const val REQUEST_NOTIFICATIONS = 1001
    }
}
