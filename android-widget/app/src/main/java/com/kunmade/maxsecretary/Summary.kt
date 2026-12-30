package com.kunmade.maxsecretary

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Turns the dashboard data.json into compact lines for the widget and the daily alarm.
 */
object Summary {
    val KST: ZoneId = ZoneId.of("Asia/Seoul")

    data class Result(
        val weatherLine: String,
        val scheduleLines: List<String>,
        val realEstateLine: String,
        val parcelLine: String,
        val updatedLabel: String,
        val digestLines: List<String>
    )

    fun fromJson(
        json: JSONObject,
        now: ZonedDateTime = ZonedDateTime.now(KST),
        syncedAtMillis: Long = 0L
    ): Result {
        val today = now.toLocalDate()

        val weatherLine = buildWeather(json.optJSONObject("weather"))

        // ---- calendar ----
        val cal = json.optJSONObject("calendar")
        val todayItems = itemsOf(cal?.optJSONArray("today"))
        val upcoming = itemsOf(cal?.optJSONArray("upcoming"))
        val activeToday = todayItems.filter { it.optString("state") != "done" }

        val dated = ArrayList<Pair<JSONObject, LocalDate>>()
        for (item in upcoming) {
            val date = parseDate(item.optString("date")) ?: continue
            dated.add(item to date)
        }

        val scheduleLines = ArrayList<String>()
        scheduleLines.add(
            if (activeToday.isNotEmpty()) "📅 오늘 " + activeToday.take(2).joinToString(" · ") { itemLabel(it) }
            else "📅 오늘 일정 없음"
        )

        val withinTwoDays = dated.filter {
            val diff = ChronoUnit.DAYS.between(today, it.second)
            diff >= 0L && diff <= 2L
        }
        val nearestDate = withinTwoDays.minByOrNull { it.second }?.second
        if (nearestDate != null) {
            val diff = ChronoUnit.DAYS.between(today, nearestDate).toInt()
            val sameDay = withinTwoDays.filter { it.second == nearestDate }.map { it.first }
            val labels: List<String> = if (diff == 0) {
                sameDay.filter { it.optString("state") != "done" }.take(2).map { itemLabel(it) }
            } else {
                sameDay.take(2).map { it.optString("title") }
            }
            if (labels.isNotEmpty()) {
                scheduleLines.add("➡️ D-$diff " + labels.joinToString(" · "))
            }
        }

        // ---- real estate / settlement ----
        val settlement = json.optJSONObject("settlement")
        val realEstate = json.optJSONObject("real_estate")
        val reDate = mmdd(realEstate?.optString("updated_at") ?: "")
        val realEstateLine: String = when {
            settlement != null -> {
                val current = settlement.optString("current", "")
                val buildings = settlement.optJSONArray("buildings")
                var building: JSONObject? = null
                if (buildings != null) {
                    for (i in 0 until buildings.length()) {
                        val b = buildings.optJSONObject(i) ?: continue
                        if (b.optString("id") == current) {
                            building = b
                            break
                        }
                    }
                    if (building == null && buildings.length() > 0) building = buildings.optJSONObject(0)
                }
                val items = itemsOf(building?.optJSONArray("items"))
                val unpaid = items.filter { it.optString("state") == "unpaid" }
                val sum = unpaid.sumOf { it.optLong("amount", 0L) }
                val approx = unpaid.any { it.optBoolean("approx", false) }
                val label = building?.optString("label")?.takeIf { it.isNotEmpty() } ?: (current + "동")
                val head = if (unpaid.isEmpty()) {
                    "$label 미입금 없음"
                } else {
                    "$label 미입금 " + (if (approx) "약 " else "") + wonMan(sum)
                }
                if (reDate.isNotEmpty()) "🏠 $head · 시세 $reDate" else "🏠 $head"
            }
            realEstate != null -> if (reDate.isNotEmpty()) "🏠 시세 $reDate" else "🏠 시세 정보 있음"
            else -> "🏠 부동산 정보 없음"
        }

        // ---- parcels ----
        val activeParcels = ArrayList<JSONObject>()
        val parcelArr = json.optJSONArray("parcels")
        if (parcelArr != null) {
            for (i in 0 until parcelArr.length()) {
                val p = parcelArr.optJSONObject(i) ?: continue
                if (p.optString("state") == "active") activeParcels.add(p)
            }
        }
        val parcelLine: String = if (activeParcels.isEmpty()) {
            "📦 진행 중 택배 없음"
        } else {
            val parts = activeParcels.take(2).map { p ->
                val name = parcelName(p.optString("title"))
                val eta = mmdd(p.optString("eta"))
                if (eta.isNotEmpty()) "$name $eta" else name
            }
            "📦 진행 중 ${activeParcels.size} · " + parts.joinToString(", ")
        }

        // ---- footer: data updated time ----
        val updated = json.optString("updated_at", "")
        val hm = Regex("(\\d{1,2}:\\d{2})").find(updated)?.groupValues?.get(1)
        val updatedLabel: String = when {
            hm != null -> "최종 갱신 $hm"
            syncedAtMillis > 0L -> "최종 갱신 " +
                DateTimeFormatter.ofPattern("HH:mm").withZone(KST).format(Instant.ofEpochMilli(syncedAtMillis))
            else -> "최종 갱신 —"
        }

        // ---- daily digest for the local alarm ----
        val digest = ArrayList<String>()
        if (activeToday.isNotEmpty()) {
            digest.add("📌 오늘 " + activeToday.take(3).joinToString(" · ") { itemLabel(it) })
        }
        val tomorrowItems = dated
            .filter { ChronoUnit.DAYS.between(today, it.second) == 1L }
            .map { it.first }
        if (tomorrowItems.isNotEmpty()) {
            digest.add("➡️ 내일 " + tomorrowItems.take(3).joinToString(" · ") { it.optString("title") })
        }
        if (settlement != null) {
            val buildings = settlement.optJSONArray("buildings")
            if (buildings != null) {
                for (i in 0 until buildings.length()) {
                    val b = buildings.optJSONObject(i) ?: continue
                    val bLabel = b.optString("label", "")
                    for (item in itemsOf(b.optJSONArray("items"))) {
                        if (item.optString("state") != "unpaid") continue
                        val due = parseDate(item.optString("due")) ?: continue
                        val days = ChronoUnit.DAYS.between(today, due)
                        if (days <= 2L) {
                            val tag = when {
                                days < 0L -> "${-days}일 지남"
                                days == 0L -> "오늘"
                                days == 1L -> "D-1"
                                else -> "D-2"
                            }
                            val amount = (if (item.optBoolean("approx", false)) "약 " else "") +
                                wonMan(item.optLong("amount", 0L))
                            digest.add("💰 $bLabel ${item.optString("name")} $amount · $tag")
                        }
                    }
                }
            }
        }
        val urgentArr = json.optJSONArray("urgent")
        if (urgentArr != null) {
            for (i in 0 until urgentArr.length()) {
                val u = urgentArr.optJSONObject(i) ?: continue
                if (u.optString("level") == "high") {
                    val tag = u.optString("tag", "긴급")
                    val title = u.optString("title", "")
                    digest.add(if (title.isNotEmpty()) "🚨 $tag · $title" else "🚨 $tag")
                }
            }
        }

        return Result(
            weatherLine = weatherLine,
            scheduleLines = scheduleLines,
            realEstateLine = realEstateLine,
            parcelLine = parcelLine,
            updatedLabel = updatedLabel,
            digestLines = digest
        )
    }

