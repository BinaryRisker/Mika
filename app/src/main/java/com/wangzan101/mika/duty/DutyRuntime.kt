package com.wangzan101.mika.duty

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.PowerManager
import com.wangzan101.mika.R
import com.wangzan101.mika.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.mika.core.duty.AwayHold
import com.wangzan101.mika.core.duty.CrashFuse
import com.wangzan101.mika.core.duty.CrashFuseStore
import com.wangzan101.mika.core.duty.DutyRules
import com.wangzan101.mika.core.duty.HoldAction
import com.wangzan101.mika.core.duty.HoldAnswer
import com.wangzan101.mika.core.duty.HoldBoard
import com.wangzan101.mika.core.duty.HoldCard
import com.wangzan101.mika.core.duty.HoldState
import com.wangzan101.mika.core.duty.IntentPlans
import com.wangzan101.mika.core.duty.MorningPlan
import com.wangzan101.mika.core.duty.MorningSnapshot
import com.wangzan101.mika.core.duty.OwedRuns
import com.wangzan101.mika.core.duty.PackageBan
import com.wangzan101.mika.core.duty.PlanAction
import com.wangzan101.mika.core.duty.PlanGate
import com.wangzan101.mika.core.duty.QuietDeferral
import com.wangzan101.mika.core.duty.SendAllow
import com.wangzan101.mika.core.duty.healthReason
import com.wangzan101.mika.core.trigger.TriggerStore
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.task.TaskService
import com.wangzan101.mika.task.TriggerRuntime
import com.wangzan101.mika.ui.MainActivity
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId

/**
 * 备用机值班的本机状态。熔断、欠一次的补跑、留稿、允许名单和早晨快照都在 prefs「duty」里。
 * 前台服务不停。付款和下单不进留稿。
 */
object DutyRuntime {
    const val PREFS = "duty"
    const val INTENT_ID = "duty:intent"
    const val INTENT_THREAD = "duty-intent"
    private const val KEY_FUSE_TIMES = "fuse_times"
    private const val KEY_FUSE_PAUSED = "fuse_paused"
    private const val KEY_OWED = "owed"
    private const val KEY_RULES = "rules"
    private const val KEY_HOLDS = "holds"
    private const val KEY_HOLD_NOTIFIED = "hold_notified"
    private const val KEY_MORNING_SEEDED = "morning_seeded"
    private const val KEY_MORNING = "morning_snapshot"
    private const val KEY_INTENT = "intent"
    private const val KEY_SMS = "sms_enabled"
    private const val KEY_SMS_SENDERS = "sms_senders"

    private val gate = Any()
    @Volatile private var awayHold: AwayHold? = null

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun away(context: Context): AwayHold = synchronized(gate) {
        awayHold ?: buildAway(context.applicationContext).also { awayHold = it }
    }

    private fun buildAway(context: Context): AwayHold {
        val board = HoldBoard(onChange = { persistCards(context) })
        board.replace(loadCards(context))
        return AwayHold(loadRules(context), board)
    }

    fun confirm(context: Context, askId: String, agree: Boolean): Boolean {
        val answer = away(context).board.answer(askId, agree, System.currentTimeMillis())
        return answer is HoldAnswer.Ok
    }

    fun pending(context: Context): List<HoldCard> = away(context).board.pending()

    fun rules(context: Context): DutyRules = away(context).rules

    fun updateRules(context: Context, rules: DutyRules) = synchronized(gate) {
        val hold = away(context)
        hold.rules = rules
        prefs(context).edit().putString(KEY_RULES, rulesJson(rules)).apply()
    }

    fun fuse(context: Context) = CrashFuse(PrefsFuse(context.applicationContext))

    fun noteStartup(context: Context, foundInterrupted: Boolean) {
        if (foundInterrupted) fuse(context).noteStartup(true)
    }

    fun fusePaused(context: Context) = fuse(context).paused()

    /** 打开个人助手或点继续。欠下的补跑在免打扰已经结束、熔断也解开时只跑一次。 */
    fun resume(context: Context) {
        fuse(context).resume()
        TriggerRuntime.flushCatchUp(context.applicationContext)
    }

    fun blocksAutomatic(context: Context): Boolean = planAction(context, System.currentTimeMillis()) != PlanAction.Run

    fun planAction(context: Context, nowMs: Long): PlanAction = PlanGate(
        fuseBlocks = { fuse(context).blocksModelPlan() },
        quietEndMs = { at -> quietEnd(context, at) },
    ).forArrival(reminder = false, handTap = false, nowMs = nowMs)

