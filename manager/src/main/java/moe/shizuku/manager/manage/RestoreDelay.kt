package moe.shizuku.manager.manage

/** One watch's last app (including its Android user) and the first poll that saw it leave. */
internal class RestoreDelay {
    companion object {
        const val DEFAULT_SECONDS = 10
        val SECONDS = 0..3600

        fun seconds(value: Int = DEFAULT_SECONDS): Int = value.coerceIn(SECONDS)
    }

    enum class Action {
        ENTER, CONTINUE, WAIT, RESTORE;

        val allowsRestart: Boolean get() = this == ENTER || this == RESTORE
    }

    var key: String? = null
        private set
    var applied: Set<Signal> = emptySet()
        private set
    private var leftAt: Long? = null
    val waiting: Boolean get() = leftAt != null

    fun record(key: String?, applied: Set<Signal> = emptySet()) {
        this.key = key
        this.applied = applied
        leftAt = null
    }

    /** Only settings retained by a pending wait belong to the stopping watch. */
    fun finish(opening: Boolean, restore: (String, Set<Signal>) -> Unit) {
        val previous = key?.takeIf { waiting && !opening }
        val pending = applied
        record(null)
        if (previous != null) restore(previous, pending)
    }

    /** Decide before restart-on-open. A return on the deadline is already a new entry. */
    fun advance(
        foreground: String?,
        listed: Boolean,
        delaySeconds: Int,
        now: Long,
        stillApplied: (Signal) -> Boolean
    ): Action {
        val previous = key ?: return Action.ENTER
        if (foreground == previous && !waiting) return Action.CONTINUE
        val start = leftAt ?: now
        if (foreground == null || (foreground != previous && listed) ||
            now - start >= seconds(delaySeconds) * 1000L ||
            applied.isEmpty() || !applied.all(stillApplied)
        ) {
            record(null)
            return Action.RESTORE
        }
        if (foreground == previous) {
            leftAt = null
            return Action.CONTINUE
        }
        leftAt = start
        return Action.WAIT
    }
}