    private fun itemsOf(arr: JSONArray?): List<JSONObject> {
        if (arr == null) return emptyList()
        val out = ArrayList<JSONObject>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i)
            if (o != null) out.add(o)
        }
        return out
    }

    private fun itemLabel(item: JSONObject): String {
        val title = item.optString("title", "")
        val time = item.optString("time", "")
        return if (time.isEmpty() || time == "종일") {
            title
        } else {
            "${time.substringBefore("~")} $title"
        }
    }

    fun parseDate(s: String?): LocalDate? {
        if (s.isNullOrBlank()) return null
        val head = s.trim().take(10)
        return try {
            LocalDate.parse(head)
        } catch (e: Exception) {
            null
        }
    }

    fun mmdd(s: String?): String {
        val d = parseDate(s) ?: return ""
        return String.format(Locale.US, "%02d/%02d", d.monthValue, d.dayOfMonth)
    }

    fun wonMan(amount: Long): String {
        val man = (amount / 10000.0).roundToLong()
        return if (man >= 10000L) {
            val eok = man / 10000L
            val rest = man % 10000L
            if (rest == 0L) "${eok}억" else "${eok}억 ${rest}만"
        } else {
            "${man}만"
        }
    }

    private fun parcelName(title: String): String =
        title.replace(" 주문", "").substringBefore(" · ").trim()

    private fun buildWeather(w: JSONObject?): String {
        if (w == null) return "날씨 정보 없음"
        val place = w.optString("place", "서울").ifEmpty { "서울" }
        val temp = w.optInt("now_c", 0)
        val emoji = w.optString("emoji", "")
        val cond = weatherKo(w.optString("condition", ""))
        val pm10 = w.optString("air", "")
        val pm25 = w.optString("air_pm25", "")
        val sb = StringBuilder()
        sb.append("$place $temp°")
        if (emoji.isNotEmpty()) sb.append(" $emoji")
        if (cond.isNotEmpty()) sb.append(" $cond")
        val parts = ArrayList<String>()
        if (pm10.isNotEmpty()) parts.add("미세 $pm10")
        if (pm25.isNotEmpty()) parts.add("초미세 $pm25")
        if (parts.isNotEmpty()) sb.append(" · ").append(parts.joinToString("/"))
        return sb.toString()
    }

    private fun weatherKo(c: String): String = when (c.trim().lowercase(Locale.ROOT)) {
        "clear", "sunny", "mostly clear" -> "맑음"
        "partly cloudy", "mostly sunny" -> "구름 조금"
        "cloudy", "mostly cloudy", "overcast" -> "흐림"
        "rain", "light rain", "drizzle", "showers", "shower" -> "비"
        "snow", "light snow", "flurries" -> "눈"
        "fog", "mist", "haze" -> "안개"
        "thunderstorm", "thunderstorms" -> "천둥번개"
        else -> c
    }
}
