package moe.shizuku.manager.utils

import androidx.annotation.StringRes
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * One in-app update that did not finish, and the release page it was trying to install.
 *
 * The page is kept with the failure instead of being looked up again from UpdateHelper: another
 * check (for example the periodic worker or Settings) may have replaced the latest release in the
 * meantime, and the dialog has to describe the update the person actually started.
 *
 * [id] is assigned by [UpdateFailures.report] each time a failure is stored. Two identical
 * failures (same message and page) still get different ids, so dismissing the first one cannot
 * clear the second.
 */
data class UpdateFailure(
    @param:StringRes val messageRes: Int,
    val releasePageUrl: String,
    val id: Long = 0L,
)

/**
 * The last update failure, kept at process scope rather than in a screen's composition.
 *
 * The download and install run in [UpdateHelper]'s own scope, and the system installer answers
 * asynchronously. By then the screen that opened the update dialog may have been recreated (for
 * example after a rotation) or replaced by a detail screen. Holding the failure here lets the root
 * of the Compose tree show it once, whichever screen started the update.
 */
object UpdateFailures {
    private val nextId = AtomicLong()
    private val _current = MutableStateFlow<UpdateFailure?>(null)
    val current: StateFlow<UpdateFailure?> = _current.asStateFlow()

    fun report(failure: UpdateFailure) {
        _current.value = failure.copy(id = nextId.incrementAndGet())
    }

    fun report(@StringRes messageRes: Int, releasePageUrl: String) {
        report(UpdateFailure(messageRes, releasePageUrl))
    }

    /**
     * Clears [failure] only if it is still the one stored.
     *
     * A newer failure may arrive between the dialog rendering and the dismiss tap; clearing the
     * flow unconditionally would swallow that newer failure before it was ever shown.
     */
    fun consume(failure: UpdateFailure) {
        _current.compareAndSet(failure, null)
    }
}
