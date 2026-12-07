package moe.shizuku.manager.service

internal class LockedBootStartHandoff {
    data class Request(val id: Long, val method: Int, val preferred: Boolean)

    enum class Outcome { COMPLETE, TERMINAL, RETRY, WIRELESS_FALLBACK, DISPATCHED }

    private var generation = 0L
    private var request: Request? = null
    private var outcome: Outcome? = null

    @Synchronized
    fun begin(method: Int, preferred: Boolean): Request =
        Request(++generation, method, preferred).also {
            request = it
            outcome = null
        }

    @Synchronized
    fun running(id: Long? = null): Request? =
        request?.takeIf { outcome == null && (id == null || it.id == id) }

    @Synchronized
    fun finish(id: Long, result: Outcome): Boolean {
        if (running(id) == null) return false
        if (result == Outcome.COMPLETE) {
            request = null
        } else {
            outcome = result
        }
        return true
    }

    @Synchronized
    fun handleUnlock(unlocked: Boolean, dispatch: (Request, Outcome) -> Boolean): Boolean {
        val active = request ?: return false
        when (val result = outcome) {
            null -> return active.preferred
            Outcome.RETRY, Outcome.WIRELESS_FALLBACK -> if (unlocked) {
                outcome = Outcome.DISPATCHED
                if (!dispatch(active, result)) {
                    request = null
                    outcome = null
                    return false
                }
            }
            Outcome.COMPLETE, Outcome.TERMINAL, Outcome.DISPATCHED -> Unit
        }
        return true
    }

    @Synchronized
    fun cancel(): Long {
        request = null
        outcome = null
        return ++generation
    }

    @Synchronized
    fun isCurrent(id: Long): Boolean = generation == id

    @Synchronized
    fun wasDispatched(): Boolean = outcome == Outcome.DISPATCHED
}
