package com.a2heng.androc.ui.data

/** 主线程独占。只保留最早的截止时间，以及正在读取时收到的一次待刷新信号。 */
internal class MessageReload {
    private var deadline = 0L
    private var terminal = false
    var pending = false
        private set

    /** null 表示复用原有定时任务，结束确认依然升级优先级。 */
    fun schedule(now: Long, immediate: Boolean, ending: Boolean): Long? {
        terminal = terminal || ending
        val due = now + if (immediate || ending) 80L else 350L
        if (deadline != 0L && deadline <= due) return null
        deadline = due
        return due
    }

    fun onDeadline(busy: Boolean): Boolean {
        val fetch = terminal || !busy
        deadline = 0L
        terminal = false
        pending = !fetch
        return fetch
    }

    fun onPoll(busy: Boolean): Boolean {
        pending = busy
        return !busy
    }

    fun onFetchStarted() {
        pending = false
    }
}
