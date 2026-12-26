package com.a2heng.androc.ui.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive

/** 每条连接一份，由主线程调用。列表、前台恢复和定时对账共享同一次在途读取。 */
internal class ActiveSessionSync(
    private val scope: CoroutineScope,
    private val fetch: suspend () -> Set<String>,
    private val apply: (Set<String>) -> Unit,
) {
    private var request: Deferred<Boolean>? = null
    private val changes = mutableMapOf<String, Boolean>()
    var revision = 0L
        private set

    fun noteEvent(id: String, active: Boolean) {
        if (request?.isActive == true) changes[id] = active
    }

    suspend fun refresh(): Boolean {
        request?.takeIf { it.isActive }?.let { return it.await() }
        val next = scope.async(start = CoroutineStart.LAZY) {
            try {
                val fetched = try {
                    fetch()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // 网络故障不等于所有会话结束。
                    return@async false
                }
                ensureActive()
                val merged = fetched.toMutableSet()
                for ((id, active) in changes) {
                    if (active) merged.add(id) else merged.remove(id)
                }
                apply(merged)
                revision++
                true
            } finally {
                changes.clear()
            }
        }
        request = next
        return next.await()
    }

    fun cancel() {
        request?.cancel()
    }
}
