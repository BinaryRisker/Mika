package com.wangzan101.mika.core.duty

import com.wangzan101.mika.core.action.Approval
import com.wangzan101.mika.core.action.applyDuty
import com.wangzan101.mika.core.safety.gate.IrrevAction
import com.wangzan101.mika.core.safety.gate.Irreversible
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class DutyBehaviorTest {
    private var now = 1_000_000L

    @Test fun threeInterruptedStartupsPauseModelPlansUntilResume() {
        val fuse = CrashFuse(MemoryCrashFuseStore()) { now }
        fuse.noteStartup(true)
        now += 10 * 60_000L
        fuse.noteStartup(true)
        assertFalse(fuse.blocksModelPlan())
        now += 10 * 60_000L
        fuse.noteStartup(true)
        assertTrue(fuse.blocksModelPlan())
        fuse.noteStartup(false)
        assertTrue(fuse.paused())
        fuse.resume()
        assertFalse(fuse.blocksModelPlan())
    }

    @Test fun quietHoursDeferAModelPlanOnceAndLeaveReminders() {
        val zone = ZoneId.of("Asia/Shanghai")
        val evening = LocalDate.of(2026, 11, 28).atTime(23, 30).atZone(zone).toInstant().toEpochMilli()
        val morning = LocalDate.of(2026, 11, 29).atTime(7, 0).atZone(zone).toInstant().toEpochMilli()
        val noon = LocalDate.of(2026, 11, 28).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val start = LocalTime.of(23, 0)
        val end = LocalTime.of(8, 0)
        val eveningEnd = QuietDeferral.endMs(evening, zone, start, end, enabled = true)
        val morningEnd = QuietDeferral.endMs(morning, zone, start, end, enabled = true)
        assertEquals(LocalDate.of(2026, 11, 29).atTime(8, 0).atZone(zone).toInstant().toEpochMilli(), eveningEnd)
        assertEquals(LocalDate.of(2026, 11, 29).atTime(8, 0).atZone(zone).toInstant().toEpochMilli(), morningEnd)
        assertNull(QuietDeferral.endMs(noon, zone, start, end, enabled = true))
        assertNull(QuietDeferral.endMs(evening, zone, start, end, enabled = false))
        val owed = OwedRuns()
        owed.owe("plan")
        owed.owe("plan")
        assertEquals(setOf("plan"), owed.take())
        assertTrue(owed.take().isEmpty())
        val gate = PlanGate(fuseBlocks = { false }, quietEndMs = { eveningEnd })
        assertEquals(PlanAction.Run, gate.forArrival(reminder = true, handTap = false, nowMs = evening))
        assertEquals(PlanAction.Run, gate.forArrival(reminder = false, handTap = true, nowMs = evening))
        assertEquals(PlanAction.Defer(eveningEnd!!), gate.forArrival(reminder = false, handTap = false, nowMs = evening))
        val paused = PlanGate(fuseBlocks = { true }, quietEndMs = { null })
        assertEquals(PlanAction.SkipFuse, paused.forArrival(reminder = false, handTap = false, nowMs = noon))
    }

    @Test fun awaySendIsHeldUnlessAllowedAndDeleteIsDrafted() {
        val board = HoldBoard(ids = { "ask-1" })
        val hold = AwayHold(board = board)
        val showsFile = { name: String -> name == "文件传输助手" }
        val held = hold.consider(IrrevAction.send, away = true, "com.tencent.mm", "文件传输助手", "hi", showsFile, now)
        assertEquals(DutyVerdict.Held("ask-1"), held)
        assertEquals(HoldAnswer.Unknown, board.answer("missing", true, now))
        assertEquals(HoldAnswer.Ok, board.answer("ask-1", true, now))
        assertEquals(HoldAnswer.AlreadyAnswered, board.answer("ask-1", true, now))
        assertEquals(
            DutyVerdict.Pass,
            hold.consider(IrrevAction.send, true, "com.tencent.mm", "文件传输助手", "hi", showsFile, now),
        )
        val again = hold.consider(IrrevAction.send, true, "com.tencent.mm", "文件传输助手", "hi", showsFile, now)
        assertTrue(again is DutyVerdict.Held)
        hold.rules = DutyRules(allow = listOf(SendAllow("com.tencent.mm", "文件传输助手")))
        assertEquals(
            DutyVerdict.Pass,
            hold.consider(IrrevAction.send, true, "com.tencent.mm", "文件传输助手", "hi", showsFile, now),
        )
        val delete = hold.consider(IrrevAction.delete, true, "com.tencent.mm", "文件传输助手", "删除", showsFile, now)
        assertTrue(delete is DutyVerdict.Held)
        assertEquals(DutyVerdict.Reject, hold.consider(IrrevAction.pay, true, "com.tencent.mm", "", "", showsFile, now))
        assertEquals(DutyVerdict.Reject, hold.consider(IrrevAction.order, true, "com.tencent.mm", "", "", showsFile, now))
        assertEquals(DutyVerdict.Pass, hold.consider(IrrevAction.submit, true, "com.tencent.mm", "", "form", showsFile, now))
        assertTrue(board.pending().none { it.action.name == "Pay" })
    }

    @Test fun phoneDenyBlocksALaterComputerAgree() {
        val board = HoldBoard(ids = { "ask-9" })
        val card = board.open(HoldAction.Send, "com.tencent.mm", "文件传输助手", "hi", now)
        assertEquals(HoldAnswer.Ok, board.denyFromPhone(card.askId, now))
        assertEquals(HoldAnswer.AlreadyAnswered, board.answer(card.askId, agree = true, now))
        assertFalse(board.consume(HoldAction.Send, "com.tencent.mm", "文件传输助手", "hi", now))
    }

    @Test fun packageBanRejectsWithoutADraft() {
        val hold = AwayHold(DutyRules(bans = listOf(PackageBan("com.pay.app", send = true, delete = true, pay = true))))
        assertEquals(DutyVerdict.Reject, hold.consider(IrrevAction.send, true, "com.pay.app", "店", "hi", { true }, now))
        assertEquals(DutyVerdict.Reject, hold.consider(IrrevAction.delete, true, "com.pay.app", "店", "删除", { true }, now))
        assertTrue(hold.board.snapshot().isEmpty())
    }

    @Test fun dutyVerdictDoesNotLetAnAwaySendThroughAllow() {
        val asked = Irreversible(IrrevAction.send, "发送")
        val held = applyDuty(Approval.Allow, DutyVerdict.Held("ask-1"), asked)
        assertEquals("ask-1", (held as com.wangzan101.mika.core.action.Decision.Held).askId)
        assertNull(applyDuty(Approval.Allow, DutyVerdict.Pass, asked))
        assertTrue(applyDuty(Approval.Deny, DutyVerdict.Pass, Irreversible(IrrevAction.pay, "支付")) is com.wangzan101.mika.core.action.Decision.Denied)
        assertTrue(applyDuty(Approval.Allow, DutyVerdict.Reject, asked) is com.wangzan101.mika.core.action.Decision.Denied)
    }

    @Test fun morningStaysQuietUntilTheCalendarChangesAndTheTimeIsGrounded() {
        val first = snapshot("09:00")
        assertTrue(MorningDigest.decide(null, first) is MorningOutcome.Quiet)
        assertTrue(MorningDigest.decide(first, first) is MorningOutcome.Quiet)
        val changed = MorningDigest.decide(first, snapshot("10:30"))
        assertTrue(changed is MorningOutcome.Notify)
        assertTrue(MorningDigest.timesGrounded((changed as MorningOutcome.Notify).text, MorningDigest.evidence(changed.snapshot)))
        assertTrue("10:30" in changed.text)
        assertFalse(MorningDigest.timesGrounded("meet at 99:99", MorningDigest.evidence(first)))
        assertFalse(MorningPlan.seed("duty-morning", now).enabled)
        assertEquals(MorningPlan.TIME, MorningPlan.seed("duty-morning", now).calendarTime)
    }

    @Test fun smsDigestDropsSecretsAndStaysOff() {
        val code = SmsMessage("bank", "验证码 123456", now)
        val bill = SmsMessage("bank", "本月账单已出", now)
        val other = SmsMessage("shop", "包裹到了", now)
        assertTrue(SmsPrivacy.digest(listOf(code, bill, other), setOf("bank"), enabled = false).isEmpty())
        val kept = SmsPrivacy.digest(listOf(code, bill, other), setOf("bank"), enabled = true)
        assertEquals(listOf(bill), kept)
        assertFalse(kept.joinToString { it.text }.contains("123456"))
        assertFalse(kept.joinToString { it.text }.contains("丢弃"))
        assertTrue(SmsPrivacy.sensitive("password hunter2-ok"))
        assertTrue(SmsPrivacy.sensitive("卡号 6222021234567890"))
    }

    @Test fun scriptSecretsStayOutOfTheRecord() {
        val vault = SecretVault { if (it == "mail") "hunter2-secret" else null }
        val resolved = SecretHandles.resolve(listOf("--token", "secret:mail"), vault) as SecretHandles.Outcome.Ok
        assertEquals(listOf("--token", "hunter2-secret"), resolved.process)
        assertEquals(listOf("--token", "secret:mail"), resolved.shown)
        assertEquals("secret:mail", SecretHandles.redact("hunter2-secret", resolved.used))
        assertEquals(SecretHandles.Outcome.Missing("missing"), SecretHandles.resolve(listOf("secret:missing"), vault))
        assertTrue(SecretHandles.resolve(listOf("secret:Bad"), vault) is SecretHandles.Outcome.Invalid)
        assertEquals("short", SecretHandles.redact("short", mapOf("pin" to "short")))
    }

    @Test fun intentProposalDoesNotEnableAPlan() {
        assertNull(IntentPlans.propose("  "))
        val proposal = IntentPlans.propose("  周五前提醒我交报告 ")!!
        val plan = IntentPlans.asDisabledPlan(proposal, "duty-morning", now, "intent:1")
        assertFalse(plan.enabled)
        assertEquals("周五前提醒我交报告", plan.goal)
        assertNull(healthReason(a11yBound = true, batteryUnrestricted = true, assistantRunning = true))
        assertEquals(HealthReason.AccessibilityUnbound, healthReason(false, true, true))
        assertEquals(HealthReason.BatteryRestricted, healthReason(true, false, true))
        assertEquals(HealthReason.AssistantNotRunning, healthReason(true, true, false))
    }

    private fun snapshot(start: String) = MorningSnapshot(
        day = "2026-11-28",
        events = listOf(CalendarEvent("站会", start, "10:00", false, "", "工作")),
        nextAlarm = "07:30",
    )
}
