package com.wangzan101.mika.core.duty

import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.core.trigger.TriggerSource

/**
 * 个人助手上的一行长期意图。提议不会变成计划。
 * 只有人保存之后才有一条关着的计划。这一行自己不发消息、不搜索。
 */
data class IntentProposal(val text: String)

object IntentPlans {
    fun propose(text: String): IntentProposal? {
        val clean = text.trim()
        if (clean.isEmpty()) return null
        return IntentProposal(clean)
    }

    fun asDisabledPlan(proposal: IntentProposal, threadId: String, nowMs: Long, id: String): TriggerDefinition =
        TriggerDefinition(
            id = id,
            threadId = threadId,
            goal = proposal.text,
            nextAtMs = nowMs + DAY_MS,
            enabled = false,
            source = TriggerSource.User,
        )

    private const val DAY_MS = 24 * 60 * 60_000L
}

/** 三样里先写一条。都好时没有原因。 */
enum class HealthReason { AccessibilityUnbound, BatteryRestricted, AssistantNotRunning }

fun healthReason(a11yBound: Boolean, batteryUnrestricted: Boolean, assistantRunning: Boolean): HealthReason? = when {
    !a11yBound -> HealthReason.AccessibilityUnbound
    !batteryUnrestricted -> HealthReason.BatteryRestricted
    !assistantRunning -> HealthReason.AssistantNotRunning
    else -> null
}
