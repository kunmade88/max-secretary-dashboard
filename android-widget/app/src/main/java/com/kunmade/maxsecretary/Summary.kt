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
 * Turns the dashboard data.json into the ☀️ 오늘 브리핑 rows for the widget and the app.
 *
 * v1.1: dated items + mascot bubble + Year Progress + weather.
 * v1.2: active parcels get their own dedicated slot.
 * v1.3: unified 3 status tones (OK / WARN / URGENT, same tokens as the web dashboard);
 *   priority rows = urgent + due (D-3..overdue), top 2 + "+N건"; today schedule line;
 *   due items feed the D-1 evening / D-day morning local alarms (see [DueAlarmLogic]).
 * v1.5: the briefing list is built 1:1 with the web dashboard ☀️ 오늘 브리핑 card:
 *   1) urgent (high first) → 2) due within D-3 / overdue → 3) today's remaining schedule
 *   → 4) active parcel 1 line. Each row carries a stable key (same rule as the web
 *   localStorage dismiss keys) so rows the user dismissed ("한눈에" × button) are hidden
 *   from both the widget and the app, and removed from the due-date alarms too:
 *     urgent:<id|title>
 *     due:<settlement|projects|deadlines>:<id>:<due>
 *     cal:<date>:<evId|time:title>
 *     parcel:<id>
 */
object Summary {
    val KST: ZoneId = ZoneId.of("Asia/Seoul")

    enum class Mood { DAY, EVENING, NIGHT, URGENT }

    /** The only 3 status tones: ok (green) · warn (amber) · urgent (red). */
    enum class Tone { OK, WARN, URGENT }

    /** One row of the priority block ("긴급·확인 필요" → "마감 임박"). */
    data class Priority(
        val id: String,
        val key: String = "",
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
    ) {
        /** Stable brief key shared with the web dashboard: due:<source>:<id>:<due>. */
        val key: String get() = dueKey(source, itemId, due)
    }

    /** One row of the ☀️ 오늘 브리핑 list (app screen 1:1 with the web; widget slots). */
    data class BriefItem(
        val key: String,
        val kind: String, // "urgent" | "due" | "cal" | "parcel" | "none"
        val tone: Tone,
        val soft: Boolean = false,
        val icon: String,
        val title: String,
        val sub: String = "",
        val badge: String = ""
    ) {
        /** One-line widget text: "⚡ Android 새 로그인 · Mac 로그인 보안 알림". */
        val lineText: String get() = if (icon.isBlank()) title else "$icon $title"
    }

    data class Result(
        val weatherLine: String,
        val shortWeather: String,
        /** urgent + due items (dismissed excluded), sorted urgent → due date ascending. */
        val priorities: List<Priority>,
        /** the first two priorities shown in the large rows. */
        val topPriorities: List<Priority>,
        /** how many priorities are folded behind "+N건". */
        val extraPriorityCount: Int,
        /** "🗓 경제공부" (widget today slot text). */
        val todayLine: String,
        val todayRemainingCount: Int,
        /** "📦 Temu ~01/10 도착 예정" (\" 외 N건\" when more) — empty when no active parcel. */
        val parcelLine: String,
        /** "📦 진행 중 택배 · Temu ~01/10 도착 예정" for chips — empty when none. */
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
        /** due reminders that are NOT dismissed (feeds the due-date alarms). */
        val dueReminders: List<DueReminder>,

        // ---- v1.5 ☀️ 오늘 브리핑 rows (web 1:1) ----
        /** visible brief rows in web order: urgent → due → today → parcel (incl. none placeholder). */
        val briefItems: List<BriefItem>,
        /** rows present in data but dismissed by the user (for the "제외한 항목" restore list). */
        val dismissedBriefItems: List<BriefItem>,
        /** every brief key currently present in data (used to prune stale dismissed keys). */
        val liveBriefKeys: Set<String>,
        /** widget slot 1: first visible today row / next upcoming / none placeholder. */
        val todayRow: BriefItem,
        /** widget slot 2: active parcel row — null when none or dismissed. */
        val parcelRow: BriefItem?,
        val yearShort: String,
        val yearPctLabel: String,
        /** "19:24" (data updated time) for the slim widget footer. */
        val updatedHm: String
    )

    // ---- stable brief keys (same rule as the web dashboard briefDismissed) ----

