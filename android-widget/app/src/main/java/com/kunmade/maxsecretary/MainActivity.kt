package com.kunmade.maxsecretary

import android.Manifest
import android.app.Activity
import android.app.TimePickerDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var tvSyncStatus: TextView
    private lateinit var tvWeather: TextView
    private lateinit var tvSchedule: TextView
    private lateinit var tvRealEstate: TextView
    private lateinit var tvParcel: TextView
    private lateinit var btnRefresh: Button
    private lateinit var btnNotify: Button
    private lateinit var btnPin: Button
    private lateinit var btnWeb: Button
    private lateinit var swAlarm: Switch
    private lateinit var btnTime: Button
    private lateinit var btnPreset0830: Button
    private lateinit var btnPreset2000: Button

    private var updatingUi = false
    private var syncing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        NotificationHelper.ensureChannel(this)
        SyncScheduler.ensurePeriodic(this)
        SyncScheduler.scheduleAlarmCheck(this)

        val root = findViewById<View>(R.id.rootScroll)
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                v.setPadding(0, bars.top, 0, bars.bottom)
                insets
            }
        }

        tvSyncStatus = findViewById(R.id.tvSyncStatus)
        tvWeather = findViewById(R.id.tvWeather)
        tvSchedule = findViewById(R.id.tvSchedule)
        tvRealEstate = findViewById(R.id.tvRealEstate)
        tvParcel = findViewById(R.id.tvParcel)
        btnRefresh = findViewById(R.id.btnRefresh)
        btnNotify = findViewById(R.id.btnNotify)
        btnPin = findViewById(R.id.btnPin)
        btnWeb = findViewById(R.id.btnWeb)
        swAlarm = findViewById(R.id.swAlarm)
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
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun refreshUi() {
        updatingUi = true
        swAlarm.isChecked = Prefs.alarmEnabled(this)
        updatingUi = false
        btnTime.text = "알람 시간 ${timeLabel()}"
        updateNotifyButton()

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
            tvWeather.text = "🌤 날씨 —"
            tvSchedule.text = "↻ 지금 새로고침을 눌러 데이터를 받아 오세요."
            tvRealEstate.text = ""
            tvParcel.text = ""
            return
        }
        try {
            val r = Summary.fromJson(JSONObject(jsonStr), ZonedDateTime.now(Summary.KST), synced)
            tvWeather.text = "🌤 " + r.weatherLine
            tvSchedule.text = r.scheduleLines.joinToString("\n")
            tvRealEstate.text = r.realEstateLine
            tvParcel.text = r.parcelLine
        } catch (e: Exception) {
            tvSchedule.text = "저장된 데이터를 읽지 못했어요. 새로고침을 눌러 주세요."
        }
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
        val tail = if (Prefs.alarmEnabled(this)) "" else " · 알람이 꺼져 있어요"
        Toast.makeText(this, "알람 시간 ${timeLabel()}$tail", Toast.LENGTH_SHORT).show()
    }

    private fun timeLabel(): String =
        String.format(Locale.US, "%02d:%02d", Prefs.alarmHour(this), Prefs.alarmMinute(this))

    companion object {
        private const val REQUEST_NOTIFICATIONS = 1001
    }
}
