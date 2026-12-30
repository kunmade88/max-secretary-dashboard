package com.kunmade.maxsecretary

import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * Pure scheduling logic for the due-date alarms (no Android dependencies so it can be
 * unit-tested on the JVM):
 *
 *  - D-1 evening (19:00 KST): one pre-notification
 *  - D-day morning (configured alarm time, default 08:30 KST): one notification
 *
 * No more than these two per item. Each notification is recorded with the
 * SharedPreferences key `itemId + ":" + phase + ":" + dueDate` so it is never sent twice.
 */
object DueAlarmLogic {
    const val EVENING_HOUR = 19
    const val EVENING_MINUTE = 0
    const val PHASE_EVENING = "evening"
    const val PHASE_MORNING = "morning"

    data class Trigger(
        val key: String,
        val phase: String,
        val at: ZonedDateTime,
        val due: java.time.LocalDate,
        val reminder: Summary.DueReminder
    )

    fun key(itemId: String, phase: String, due: java.time.LocalDate): String = "$itemId:$phase:$due"

    /** The two trigger times for one due reminder. */
    fun triggersFor(r: Summary.DueReminder, morningHour: Int, morningMinute: Int): List<Trigger> {
        val eve = r.due.minusDays(1)
            .atTime(LocalTime.of(EVENING_HOUR, EVENING_MINUTE))
            .atZone(Summary.KST)
        val morn = r.due
            .atTime(morningHour.coerceIn(0, 23), morningMinute.coerceIn(0, 59))
            .atZone(Summary.KST)
        return listOf(
            Trigger(key(r.itemId, PHASE_EVENING, r.due), PHASE_EVENING, eve, r.due, r),
            Trigger(key(r.itemId, PHASE_MORNING, r.due), PHASE_MORNING, morn, r.due, r)
        )
    }

    /**
     * Triggers whose notification window contains [now] and that were not sent yet.
     * Evening window: [D-1 19:00, D 00:00). Morning window: [D alarmTime, D+1 00:00).
     */
    fun dueNow(
        reminders: List<Summary.DueReminder>,
        now: ZonedDateTime,
        morningHour: Int,
        morningMinute: Int,
        sentKeys: Set<String>
    ): List<Trigger> {
        val out = ArrayList<Trigger>()
        val sorted = reminders.sortedWith(compareBy({ it.due }, { it.title }, { it.itemId }))
        for (r in sorted) {
            for (t in triggersFor(r, morningHour, morningMinute)) {
                if (t.key in sentKeys) continue
                val end = if (t.phase == PHASE_EVENING) {
                    t.due.atStartOfDay(Summary.KST)
                } else {
                    t.due.plusDays(1).atStartOfDay(Summary.KST)
                }
                if (!now.isBefore(t.at) && now.isBefore(end)) out.add(t)
            }
        }
        return out
    }

    /** Next trigger strictly after [now] that has not been sent yet. */
    fun nextTrigger(
        reminders: List<Summary.DueReminder>,
        now: ZonedDateTime,
        morningHour: Int,
        morningMinute: Int,
        sentKeys: Set<String>
    ): Trigger? {
        var best: Trigger? = null
        for (r in reminders) {
            for (t in triggersFor(r, morningHour, morningMinute)) {
                if (t.key in sentKeys) continue
                if (!t.at.isAfter(now)) continue
                if (best == null || t.at.isBefore(best.at)) best = t
            }
        }
        return best
    }

    /** Drops keys whose due date is older than 7 days so SharedPreferences stays small. */
    fun prune(sentKeys: Set<String>, today: java.time.LocalDate): Set<String> {
        val cutoff = today.minusDays(7)
        return sentKeys.filter { k ->
            val d = k.substringAfterLast(':').let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
            d == null || !d.isBefore(cutoff)
        }.toSet()
    }

    fun titleFor(t: Trigger): String = when (t.phase) {
        PHASE_EVENING -> "내일 마감 · ${t.reminder.title}"
        else -> "오늘 마감 · ${t.reminder.title}"
    }

    fun bodyFor(t: Trigger): String {
        val date = Summary.mmdd(t.due.toString())
        val head = when (t.phase) {
            PHASE_EVENING -> "내일($date) ${t.reminder.title} 마감이에요! 미리 준비해 두세요."
            else -> "오늘($date) ${t.reminder.title} 마감이에요!"
        }
        return if (t.reminder.detail.isBlank()) head else "$head\n${t.reminder.detail}"
    }
}
