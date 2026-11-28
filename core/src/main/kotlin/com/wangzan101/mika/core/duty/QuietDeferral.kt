package com.wangzan101.mika.core.duty

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * 免打扰打开时，到点的模型计划先不启动。这一段结束时补一次，不把错过的每一档都补上。
 * 固定提醒和人亲手点的「立即执行」不进这里。默认由调用方在开关关闭时不来问。
 */
object QuietDeferral {
    const val REASON = "quiet_hours"

    /** 此刻若在打开的区间里，返回这段区间结束的时刻；否则为 null。开始和结束相同表示从不安静。 */
    fun endMs(nowMs: Long, zone: ZoneId, start: LocalTime, end: LocalTime, enabled: Boolean): Long? {
        if (!enabled || start == end) return null
        val zoned = Instant.ofEpochMilli(nowMs).atZone(zone)
        val minutes = zoned.hour * 60 + zoned.minute
        val startMin = start.hour * 60 + start.minute
        val endMin = end.hour * 60 + end.minute
        val quiet = if (startMin < endMin) minutes in startMin until endMin else minutes >= startMin || minutes < endMin
        if (!quiet) return null
        val date = zoned.toLocalDate()
        val endToday = date.atTime(end).atZone(zone).toInstant().toEpochMilli()
        return if (startMin < endMin || minutes < endMin) endToday
        else date.plusDays(1).atTime(end).atZone(zone).toInstant().toEpochMilli()
    }
}

/** 每个计划最多欠一次补跑。重复记入不会变成两次。 */
class OwedRuns {
    private val ids = linkedSetOf<String>()

    fun owe(id: String) {
        if (id.isNotBlank()) ids += id
    }

    fun snapshot(): Set<String> = ids.toSet()

    fun take(): Set<String> {
        val owed = ids.toSet()
        ids.clear()
        return owed
    }

    fun load(saved: Set<String>) {
        ids.clear()
        ids += saved.filter { it.isNotBlank() }
    }
}

sealed interface PlanAction {
    data object Run : PlanAction
    data object SkipFuse : PlanAction
    data class Defer(val untilMs: Long) : PlanAction
}

/**
 * 自动到点的模型计划。固定提醒和人手点的立即执行由调用方直接跑，不要拿来问 [forArrival]。
 */
class PlanGate(
    private val fuseBlocks: () -> Boolean,
    private val quietEndMs: (nowMs: Long) -> Long?,
) {
    fun forArrival(reminder: Boolean, handTap: Boolean, nowMs: Long): PlanAction {
        if (reminder || handTap) return PlanAction.Run
        if (fuseBlocks()) return PlanAction.SkipFuse
        val until = quietEndMs(nowMs) ?: return PlanAction.Run
        return PlanAction.Defer(until)
    }
}
