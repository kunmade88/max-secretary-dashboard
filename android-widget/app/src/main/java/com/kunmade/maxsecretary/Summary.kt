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
 * Turns the dashboard data.json into compact lines for the widget and the alarms.
 *
 * v1.1: the widget only shows items that have a date/deadline, plus the mascot's
 * speech bubble, the Year Progress bar and the weather line.
 * v1.2: active parcels get their own dedicated slot (parcelLine) that is always shown
 * regardless of how many schedule lines fill the list, plus a chip line for the app screen.
 * v1.3: unified 3 status tones (OK / WARN / URGENT, same tokens as the web dashboard).
 *   Priority rows = urgent items + due items (D-3..overdue), compressed to the top 2
 *   rows with a "+N건" overflow. Today's remaining schedule is its own line (next
 *   upcoming 1 line when nothing remains today). Due items also feed the D-1 evening /
 *   D-day morning local alarms (see [DueAlarmLogic]).
 */
object Summary {
    val KST: ZoneId = ZoneId.of("Asia/Seoul")

    enum class Mood { DAY, EVENING, NIGHT, URGENT }

    /** The only 3 status tones: ok (green) · warn (amber) · urgent (red). */
    enum class Tone { OK, WARN, URGENT }

    /** One row of the priority block ("긴급·확인 필요" → "마감 임박"). */
    data class Priority(
        val id: String,
        val source: String,
        val tone: Tone,
        val badge: String,
        val text: String,
        val title: String,
        val detail: String,
        val due: LocalDate?,
        val high: Boolean = false,
        val reminder: String = ""
    )

    /** A dated obligation (`due`) used for priority rows and D-1 / D-day alarms. */
    data class DueReminder(
        val itemId: String,
        val due: LocalDate,
        val title: String,
        val detail: String,
        val icon: String,
        val source: String
    )

    data class Result(
        val weatherLine: String,
        val shortWeather: String,
        /** urgent + due items, sorted: urgent (high first) → due date ascending. */
        val priorities: List<Priority>,
        /** the first two priorities shown in the large rows. */
        val topPriorities: List<Priority>,
        /** how many priorities are folded behind "+N건". */
        val extraPriorityCount: Int,
        /** "🗓 22:00 경제공부" / "🗓 다음 내일 전사휴무" / "🗓 오늘 남은 일정 없어요". */
        val todayLine: String,
        val todayRemainingCount: Int,
        /** "📦 Temu ~01/10 도착 예정" (" 외 N건" when more) — empty when no active parcel. */
        val parcelLine: String,
        /** "📦 진행 중 택배 · Temu ~01/10 도착 예정" for the app screen chip — empty when none. */
        val parcelChip: String,
        val parcelCount: Int,
        val bubbleText: String,
        val bubbleTone: Tone,
        val yearLabel: String,
        val yearCheer: String,
        val yearPermille: Int,
        val yearPercent: Double,
        val mood: Mood,
        val updatedLabel: String,
        val digestLines: List<String>,
        val dueReminders: List<DueReminder>
    )

