package com.jondude.clearsight.brain

import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

@Serializable
data class CalEvent(val title: String, val begin: Long, val end: Long, val location: String = "")

/** Works out which mode you're in. A mode you pick by hand sticks until you pick Auto again. */
object ModeEngine {
    private const val MEETING_LEAD = 5 * 60_000L

    fun current(now: Long, zone: ZoneId, events: List<CalEvent>, manual: Mode?): Mode {
        manual?.let { return it }
        if (meetingNow(now, events) != null) return Mode.MEETING
        val t = Instant.ofEpochMilli(now).atZone(zone)
        val weekday = t.dayOfWeek != DayOfWeek.SATURDAY && t.dayOfWeek != DayOfWeek.SUNDAY
        return if (weekday && t.hour in 8 until 17) Mode.DESK else Mode.HOME
    }

    /** The meeting you're in, or one starting within five minutes. */
    fun meetingNow(now: Long, events: List<CalEvent>): CalEvent? =
        events.firstOrNull { now >= it.begin - MEETING_LEAD && now < it.end }

    fun next(now: Long, events: List<CalEvent>): CalEvent? =
        events.filter { it.end > now }.minByOrNull { it.begin }

    /** "in 1h 42m", "in 4m", "now". */
    fun until(now: Long, begin: Long): String {
        val mins = ((begin - now) / 60_000L).toInt()
        return when {
            mins <= 0 -> "now"
            mins < 60 -> "in ${mins}m"
            else -> "in ${mins / 60}h ${mins % 60}m"
        }
    }
}
