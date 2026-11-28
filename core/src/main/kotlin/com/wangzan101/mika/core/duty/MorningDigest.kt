package com.wangzan101.mika.core.duty

import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.core.trigger.TriggerSource
import com.wangzan101.mika.core.trigger.nextCalendarAt
import java.time.ZoneId

/** 早晨安排读到的一条日程。时刻用这次读到的原文，通知只从这些字段里写。 */
data class CalendarEvent(
    val title: String,
    val start: String,
    val end: String,
    val allDay: Boolean,
    val location: String,
    val calendar: String,
)

data class MorningSnapshot(
    val day: String,
    val events: List<CalendarEvent>,
    val nextAlarm: String?,
)

sealed interface MorningOutcome {
    val snapshot: MorningSnapshot

    data class Quiet(override val snapshot: MorningSnapshot) : MorningOutcome
    data class Notify(override val snapshot: MorningSnapshot, val text: String) : MorningOutcome
    data class Unverified(override val snapshot: MorningSnapshot) : MorningOutcome
}

/**
 * 和上次相比没有变化就不通知。第一次没有对照，只记下快照，也不通知。
 * 正文里的时刻必须能在这次的日历或闹钟原文里找到，对不上就不通知。
 */
object MorningDigest {
    private val CLOCK = Regex("\\b\\d{1,2}:\\d{2}\\b")

    fun evidence(snapshot: MorningSnapshot): String = buildString {
        append(snapshot.day)
        snapshot.events.forEach { event ->
            append('\n').append(event.title)
            append(' ').append(event.start)
            if (!event.allDay) append('-').append(event.end)
            if (event.location.isNotBlank()) append(' ').append(event.location)
            if (event.calendar.isNotBlank()) append(' ').append(event.calendar)
        }
        append("\nnext alarm ").append(snapshot.nextAlarm ?: "none")
    }

    fun notice(snapshot: MorningSnapshot): String = evidence(snapshot)

    fun timesGrounded(text: String, evidence: String): Boolean =
        CLOCK.findAll(text).all { it.value in evidence }

    fun decide(previous: MorningSnapshot?, current: MorningSnapshot): MorningOutcome {
        if (previous == null || previous == current) return MorningOutcome.Quiet(current)
        val text = notice(current)
        return if (timesGrounded(text, evidence(current))) MorningOutcome.Notify(current, text)
        else MorningOutcome.Unverified(current)
    }
}

/** 安装后关闭的工作日 8:00。用户删掉之后不要再装回来。跑的时候不进通用模型。 */
object MorningPlan {
    const val ID = "duty:morning"
    const val THREAD = "duty-morning"
    const val TIME = "08:00"
    val WEEKDAYS = listOf(1, 2, 3, 4, 5)
    const val UNVERIFIED = "could_not_verify"

    fun seed(threadId: String, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): TriggerDefinition {
        val zoneId = zone.id
        return TriggerDefinition(
            id = ID,
            threadId = threadId,
            goal = "Read today's calendar and the next alarm. Stay quiet when nothing changed.",
            nextAtMs = nextCalendarAt(TIME, zoneId, WEEKDAYS, nowMs),
            enabled = false,
            calendarTime = TIME,
            calendarZone = zoneId,
            calendarDays = WEEKDAYS,
            source = TriggerSource.User,
        )
    }
}
