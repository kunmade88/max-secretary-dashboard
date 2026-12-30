package com.kunmade.maxsecretary

import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Turns the dashboard data.json into compact lines for the widget and the daily alarm.
 *
 * v1.1: the widget only shows items that have a date/deadline, plus the mascot's
 * speech bubble, the Year Progress bar and the weather line.
 * v1.2: active parcels get their own dedicated slot (parcelLine) that is always shown
 * regardless of how many schedule lines fill the list, plus a chip line for the app screen.
 */
object Summary {
    val KST: ZoneId = ZoneId.of("Asia/Seoul")

    enum class Mood { DAY, EVENING, NIGHT, URGENT }

    data class Result(
        val weatherLine: String,
        val shortWeather: String,
        val dueLines: List<String>,
        /** "📦 Temu ~01/10 도착 예정" (" 외 N건" when more) — empty when no active parcel. */
        val parcelLine: String,
        /** "📦 진행 중 택배 · Temu ~01/10 도착 예정" for the app screen chip — empty when none. */
        val parcelChip: String,
        val parcelCount: Int,
        val bubbleText: String,
        val yearLabel: String,
        val yearCheer: String,
        val yearPermille: Int,
        val yearPercent: Double,
        val mood: Mood,
        val updatedLabel: String,
        val digestLines: List<String>
    )

    /** One dated item. isDeadline = payment due / urgent / watch (not a calendar event, not a parcel). */
    private data class Due(
        val date: LocalDate,
        val text: String,
        val isDeadline: Boolean = false,
        val reminder: String = ""
    )

