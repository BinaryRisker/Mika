package com.wangzan101.mika.core.duty

/**
 * 崩溃熔断：记下「启动时扫到中断的模型计划」的时刻。30 分钟内达到 3 次，暂停会调模型的计划。
 * 固定提醒仍可送达。点继续或打开个人助手后清空窗口并恢复登记。前台亲手发的下一句不走这里。
 * 原因写成 [REASON]，不用暂停全部工作的那条原因。
 */
class CrashFuse(
    private val store: CrashFuseStore,
    private val now: () -> Long = System::currentTimeMillis,
) {
    fun noteStartup(foundInterrupted: Boolean) {
        if (!foundInterrupted) return
        val at = now()
        val times = (store.interruptTimes() + at).filter { at - it <= WINDOW_MS }
        store.save(times, paused = times.size >= THRESHOLD || store.paused())
    }

    fun resume() {
        store.save(emptyList(), paused = false)
    }

    fun paused(): Boolean = store.paused()

    fun blocksModelPlan(): Boolean = store.paused()

    companion object {
        const val WINDOW_MS = 30 * 60_000L
        const val THRESHOLD = 3
        const val REASON = "crash_fuse"
    }
}

interface CrashFuseStore {
    fun interruptTimes(): List<Long>
    fun paused(): Boolean
    fun save(times: List<Long>, paused: Boolean)
}

class MemoryCrashFuseStore : CrashFuseStore {
    private var times: List<Long> = emptyList()
    private var paused: Boolean = false
    override fun interruptTimes() = times
    override fun paused() = paused
    override fun save(times: List<Long>, paused: Boolean) {
        this.times = times
        this.paused = paused
    }
}