    fun quietEnd(context: Context, nowMs: Long): Long? {
        val hours = FeatureFlags.get(context).scheduledQuietHours()
        return QuietDeferral.endMs(nowMs, ZoneId.systemDefault(), hours.start, hours.end, hours.enabled)
    }

    fun owe(context: Context, id: String) {
        val owed = OwedRuns().also { it.load(prefs(context).getStringSet(KEY_OWED, emptySet()).orEmpty()) }
        owed.owe(id)
        prefs(context).edit().putStringSet(KEY_OWED, owed.snapshot()).apply()
    }

    fun hasOwed(context: Context) = prefs(context).getStringSet(KEY_OWED, emptySet()).orEmpty().isNotEmpty()

    fun takeOwed(context: Context): Set<String> {
        val owed = OwedRuns().also { it.load(prefs(context).getStringSet(KEY_OWED, emptySet()).orEmpty()) }
        val taken = owed.take()
        prefs(context).edit().putStringSet(KEY_OWED, emptySet()).apply()
        return taken
    }

    fun ensureMorning(context: Context, store: TriggerStore) {
        val prefs = prefs(context)
        if (prefs.getBoolean(KEY_MORNING_SEEDED, false)) return
        if (store.get(MorningPlan.ID) == null) store.upsert(MorningPlan.seed(MorningPlan.THREAD, System.currentTimeMillis()))
        prefs.edit().putBoolean(KEY_MORNING_SEEDED, true).apply()
    }

    fun morningSnapshot(context: Context): MorningSnapshot? = prefs(context).getString(KEY_MORNING, null)?.let(::parseSnapshot)

    fun saveMorning(context: Context, snapshot: MorningSnapshot) {
        prefs(context).edit().putString(KEY_MORNING, snapshotJson(snapshot)).apply()
    }

    fun intentText(context: Context): String = prefs(context).getString(KEY_INTENT, "").orEmpty()

    /** 保存成一条关着的计划。提议本身不发送、不搜索，也不在保存前存在。 */
    fun saveIntent(context: Context, text: String): Boolean {
        val proposal = IntentPlans.propose(text) ?: return false
        val existing = TriggerRuntime.list(context).any { it.id == INTENT_ID }
        val plan = IntentPlans.asDisabledPlan(proposal, INTENT_THREAD, System.currentTimeMillis(), INTENT_ID)
        TriggerRuntime.schedule(context, plan, replaceExisting = existing)
        prefs(context).edit().putString(KEY_INTENT, proposal.text).apply()
        return true
    }

    fun smsEnabled(context: Context) = prefs(context).getBoolean(KEY_SMS, false)