    fun fromJson(
        json: JSONObject,
        now: ZonedDateTime = ZonedDateTime.now(KST),
        syncedAtMillis: Long = 0L
    ): Result {
        val today = now.toLocalDate()
        val nowMinutes = now.hour * 60 + now.minute

        val weather = json.optJSONObject("weather")
        val weatherLine = buildWeather(weather)
        val shortWeather = buildShortWeather(weather)

        // ---- calendar (today + D-0..D-3) ----
        val cal = json.optJSONObject("calendar")
        val todayItems = itemsOf(cal?.optJSONArray("today"))
        val upcoming = itemsOf(cal?.optJSONArray("upcoming"))
        val activeToday = todayItems.filter { it.optString("state") != "done" }

        val items = ArrayList<Due>()
        for (item in activeToday) {
            items.add(Due(today, "오늘 " + itemLabel(item)))
        }
        val todayTitles = activeToday.map { it.optString("title") }.toSet()
        val seen = HashSet<String>()
        for (item in upcoming) {
            if (item.optString("state") == "done") continue
            val date = parseDate(item.optString("date")) ?: continue
            val diff = ChronoUnit.DAYS.between(today, date)
            if (diff < 0L || diff > 3L) continue
            val title = item.optString("title", "")
            if (diff == 0L && title in todayTitles) continue
            if (!seen.add("${date}_$title")) continue
            val time = item.optString("time", "")
            val timePart = if (time.isEmpty() || time == "종일") "" else time.substringBefore("~") + " "
            val dayWord = when (diff) {
                0L -> "오늘"
                1L -> "내일"
                2L -> "모레"
                else -> mmdd(item.optString("date"))
            }
            items.add(Due(date, "$dayWord $timePart$title"))
        }

        // ---- settlement unpaid items that actually have a due date ----
        val settlement = json.optJSONObject("settlement")
        val buildings = settlement?.optJSONArray("buildings")
        if (buildings != null) {
            for (i in 0 until buildings.length()) {
                val b = buildings.optJSONObject(i) ?: continue
                val bLabel = b.optString("label", "")
                for (item in itemsOf(b.optJSONArray("items"))) {
                    if (item.optString("state") != "unpaid") continue
                    val due = parseDate(item.optString("due")) ?: continue
                    val days = ChronoUnit.DAYS.between(today, due)
                    if (days < -7L || days > 30L) continue
                    val name = item.optString("name", "")
                    val amount = item.optLong("amount", 0L)
                    val amt = if (amount > 0L) {
                        " " + (if (item.optBoolean("approx", false)) "약 " else "") + wonMan(amount)
                    } else ""
                    val text = if (days < 0L) {
                        "⚠ ${mmdd(item.optString("due"))} 지남 · $bLabel $name 입금$amt"
                    } else {
                        "~${mmdd(item.optString("due"))} $bLabel $name 입금$amt"
                    }
                    items.add(Due(due, text, isDeadline = true, reminder = "$bLabel $name 입금일이 다가와요!"))
                }
            }
        }

        // ---- urgent items that carry a date/deadline ----
        val urgentArr = json.optJSONArray("urgent")
        if (urgentArr != null) {
            for (i in 0 until urgentArr.length()) {
                val u = urgentArr.optJSONObject(i) ?: continue
                val explicit = firstNonEmpty(u.optString("due", ""), u.optString("deadline", ""), u.optString("date", ""))
                val date = parseDate(explicit) ?: findDateToken(
                    listOf(u.optString("desc", ""), u.optString("action", ""), u.optString("title", "")),
                    today, -1L, 14L
                ) ?: continue
                val days = ChronoUnit.DAYS.between(today, date)
                if (days < -1L || days > 14L) continue
                val tag = u.optString("tag", "긴급")
                val title = u.optString("title", "").ifEmpty { tag }
                val head = when {
                    days < 0L -> "지남"
                    days == 0L -> "오늘"
                    days == 1L -> "내일"
                    else -> mmdd(date.toString())
                }
                items.add(Due(date, "🚨 $head $title", isDeadline = true, reminder = "$title 확인할 때예요!"))
            }
        }

        // ---- watches (active only) whose text mentions an upcoming date ----
        val watchArr = json.optJSONArray("watches")
        if (watchArr != null) {
            for (i in 0 until watchArr.length()) {
                val w = watchArr.optJSONObject(i) ?: continue
                if (w.optString("state").contains("정지")) continue
                val date = findDateToken(listOf(w.optString("detail", ""), w.optString("title", "")), today, 0L, 7L) ?: continue
                val title = w.optString("title", "")
                if (title.isEmpty()) continue
                items.add(Due(date, "⏰ ${mmdd(date.toString())} $title", isDeadline = true, reminder = "$title 마감이 다가와요!"))
            }
        }

        // ---- active parcels: dedicated slot, never pushed out by schedule lines ----
        val parcels = ArrayList<JSONObject>()
        val parcelArr = json.optJSONArray("parcels")
        if (parcelArr != null) {
            for (i in 0 until parcelArr.length()) {
                val p = parcelArr.optJSONObject(i) ?: continue
                if (p.optString("state") == "active") parcels.add(p)
            }
        }
        // earliest ETA first; parcels without an ETA go last
        val parcelEntries = parcels.map { p ->
            val name = parcelName(p.optString("title")).ifEmpty { "택배" }
            name to parseDate(p.optString("eta"))
        }.sortedWith(compareBy({ it.second ?: LocalDate.MAX }, { it.first }))
        val parcelText: String = if (parcelEntries.isEmpty()) "" else {
            val (name, eta) = parcelEntries.first()
            val head = if (eta != null) "$name ~${mmdd(eta.toString())} 도착 예정" else "$name 배송 중"
            val extra = parcelEntries.size - 1
            if (extra > 0) "$head 외 ${extra}건" else head
        }
        val parcelLine = if (parcelText.isEmpty()) "" else "📦 $parcelText"
        val parcelChip = if (parcelText.isEmpty()) "" else "📦 진행 중 택배 · $parcelText"
        val parcelCount = parcelEntries.size

        // schedule / deadline items only — parcels live in their own slot
        items.sortWith(compareBy<Due> { it.date }.thenBy { if (it.isDeadline) 1 else 0 })
        val dueLines = items.map { it.text }

        // ---- mascot mood + speech bubble ----
        val deadlines = items.filter { it.isDeadline }.sortedBy { it.date }
        val overdueCrit = deadlines.firstOrNull { it.date.isBefore(today) }
        val soonCrit = deadlines.firstOrNull {
            !it.date.isBefore(today) && ChronoUnit.DAYS.between(today, it.date) <= 2L
        }
        val nextEventMinutes = activeToday.mapNotNull { startMinutes(it) }.filter { it > nowMinutes }.minOrNull()
        val eventSoon = nextEventMinutes != null && nextEventMinutes - nowMinutes <= 60

        val mood = when {
            overdueCrit != null || soonCrit != null || eventSoon -> Mood.URGENT
            now.hour in 6..17 -> Mood.DAY
            now.hour in 18..21 -> Mood.EVENING
            else -> Mood.NIGHT
        }

        val tomorrow = upcoming.filter {
            it.optString("state") != "done" &&
                parseDate(it.optString("date"))?.let { d -> ChronoUnit.DAYS.between(today, d) == 1L } == true
        }
        val scheduleBubble: String? = when {
            overdueCrit != null -> overdueCrit.reminder.ifEmpty { overdueCrit.text + " 잊지 마세요!" }
            soonCrit != null -> soonCrit.reminder.ifEmpty { soonCrit.text + " 잊지 마세요!" }
            activeToday.isNotEmpty() -> "오늘 ${itemLabel(activeToday.first())} 있어요!"
            tomorrow.isNotEmpty() -> {
                val dayOff = tomorrow.firstOrNull { it.optString("title").contains("휴무") }
                if (dayOff != null) "내일 ${dayOff.optString("title")}예요 🎉"
                else "내일 ${tomorrow.first().optString("title")} 일정이 있어요!"
            }
            else -> null
        }
        // active parcel always gets a line in the bubble as well
        val bubbleText = when {
            scheduleBubble != null && parcelLine.isNotEmpty() -> "$scheduleBubble\n$parcelLine"
            scheduleBubble != null -> scheduleBubble
            parcelLine.isNotEmpty() -> "택배 오고 있어요!\n$parcelLine"
            else -> "오늘은 여유로워요 ☕"
        }

        // ---- Year Progress ----
        val (permille, pct) = yearProgress(now)
        val yearLabel = String.format(Locale.US, "%d년 %.1f%%", now.year, pct)
        val yearCheer = String.format(Locale.US, "%d년도 %.1f%% 지나갔어요 🌱", now.year, pct)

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
        val tomorrowItems = upcoming.filter {
            parseDate(it.optString("date"))?.let { d -> ChronoUnit.DAYS.between(today, d) == 1L } == true
        }
        if (tomorrowItems.isNotEmpty()) {
            digest.add("➡️ 내일 " + tomorrowItems.take(3).joinToString(" · ") { it.optString("title") })
        }
        if (parcelChip.isNotEmpty()) digest.add(parcelChip)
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
            shortWeather = shortWeather,
            dueLines = dueLines,
            parcelLine = parcelLine,
            parcelChip = parcelChip,
            parcelCount = parcelCount,
            bubbleText = bubbleText,
            yearLabel = yearLabel,
            yearCheer = yearCheer,
            yearPermille = permille,
            yearPercent = pct,
            mood = mood,
            updatedLabel = updatedLabel,
            digestLines = digest
        )
    }

    /** Elapsed share of the current calendar year (leap years handled automatically). */
    fun yearProgress(now: ZonedDateTime = ZonedDateTime.now(KST)): Pair<Int, Double> {
        val start = LocalDate.of(now.year, 1, 1).atStartOfDay(KST)
        val end = LocalDate.of(now.year + 1, 1, 1).atStartOfDay(KST)
        val total = Duration.between(start, end).seconds.toDouble()
        val elapsed = Duration.between(start, now).seconds.toDouble().coerceIn(0.0, total)
        val pct = if (total > 0.0) elapsed / total * 100.0 else 0.0
        val permille = (pct * 10.0).roundToInt().coerceIn(0, 1000)
        return permille to pct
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

    private fun firstNonEmpty(vararg values: String): String = values.firstOrNull { it.isNotBlank() } ?: ""

    private fun itemLabel(item: JSONObject): String {
        val title = item.optString("title", "")
        val time = item.optString("time", "")
        return if (time.isEmpty() || time == "종일") {
            title
        } else {
            "${time.substringBefore("~")} $title"
        }
    }

    private fun startMinutes(item: JSONObject): Int? {
        val time = item.optString("time", "").trim()
        if (time.isEmpty() || time == "종일") return null
        val m = Regex("(\\d{1,2}):(\\d{2})").find(time.substringBefore("~")) ?: return null
        return m.groupValues[1].toInt() * 60 + m.groupValues[2].toInt()
    }

    private val DATE_TOKEN = Regex("(?:(\\d{4})\\s*[-./]\\s*)?(\\d{1,2})\\s*[-/.월]\\s*(\\d{1,2})\\s*일?")

    /** Finds the earliest date mentioned in free text inside [minDays, maxDays] from today. */
    private fun findDateToken(texts: List<String>, today: LocalDate, minDays: Long, maxDays: Long): LocalDate? {
        var best: LocalDate? = null
        for (t in texts) {
            if (t.isBlank()) continue
            for (m in DATE_TOKEN.findAll(t)) {
                val year = m.groupValues[1].toIntOrNull()
                val month = m.groupValues[2].toIntOrNull() ?: continue
                val day = m.groupValues[3].toIntOrNull() ?: continue
                if (month !in 1..12 || day !in 1..31) continue
                val after = t.substring(m.range.last + 1).trimStart()
                if (after.startsWith("조회")) continue // past reference dates like "12/28 조회"
                var date = try {
                    LocalDate.of(year ?: today.year, month, day)
                } catch (e: Exception) {
                    continue
                }
                if (year == null && ChronoUnit.DAYS.between(today, date) < -60L) {
                    date = date.plusYears(1) // "1/10" mentioned in December means next year
                }
                val days = ChronoUnit.DAYS.between(today, date)
                if (days < minDays || days > maxDays) continue
                if (best == null || date.isBefore(best)) best = date
            }
        }
        return best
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

    /** One compact line for the widget: "4° 흐림 · 미세 보통". */
    private fun buildShortWeather(w: JSONObject?): String {
        if (w == null) return "날씨 —"
        val temp = w.optInt("now_c", 0)
        val cond = weatherKo(w.optString("condition", ""))
        val air = w.optString("air", "")
        val sb = StringBuilder("$temp°")
        if (cond.isNotEmpty()) sb.append(" $cond")
        if (air.isNotEmpty()) sb.append(" · 미세 $air")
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
