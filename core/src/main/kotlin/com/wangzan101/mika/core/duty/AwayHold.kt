package com.wangzan101.mika.core.duty

import com.wangzan101.mika.core.safety.gate.IrrevAction
import java.util.UUID

/** 允许在人不在时直接发送的对象：包名，加上标题栏里出现的名字。 */
data class SendAllow(val packageName: String, val target: String)

/** 这个包不许做的那几项。命中就直接拒绝，不留稿。 */
data class PackageBan(
    val packageName: String,
    val send: Boolean = false,
    val delete: Boolean = false,
    val pay: Boolean = false,
)

data class DutyRules(
    val allow: List<SendAllow> = emptyList(),
    val bans: List<PackageBan> = emptyList(),
) {
    fun bans(packageName: String?, action: IrrevAction): Boolean {
        if (packageName.isNullOrBlank()) return false
        return bans.any { ban ->
            ban.packageName == packageName && when (action) {
                IrrevAction.send -> ban.send
                IrrevAction.delete -> ban.delete
                IrrevAction.pay, IrrevAction.order -> ban.pay
                else -> false
            }
        }
    }

    /** 标题栏里看得到这个名字，并且包名对得上。空名单对不上任何发送。 */
    fun allowsSend(packageName: String?, titleShows: (String) -> Boolean): Boolean =
        allow.any { it.packageName == packageName && it.target.trim().length >= 2 && titleShows(it.target.trim()) }
}

enum class HoldAction { Send, Delete }

enum class HoldState { Pending, Approved, Denied, Used }

data class HoldCard(
    val askId: String,
    val action: HoldAction,
    val packageName: String?,
    val title: String,
    val body: String,
    val createdMs: Long,
    val state: HoldState,
)

sealed interface HoldAnswer {
    data object Ok : HoldAnswer
    data object Unknown : HoldAnswer
    data object AlreadyAnswered : HoldAnswer
    data object Expired : HoldAnswer
}

/**
 * 发送或删除的留稿。同意只够紧接着的那一个对得上的动作，而且只用一次。
 * 付款和下单不会出现在这里。过期的未答卡片按拒绝处理。
 */
class HoldBoard(
    private val ttlMs: Long = TTL_MS,
    private val ids: () -> String = { UUID.randomUUID().toString() },
    private val onChange: () -> Unit = {},
) {
    private val cards = linkedMapOf<String, HoldCard>()
    private val lock = Any()

    fun snapshot(): List<HoldCard> = synchronized(lock) { cards.values.toList() }

    fun pending(): List<HoldCard> = synchronized(lock) { cards.values.filter { it.state == HoldState.Pending } }

    /** 从磁盘装回。不触发 [onChange]，避免刚读出来又写一遍。 */
    fun replace(saved: List<HoldCard>) = synchronized(lock) {
        cards.clear()
        saved.forEach { cards[it.askId] = it }
    }

    fun open(action: HoldAction, packageName: String?, title: String, body: String, nowMs: Long): HoldCard = synchronized(lock) {
        val card = HoldCard(ids(), action, packageName, title, body, nowMs, HoldState.Pending)
        cards[card.askId] = card
        onChange()
        card
    }

    fun answer(askId: String, agree: Boolean, nowMs: Long): HoldAnswer = synchronized(lock) {
        val card = cards[askId] ?: return HoldAnswer.Unknown
        if (card.state != HoldState.Pending) return HoldAnswer.AlreadyAnswered
        if (nowMs - card.createdMs > ttlMs) {
            cards[askId] = card.copy(state = HoldState.Denied)
            onChange()
            return HoldAnswer.Expired
        }
        cards[askId] = card.copy(state = if (agree) HoldState.Approved else HoldState.Denied)
        onChange()
        HoldAnswer.Ok
    }

    /** 人在执行机上拒绝。已经答过就失败，好让后来的电脑同意也对不上。 */
    fun denyFromPhone(askId: String, nowMs: Long): HoldAnswer = answer(askId, agree = false, nowMs)

    /**
     * 用掉一张已同意、还没过期、动作和包名标题正文都对得上的卡片。对不上的卡片留着。
     */
    fun consume(action: HoldAction, packageName: String?, title: String, body: String, nowMs: Long): Boolean = synchronized(lock) {
        val match = cards.values.firstOrNull {
            it.state == HoldState.Approved && it.action == action && it.packageName == packageName &&
                it.title == title && it.body == body
        } ?: return false
        if (nowMs - match.createdMs > ttlMs) {
            cards[match.askId] = match.copy(state = HoldState.Denied)
            onChange()
            return false
        }
        cards[match.askId] = match.copy(state = HoldState.Used)
        onChange()
        true
    }

    companion object {
        const val TTL_MS = 15 * 60_000L
    }
}

sealed interface DutyVerdict {
    data object Pass : DutyVerdict
    data object Reject : DutyVerdict
    data class Held(val askId: String) : DutyVerdict
}

/**
 * 人不在时：付款和下单拒绝；按包禁止的拒绝；允许名单上的发送照做；其余发送和删除留稿。
 * 提交仍照做。人在旁边时不插手，交给原来的审批。
 */
class AwayHold(
    var rules: DutyRules = DutyRules(),
    val board: HoldBoard = HoldBoard(),
) {
    fun consider(
        action: IrrevAction,
        away: Boolean,
        packageName: String?,
        title: String,
        body: String,
        titleShows: (String) -> Boolean,
        nowMs: Long,
    ): DutyVerdict {
        if (!away) return DutyVerdict.Pass
        if (rules.bans(packageName, action)) return DutyVerdict.Reject
        return when (action) {
            IrrevAction.pay, IrrevAction.order -> DutyVerdict.Reject
            IrrevAction.submit -> DutyVerdict.Pass
            IrrevAction.send -> {
                if (rules.allowsSend(packageName, titleShows)) DutyVerdict.Pass
                else hold(HoldAction.Send, packageName, title, body, nowMs)
            }
            IrrevAction.delete -> hold(HoldAction.Delete, packageName, title, body, nowMs)
            IrrevAction.other -> DutyVerdict.Pass
        }
    }

    private fun hold(action: HoldAction, packageName: String?, title: String, body: String, nowMs: Long): DutyVerdict {
        if (board.consume(action, packageName, title, body, nowMs)) return DutyVerdict.Pass
        return DutyVerdict.Held(board.open(action, packageName, title, body, nowMs).askId)
    }
}