    fun setSmsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SMS, enabled).apply()
    }

    fun smsSenders(context: Context): Set<String> = prefs(context).getStringSet(KEY_SMS_SENDERS, emptySet()).orEmpty()

    fun setSmsSenders(context: Context, senders: Set<String>) {
        prefs(context).edit().putStringSet(KEY_SMS_SENDERS, senders).apply()
    }

    fun health(context: Context): com.wangzan101.mika.core.duty.HealthReason? {
        val app = context.applicationContext
        val a11y = ScreenAccessibility.instance.value != null
        val power = app.getSystemService(PowerManager::class.java)
        val battery = power.isIgnoringBatteryOptimizations(app.packageName)
        val running = app.applicationInfo.flags and ApplicationInfo.FLAG_STOPPED == 0
        return healthReason(a11y, battery, running)
    }

    private fun persistCards(context: Context) {
        val cards = awayHold?.board?.snapshot().orEmpty()
        val prefs = prefs(context)
        val notified = prefs.getStringSet(KEY_HOLD_NOTIFIED, emptySet()).orEmpty().toMutableSet()
        val pendingIds = cards.filter { it.state == HoldState.Pending }.map { it.askId }.toSet()
        prefs.edit().putString(KEY_HOLDS, cardsJson(cards)).apply()
        for (card in cards) {
            if (card.state == HoldState.Pending && card.askId !in notified) {
                runCatching { notifyHold(context, card) }
                notified += card.askId
            }
        }
        notified.retainAll(pendingIds)
        prefs.edit().putStringSet(KEY_HOLD_NOTIFIED, notified.toSet()).apply()
    }

    private fun notifyHold(context: Context, card: HoldCard) {
        val notifications = context.getSystemService(NotificationManager::class.java)
        if (!notifications.areNotificationsEnabled()) return
        TaskService.ensureChannels(context)
        val open = PendingIntent.getActivity(context, card.askId.hashCode(),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val title = tr(R.string.duty_hold_title)
        val text = listOfNotNull(card.packageName, card.title, card.body.take(120).ifBlank { null }).joinToString(" · ")
        notifications.notify(card.askId.hashCode(), Notification.Builder(context, TaskService.CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_notification).setContentTitle(title)
            .setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open).setAutoCancel(true).build())
    }

    private class PrefsFuse(context: Context) : CrashFuseStore {
        private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        override fun interruptTimes() = prefs.getString(KEY_FUSE_TIMES, "").orEmpty().split(',').mapNotNull { it.toLongOrNull() }
        override fun paused() = prefs.getBoolean(KEY_FUSE_PAUSED, false)
        override fun save(times: List<Long>, paused: Boolean) {
            prefs.edit().putString(KEY_FUSE_TIMES, times.joinToString(",")).putBoolean(KEY_FUSE_PAUSED, paused).apply()
        }
    }

    private fun loadRules(context: Context): DutyRules {
        val raw = prefs(context).getString(KEY_RULES, null) ?: return DutyRules()
        return runCatching {
            val json = JSONObject(raw)
            val allow = json.optJSONArray("allow") ?: JSONArray()
            val bans = json.optJSONArray("bans") ?: JSONArray()
            DutyRules(
                allow = (0 until allow.length()).map { i ->
                    val row = allow.getJSONObject(i)
                    SendAllow(row.getString("package"), row.getString("target"))
                },
                bans = (0 until bans.length()).map { i ->
                    val row = bans.getJSONObject(i)
                    PackageBan(row.getString("package"), row.optBoolean("send"), row.optBoolean("delete"), row.optBoolean("pay"))
                },
            )
        }.getOrDefault(DutyRules())
    }

    private fun rulesJson(rules: DutyRules): String = JSONObject().apply {
        put("allow", JSONArray().apply {
            rules.allow.forEach { put(JSONObject().put("package", it.packageName).put("target", it.target)) }
        })
        put("bans", JSONArray().apply {
            rules.bans.forEach {
                put(JSONObject().put("package", it.packageName).put("send", it.send).put("delete", it.delete).put("pay", it.pay))
            }
        })
    }.toString()

    private fun loadCards(context: Context): List<HoldCard> {
        val raw = prefs(context).getString(KEY_HOLDS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).map { i ->
                val row = array.getJSONObject(i)
                HoldCard(
                    askId = row.getString("askId"),
                    action = HoldAction.valueOf(row.getString("action")),
                    packageName = row.optString("package").ifBlank { null },
                    title = row.optString("title"),
                    body = row.optString("body"),
                    createdMs = row.getLong("createdMs"),
                    state = HoldState.valueOf(row.getString("state")),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun cardsJson(cards: List<HoldCard>): String = JSONArray().apply {
        cards.forEach { card ->
            put(JSONObject()
                .put("askId", card.askId)
                .put("action", card.action.name)
                .put("package", card.packageName ?: "")
                .put("title", card.title)
                .put("body", card.body)
                .put("createdMs", card.createdMs)
                .put("state", card.state.name))
        }
    }.toString()

    private fun snapshotJson(snapshot: MorningSnapshot): String = JSONObject().apply {
        put("day", snapshot.day)
        put("alarm", snapshot.nextAlarm ?: "")
        put("events", JSONArray().apply {
            snapshot.events.forEach { event ->
                put(JSONObject()
                    .put("title", event.title).put("start", event.start).put("end", event.end)
                    .put("allDay", event.allDay).put("location", event.location).put("calendar", event.calendar))
            }
        })
    }.toString()

    private fun parseSnapshot(raw: String): MorningSnapshot? = runCatching {
        val json = JSONObject(raw)
        val events = json.optJSONArray("events") ?: JSONArray()
        MorningSnapshot(
            day = json.getString("day"),
            events = (0 until events.length()).map { i ->
                val row = events.getJSONObject(i)
                com.wangzan101.mika.core.duty.CalendarEvent(
                    row.optString("title"), row.optString("start"), row.optString("end"),
                    row.optBoolean("allDay"), row.optString("location"), row.optString("calendar"),
                )
            },
            nextAlarm = json.optString("alarm").ifBlank { null },
        )
    }.getOrNull()
}