    fun urgentKey(u: JSONObject, idx: Int): String {
        val id = u.optString("id").ifBlank { u.optString("title") }.ifBlank { "urgent-$idx" }
        return "urgent:$id"
    }

    fun dueKey(source: String, id: String, due: LocalDate): String = "due:$source:$id:$due"

    fun calKey(ev: JSONObject, fallbackDate: LocalDate): String {
        val date = ev.optString("date").ifBlank { fallbackDate.toString() }.take(10)
        val idPart = ev.optString("id").ifBlank { ev.optString("time") + ":" + ev.optString("title") }
        return "cal:$date:$idPart"
    }

    fun parcelKeyOf(p: JSONObject): String {
        val id = p.optString("id").ifBlank { p.optString("title") }.ifBlank { "parcel" }
        return "parcel:$id"
    }

    fun fromJson(
        json: JSONObject,
        now: ZonedDateTime = ZonedDateTime.now(KST),
        syncedAtMillis: Long = 0L,
        suppressDueDigest: Boolean = false,
        dismissed: Set<String> = emptySet()
    ): Result {
        val today = now.toLocalDate()
        val nowMinutes = now.hour * 60 + now.minute

        val weather = json.optJSONObject("weather")
        val weatherLine = buildWeather(weather)
        val shortWeather = buildShortWeather(weather)

        val visibleItems = ArrayList<BriefItem>()
        val dismissedItems = ArrayList<BriefItem>()
        val liveKeys = LinkedHashSet<String>()
        val priorities = ArrayList<Priority>()

        // ---- 1) urgent (high first) — red ----
        val urgentArr = json.optJSONArray("urgent")
        val urgentHighVisible = ArrayList<String>()
        if (urgentArr != null) {
            val urgentItems = itemsOf(urgentArr)
            val ordered = urgentItems.withIndex().sortedByDescending { (_, u) ->
                if (u.optString("level") == "high") 1 else 0
            }
            for ((idx, u) in ordered) {
                val high = u.optString("level") == "high"
                val tag = u.optString("tag", "긴급").ifBlank { "긴급" }
                val title = u.optString("title", "").ifBlank { tag }
                val action = firstNonEmpty(u.optString("action", ""), u.optString("desc", ""))
                val id = u.optString("id").ifBlank { "urgent-$idx" }
                val key = urgentKey(u, idx)
                val icon = if (high) "⚡" else "📌"
                val badge = if (high) "긴급" else "확인"
                val sub = listOf(tag, action).filter { it.isNotBlank() }.joinToString(" · ")
                val item = BriefItem(
                    key = key,
                    kind = "urgent",
                    tone = Tone.URGENT,
                    soft = !high,
                    icon = icon,
                    title = title,
                    sub = sub,
                    badge = badge
                )
                liveKeys.add(key)
                if (key in dismissed) {
                    dismissedItems.add(item)
                    continue
                }
                visibleItems.add(item)
                if (high) urgentHighVisible.add(title)
                priorities.add(
                    Priority(
                        id = id,
                        key = key,
                        source = "urgent",
                        tone = Tone.URGENT,
                        badge = badge,
                        text = "$icon $title",
                        title = title,
                        detail = action,
                        due = null,
                        high = high,
                        reminder = "$tag · $title"
                    )
                )
            }
        }

        // ---- calendar (today remaining / next upcoming) ----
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
        val remainingTodayAll = todaySource
            .filter { it.optString("state") != "done" }
            .filter { parseDate(it.optString("date"))?.let { d -> d == today } != false }
            .filter { !isEventOver(it, nowMinutes) }
            .sortedBy { startMinutes(it) ?: (24 * 60) }
        val upcomingDated = upcoming
            .filter { it.optString("state") != "done" }
            .mapNotNull { ev -> parseDate(ev.optString("date"))?.let { d -> ev to d } }
            .filter { (ev, d) ->
                val diff = ChronoUnit.DAYS.between(today, d)
                diff > 0L || (diff == 0L && !isEventOver(ev, nowMinutes))
            }
            .sortedWith(compareBy({ it.second }, { startMinutes(it.first) ?: (24 * 60) }))

        val calTodayVisible = ArrayList<BriefItem>()
        val calTodayDismissed = ArrayList<BriefItem>()
        for (ev in remainingTodayAll) {
            val key = calKey(ev, today)
            liveKeys.add(key)
            val item = calendarBriefItem(ev, today, "오늘 일정", Tone.OK)
            if (key in dismissed) calTodayDismissed.add(item) else calTodayVisible.add(item)
        }
        val calUpcomingDismissed = ArrayList<BriefItem>()
        for ((ev, _) in upcomingDated) {
            val key = calKey(ev, today)
            liveKeys.add(key)
            if (key in dismissed) calUpcomingDismissed.add(calendarBriefItem(ev, today, "다음 일정", Tone.OK))
        }
        // "다음 예정" fallback only when today truly has no remaining event (not when the
        // user dismissed today's rows — then the slot shows the calm "오늘 남은 일정이 없어요").
        val nextEv = if (remainingTodayAll.isEmpty()) {
            upcomingDated.firstOrNull { (ev, _) -> calKey(ev, today) !in dismissed }
        } else null
        var nextRow: BriefItem? = null
        if (nextEv != null) {
            val (ev, d) = nextEv
            val diff = ChronoUnit.DAYS.between(today, d)
            val dayWord = when (diff) {
                0L -> "오늘"
                1L -> "내일"
                2L -> "모레"
                else -> mmdd(d.toString())
            }
            val time = ev.optString("time", "")
            val timePart = if (time.isEmpty() || time == "종일") "" else time.substringBefore("~") + " "
            val title = ev.optString("title", "일정").ifBlank { "일정" }
            nextRow = BriefItem(
                key = calKey(ev, today),
                kind = "cal",
                tone = Tone.OK,
                soft = false,
                icon = "🗓",
                title = "다음 $dayWord $timePart$title",
                sub = "다음 일정",
                badge = mmdd(d.toString())
            )
        }
        val noneRow = BriefItem(
            key = "",
            kind = "none",
            tone = Tone.OK,
            soft = false,
            icon = "🗓",
            title = "오늘 남은 일정이 없어요",
            sub = "",
            badge = ""
        )
        val todayRow: BriefItem = when {
            calTodayVisible.isNotEmpty() -> {
                val first = calTodayVisible.first()
                if (calTodayVisible.size > 1) first.copy(title = first.title + " 외 ${calTodayVisible.size - 1}건") else first
            }
            nextRow != null -> nextRow
            else -> noneRow
        }
        val todayLine = todayRow.lineText

        // ---- due items (settlement unpaid · projects · deadlines) ----
        val allReminders = allDueReminders(json, today)
        val visibleReminders = ArrayList<DueReminder>()
        val duePriorities = ArrayList<Priority>()
        for (r in allReminders) {
            val days = ChronoUnit.DAYS.between(today, r.due)
            if (days < -30L || days > 3L) continue
            val key = r.key
            val badge = if (days < 0L) "기한 지남" else "D-$days"
            liveKeys.add(key)
            val item = BriefItem(
                key = key,
                kind = "due",
                tone = Tone.WARN,
                soft = false,
                icon = r.icon,
                title = r.title,
                sub = r.detail,
                badge = badge
            )
            if (key in dismissed) {
                dismissedItems.add(item)
                continue
            }
            visibleItems.add(item)
            visibleReminders.add(r)
            val reminder = when {
                days < 0L -> "${r.title} 기한이 지났어요!"
                days == 0L -> "오늘 ${r.title} 마감이에요!"
                days == 1L -> "내일 ${r.title} 마감이에요!"
                else -> "${mmdd(r.due.toString())} ${r.title} 마감이에요!"
            }
            duePriorities.add(
                Priority(
                    id = r.itemId,
                    key = key,
                    source = r.source,
                    tone = Tone.WARN,
                    badge = badge,
                    text = "${r.icon} ${r.title}",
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

        // calendar rows come after due rows in the web brief order
        if (calTodayVisible.isNotEmpty()) {
            visibleItems.addAll(calTodayVisible)
        } else if (nextRow != null) {
            visibleItems.add(nextRow)
        } else {
            visibleItems.add(noneRow)
        }
        dismissedItems.addAll(calTodayDismissed)
        val seenCalKeys = calTodayDismissed.map { it.key }.toSet()
        for (it in calUpcomingDismissed) if (it.key !in seenCalKeys) dismissedItems.add(it)

        // ---- 4) active parcels: slim row, hidden when none ----
        val activeParcels = ArrayList<Pair<JSONObject, LocalDate?>>()
        val parcelArr = json.optJSONArray("parcels")
        if (parcelArr != null) {
            for (i in 0 until parcelArr.length()) {
                val p = parcelArr.optJSONObject(i) ?: continue
                if (p.optString("state") == "active") activeParcels.add(p to parseDate(p.optString("eta")))
            }
        }
        // earliest ETA first; parcels without an ETA go last
        val sortedActive = activeParcels.sortedWith(
            compareBy({ it.second ?: LocalDate.MAX }, { it.first.optString("title") })
        )
        val visibleActive = ArrayList<Pair<JSONObject, LocalDate?>>()
        val dismissedActive = ArrayList<Pair<JSONObject, LocalDate?>>()
        for (entry in sortedActive) {
            val key = parcelKeyOf(entry.first)
            liveKeys.add(key)
            if (key in dismissed) dismissedActive.add(entry) else visibleActive.add(entry)
        }

        val parcelRow: BriefItem? = if (visibleActive.isEmpty()) null else {
            val (p, eta) = visibleActive.first()
            val count = visibleActive.size
            val pTitle = p.optString("title").ifBlank { "배송" }
            val badge = if (eta != null) "~${mmdd(eta.toString())}" else "배송 중"
            val sub = listOf(
                firstNonEmpty(p.optString("badge", ""), p.optString("status", "")),
                p.optString("carrier", ""),
                if (eta != null) "도착 " + mmdd(eta.toString()) else ""
            ).filter { it.isNotBlank() }.joinToString(" · ")
            BriefItem(
                key = parcelKeyOf(p),
                kind = "parcel",
                tone = Tone.OK,
                soft = false,
                icon = "📦",
                title = "진행 중 택배 ${count}건 · $pTitle",
                sub = sub,
                badge = badge
            )
        }
        if (parcelRow != null) visibleItems.add(parcelRow)
        for ((p, eta) in dismissedActive) {
            val pTitle = p.optString("title").ifBlank { "배송" }
            dismissedItems.add(
                BriefItem(
                    key = parcelKeyOf(p),
                    kind = "parcel",
                    tone = Tone.OK,
                    soft = false,
                    icon = "📦",
                    title = "진행 중 택배 · $pTitle",
                    sub = "",
                    badge = if (eta != null) "~${mmdd(eta.toString())}" else "배송 중"
                )
            )
        }

        val parcelText: String = if (visibleActive.isEmpty()) "" else {
            val (p, eta) = visibleActive.first()
            val name = parcelName(p.optString("title")).ifEmpty { "택배" }
            val head = if (eta != null) "$name ~${mmdd(eta.toString())} 도착 예정" else "$name 배송 중"
            val extra = visibleActive.size - 1
            if (extra > 0) "$head 외 ${extra}건" else head
        }
        val parcelLine = if (parcelText.isEmpty()) "" else "📦 $parcelText"
        val parcelChip = if (parcelText.isEmpty()) "" else "📦 진행 중 택배 · $parcelText"
        val parcelCount = visibleActive.size

        // ---- mascot mood + speech bubble ----
        val overdueCrit = duePriorities.firstOrNull { p ->
            p.due != null && p.due.isBefore(today) && ChronoUnit.DAYS.between(p.due, today) <= 7L
        }
        val soonDue = duePriorities.firstOrNull { p ->
            p.due != null && !p.due.isBefore(today) && ChronoUnit.DAYS.between(today, p.due) <= 2L
        }
        val nextEventMinutes = remainingTodayAll.mapNotNull { startMinutes(it) }
            .filter { it > nowMinutes }.minOrNull()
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
            remainingTodayAll.isNotEmpty() -> "오늘 ${itemLabel(remainingTodayAll.first())} 있어요!"
            tomorrow.isNotEmpty() -> {
                val dayOff = tomorrow.firstOrNull { it.first.optString("title").contains("휴무") }
                if (dayOff != null) "내일 ${dayOff.first.optString("title")}예요 🎉"
                else "내일 ${tomorrow.first().first.optString("title")} 일정이 있어요!"
            }
            else -> null
        }
        // bubble is hidden in the widget; keep it one short line for the app screen
        val bubbleText = when {
            scheduleBubble != null -> scheduleBubble
            parcelLine.isNotEmpty() -> "택배 오고 있어요!"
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
        val yearShort = now.year.toString()
        val yearPctLabel = String.format(Locale.US, "%.1f%%", pct)

        // ---- footer: data updated time ----
        val updated = json.optString("updated_at", "")
        val hm = Regex("(\\d{1,2}:\\d{2})").find(updated)?.groupValues?.get(1)
        val updatedHm: String = when {
            hm != null -> hm
            syncedAtMillis > 0L -> DateTimeFormatter.ofPattern("HH:mm").withZone(KST).format(Instant.ofEpochMilli(syncedAtMillis))
            else -> "—"
        }
        val updatedLabel = "최종 갱신 $updatedHm"

        // ---- daily digest for the local alarm ----
        val digest = ArrayList<String>()
        if (remainingTodayAll.isNotEmpty()) {
            digest.add("📌 오늘 " + remainingTodayAll.take(3).joinToString(" · ") { itemLabel(it) })
        }
        if (tomorrow.isNotEmpty()) {
            digest.add("➡️ 내일 " + tomorrow.take(3).joinToString(" · ") { it.first.optString("title") })
        }
        if (parcelChip.isNotEmpty()) digest.add(parcelChip)
        for (r in visibleReminders) {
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
        for (t in urgentHighVisible) {
            digest.add("🚨 긴급 · $t")
        }

        return Result(
            weatherLine = weatherLine,
            shortWeather = shortWeather,
            priorities = priorities,
            topPriorities = topPriorities,
            extraPriorityCount = extraPriorityCount,
            todayLine = todayLine,
            todayRemainingCount = calTodayVisible.size,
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
            dueReminders = visibleReminders,
            briefItems = visibleItems,
            dismissedBriefItems = dismissedItems,
            liveBriefKeys = liveKeys,
            todayRow = todayRow,
            parcelRow = parcelRow,
            yearShort = yearShort,
            yearPctLabel = yearPctLabel,
            updatedHm = updatedHm
        )
    }

    /** Brief row for one calendar event ("🗓 경제공부" · badge "22:00" · sub "오늘 일정"). */
    private fun calendarBriefItem(ev: JSONObject, fallbackDate: LocalDate, subLabel: String, tone: Tone): BriefItem {
        val title = ev.optString("title", "일정").ifBlank { "일정" }
        val tm = ev.optString("time", "").trim()
        val badge = if (tm.isNotEmpty() && tm != "종일") tm.substringBefore("~").trim() else tm.ifBlank { "오늘" }
        val sub = listOf(subLabel, ev.optString("note", "")).filter { it.isNotBlank() }.joinToString(" · ")
        return BriefItem(
            key = calKey(ev, fallbackDate),
            kind = "cal",
            tone = tone,
            soft = false,
            icon = "🗓",
            title = title,
            sub = sub,
            badge = badge
        )
    }

    /**
     * Due reminders that are NOT dismissed. `dismissed` uses the same stable keys as the
     * web brief (`due:<source>:<id>:<due>`), so a row the user excluded in the app is also
     * removed from the D-1 evening / D-day morning alarms.
     */
    fun dueReminders(
        json: JSONObject,
        today: LocalDate,
        dismissed: Set<String> = emptySet()
    ): List<DueReminder> = allDueReminders(json, today).filter { it.key !in dismissed }

    /**
     * All dated obligations (`due`): settlement unpaid items with `due`, projects with
     * `due`/`deadline`, and `deadlines[]` items. Sorted by due date.
     */
    fun allDueReminders(json: JSONObject, today: LocalDate): List<DueReminder> {
        val out = ArrayList<DueReminder>()
        val seen = HashSet<String>()

        fun add(itemId: String, due: LocalDate, title: String, detail: String, icon: String, source: String) {
            val id = itemId.ifBlank { title.ifBlank { source } }
            if (!seen.add("$source:$id@$due")) return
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
                add(id, due, title, p.optString("status", ""), icon, "projects")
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
                val id = d.optString("id").ifBlank { d.optString("title") }.ifBlank { "deadline-$i" }
                val icon = d.optString("icon", "").ifBlank { "⏰" }
                add(id, due, title, detail, icon, "deadlines")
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

    /** One compact header line for the widget: "2° 흐림 · 보통". */
    private fun buildShortWeather(w: JSONObject?): String {
        if (w == null) return "날씨 —"
        val temp = w.optInt("now_c", 0)
        val cond = weatherKo(w.optString("condition", ""))
        val air = w.optString("air", "")
        val sb = StringBuilder("$temp°")
        if (cond.isNotEmpty()) sb.append(" $cond")
        if (air.isNotEmpty()) sb.append(" · $air")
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