    fun fromJson(
        json: JSONObject,
        now: ZonedDateTime = ZonedDateTime.now(KST),
        syncedAtMillis: Long = 0L,
        suppressDueDigest: Boolean = false
    ): Result {
        val today = now.toLocalDate()
        val nowMinutes = now.hour * 60 + now.minute

        val weather = json.optJSONObject("weather")
        val weatherLine = buildWeather(weather)
        val shortWeather = buildShortWeather(weather)

        // ---- calendar ----
        val cal = json.optJSONObject("calendar")
        val todayItems = itemsOf(cal?.optJSONArray("today"))
        val upcoming = itemsOf(cal?.optJSONArray("upcoming"))
        val dataDate = parseDate(json.optString("updated_at", "").take(10))
        val stale = dataDate != null && dataDate.isBefore(today)
        val todaySource = if (stale) {
            upcoming.filter { parseDate(it.optString("date")) == today }
        } else {
            todayItems
        }
        // 오늘 일정 중 아직 끝나지 않은 것만 (시간순)
        val remainingToday = todaySource
            .filter { it.optString("state") != "done" }
            .filter { parseDate(it.optString("date"))?.let { d -> d == today } != false }
            .filter { !isEventOver(it, nowMinutes) }
            .sortedBy { startMinutes(it) ?: (24 * 60) }
        val upcomingDated = upcoming
            .filter { it.optString("state") != "done" }
            .mapNotNull { ev -> parseDate(ev.optString("date"))?.let { d -> ev to d } }

        val todayLine: String = if (remainingToday.isNotEmpty()) {
            val first = remainingToday.first()
            val extra = remainingToday.size - 1
            "🗓 " + itemLabel(first) + if (extra > 0) " 외 ${extra}건" else ""
        } else {
            val next = upcomingDated
                .filter { (ev, d) ->
                    val diff = ChronoUnit.DAYS.between(today, d)
                    diff > 0L || (diff == 0L && !isEventOver(ev, nowMinutes))
                }
                .sortedWith(compareBy({ it.second }, { startMinutes(it.first) ?: (24 * 60) }))
                .firstOrNull()
            if (next != null) {
                val (ev, d) = next
                val diff = ChronoUnit.DAYS.between(today, d)
                val dayWord = when (diff) {
                    0L -> "오늘"
                    1L -> "내일"
                    2L -> "모레"
                    else -> mmdd(d.toString())
                }
                val time = ev.optString("time", "")
                val timePart = if (time.isEmpty() || time == "종일") "" else time.substringBefore("~") + " "
                "🗓 다음 $dayWord $timePart${ev.optString("title", "일정")}"
            } else {
                "🗓 오늘 남은 일정 없어요"
            }
        }

        // ---- due items (settlement unpaid · projects · deadlines) ----
        val dueReminders = dueReminders(json, today)

        // ---- priority list: urgent/확인 필요 first, then due (D-3..overdue) ----
        val priorities = ArrayList<Priority>()
        val urgentArr = json.optJSONArray("urgent")
        if (urgentArr != null) {
            val urgentItems = itemsOf(urgentArr)
            val ordered = urgentItems.withIndex().sortedByDescending { (_, u) ->
                if (u.optString("level") == "high") 1 else 0
            }
            for ((idx, u) in ordered) {
                val high = u.optString("level") == "high"
                val tag = u.optString("tag", "긴급").ifBlank { "긴급" }
                val title = u.optString("title", "").ifBlank { tag }
                val detail = firstNonEmpty(u.optString("action", ""), u.optString("desc", ""))
                val id = u.optString("id").ifBlank { "urgent-$idx" }
                val icon = if (high) "⚡" else "📌"
                priorities.add(
                    Priority(
                        id = id,
                        source = "urgent",
                        tone = Tone.URGENT,
                        badge = if (high) "긴급" else "확인",
                        text = "$icon $title",
                        title = title,
                        detail = detail,
                        due = null,
                        high = high,
                        reminder = "$tag · $title"
                    )
                )
            }
        }

        val duePriorities = ArrayList<Priority>()
        for (r in dueReminders) {
            val days = ChronoUnit.DAYS.between(today, r.due)
            if (days < -30L || days > 3L) continue
            val badge = if (days < 0L) "기한 지남" else "D-$days"
            val text = "${r.icon} ${r.title}" + if (r.detail.isNotBlank()) " · ${r.detail}" else ""
            val reminder = when {
                days < 0L -> "${r.title} 기한이 지났어요!"
                days == 0L -> "오늘 ${r.title} 마감이에요!"
                days == 1L -> "내일 ${r.title} 마감이에요!"
                else -> "${mmdd(r.due.toString())} ${r.title} 마감이에요!"
            }
            duePriorities.add(
                Priority(
                    id = r.itemId,
                    source = r.source,
                    tone = Tone.WARN,
                    badge = badge,
                    text = text,
                    title = r.title,
                    detail = r.detail,
                    due = r.due,
                    high = false,
                    reminder = reminder
                )
            )
        }
        priorities.addAll(duePriorities)
        val topPriorities = priorities.take(2)
        val extraPriorityCount = (priorities.size - topPriorities.size).coerceAtLeast(0)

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

        // ---- mascot mood + speech bubble ----
        val overdueCrit = duePriorities.firstOrNull { p ->
            p.due != null && p.due.isBefore(today) && ChronoUnit.DAYS.between(p.due, today) <= 7L
        }
        val soonDue = duePriorities.firstOrNull { p ->
            p.due != null && !p.due.isBefore(today) && ChronoUnit.DAYS.between(today, p.due) <= 2L
        }
        val nextEventMinutes = remainingToday.mapNotNull { startMinutes(it) }.filter { it > nowMinutes }.minOrNull()
        val eventSoon = nextEventMinutes != null && nextEventMinutes - nowMinutes <= 60

        val mood = when {
            overdueCrit != null || soonDue != null || eventSoon -> Mood.URGENT
            now.hour in 6..17 -> Mood.DAY
            now.hour in 18..21 -> Mood.EVENING
            else -> Mood.NIGHT
        }

        val tomorrow = upcomingDated.filter { ChronoUnit.DAYS.between(today, it.second) == 1L }
        val scheduleBubble: String? = when {
            overdueCrit != null -> overdueCrit.reminder
            soonDue != null -> soonDue.reminder
            remainingToday.isNotEmpty() -> "오늘 ${itemLabel(remainingToday.first())} 있어요!"
            tomorrow.isNotEmpty() -> {
                val dayOff = tomorrow.firstOrNull { it.first.optString("title").contains("휴무") }
                if (dayOff != null) "내일 ${dayOff.first.optString("title")}예요 🎉"
                else "내일 ${tomorrow.first().first.optString("title")} 일정이 있어요!"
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
        val bubbleTone = when {
            overdueCrit != null || soonDue != null -> Tone.URGENT
            duePriorities.any { it.due != null && ChronoUnit.DAYS.between(today, it.due) in 0..3 } -> Tone.WARN
            else -> Tone.OK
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
        if (remainingToday.isNotEmpty()) {
            digest.add("📌 오늘 " + remainingToday.take(3).joinToString(" · ") { itemLabel(it) })
        }
        if (tomorrow.isNotEmpty()) {
            digest.add("➡️ 내일 " + tomorrow.take(3).joinToString(" · ") { it.first.optString("title") })
        }
        if (parcelChip.isNotEmpty()) digest.add(parcelChip)
        for (r in dueReminders) {
            val days = ChronoUnit.DAYS.between(today, r.due)
            if (days < -7L || days > 2L) continue
            // D-0/D-1 due lines are delivered by the dedicated due alarm when it is ON.
            if (suppressDueDigest && (days == 0L || days == 1L)) continue
            val tag = when {
                days < 0L -> "${-days}일 지남"
                days == 0L -> "오늘"
                days == 1L -> "D-1"
                else -> "D-2"
            }
            val detail = if (r.detail.isBlank()) "" else " " + r.detail
            digest.add("💰 ${r.title}$detail · $tag")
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
            priorities = priorities,
            topPriorities = topPriorities,
            extraPriorityCount = extraPriorityCount,
            todayLine = todayLine,
            todayRemainingCount = remainingToday.size,
            parcelLine = parcelLine,
            parcelChip = parcelChip,
            parcelCount = parcelCount,
            bubbleText = bubbleText,
            bubbleTone = bubbleTone,
            yearLabel = yearLabel,
            yearCheer = yearCheer,
            yearPermille = permille,
            yearPercent = pct,
            mood = mood,
            updatedLabel = updatedLabel,
            digestLines = digest,
            dueReminders = dueReminders
        )
    }

    /**
     * All dated obligations (`due`): settlement unpaid items with `due`, projects with
     * `due`/`deadline`, and `deadlines[]` items. Sorted by due date.
     */
    fun dueReminders(json: JSONObject, today: LocalDate): List<DueReminder> {
        val out = ArrayList<DueReminder>()
        val seen = HashSet<String>()

        fun add(itemId: String, due: LocalDate, title: String, detail: String, icon: String, source: String) {
            val id = itemId.ifBlank { title.ifBlank { source } }
            if (!seen.add("$id@$due")) return
            out.add(DueReminder(id, due, title, detail, icon, source))
        }

        // settlement unpaid items with a due date
        val settlement = json.optJSONObject("settlement")
        val buildings = settlement?.optJSONArray("buildings")
        if (buildings != null) {
            for (i in 0 until buildings.length()) {
                val b = buildings.optJSONObject(i) ?: continue
                val bLabel = b.optString("label", "").ifBlank { b.optString("id", "") }
                val bId = b.optString("id", "")
                for (item in itemsOf(b.optJSONArray("items"))) {
                    if (item.optString("state") == "paid" || item.optString("state") == "done") continue
                    val due = parseDate(item.optString("due")) ?: continue
                    val name = item.optString("name", "")
                    val amount = item.optLong("amount", 0L)
                    val amountText = if (amount > 0L) {
                        (if (item.optBoolean("approx", false)) "약 " else "") + wonMan(amount)
                    } else ""
                    val id = item.optString("id").ifBlank { "settle-$bId-${name.ifBlank { i.toString() }}" }
                    add(id, due, "$bLabel $name 입금".trim(), amountText, "🏠", "settlement")
                }
            }
        }

        // projects with a due / deadline
        val projects = json.optJSONArray("projects")
        if (projects != null) {
            for (i in 0 until projects.length()) {
                val p = projects.optJSONObject(i) ?: continue
                val rawDue = firstNonEmpty(p.optString("due", ""), p.optString("deadline", ""))
                val due = parseDate(rawDue)
                    ?: findDateToken(listOf(rawDue), today, -7L, 366L)
                    ?: continue
                val title = p.optString("title", "").ifBlank { "프로젝트" }
                val id = p.optString("id").ifBlank { "project-$i" }
                val icon = p.optString("icon", "").ifBlank { "📁" }
                add(id, due, title, p.optString("status", ""), icon, "project")
            }
        }

        // deadlines[] (future schema)
        val deadlines = json.optJSONArray("deadlines")
        if (deadlines != null) {
            for (i in 0 until deadlines.length()) {
                val d = deadlines.optJSONObject(i) ?: continue
                val due = parseDate(d.optString("due"))
                    ?: parseDate(d.optString("deadline"))
                    ?: parseDate(d.optString("date"))
                    ?: findDateToken(
                        listOf(d.optString("due", ""), d.optString("desc", ""), d.optString("memo", "")),
                        today, -7L, 366L
                    )
                    ?: continue
                val title = d.optString("title", "").ifBlank { "기한" }
                val detail = firstNonEmpty(d.optString("memo", ""), d.optString("desc", ""))
                val id = d.optString("id").ifBlank { "deadline-$i" }
                val icon = d.optString("icon", "").ifBlank { "⏰" }
                add(id, due, title, detail, icon, "deadline")
            }
        }

        return out.sortedWith(compareBy({ it.due }, { it.title }, { it.itemId }))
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

    /** True when the event's end time (last HH:MM in `time`) has already passed. */
    private fun isEventOver(item: JSONObject, nowMinutes: Int): Boolean {
        val time = item.optString("time", "").trim()
        if (time.isEmpty() || time == "종일") return false
        val matches = Regex("(\\d{1,2}):(\\d{2})").findAll(time).toList()
        if (matches.isEmpty()) return false
        val end = matches.last()
        val endMinutes = end.groupValues[1].toInt() * 60 + end.groupValues[2].toInt()
        return nowMinutes > endMinutes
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
