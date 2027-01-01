package moe.shizuku.manager.service

import android.os.Build

internal enum class HidingChannel(val id: String, val notificationId: Int) {
    HIDING("hiding", 1452),
    IDLE("hiding_idle", 1456)
}

/** Choose the message and its channel from the same pass of the shared watch. */
internal class HidingNotification(
    sdk: Int,
    val hidingFor: String?,
    val paused: Boolean,
    val unavailable: Boolean,
    hiding: Boolean,
    val rotatingFor: String?,
    rotationWaiting: Boolean,
    val forcingDark: Boolean,
    darkWaiting: Boolean,
    serverRunning: Boolean = true
) {
    private val channels = sdk >= Build.VERSION_CODES.O
    private val applied = rotatingFor != null || forcingDark

    /**
     * Shizuku is not running, so no armed rule can act. After a boot this watch starts before
     * Shizuku does, and "Hiding is on" over a stopped server is not true.
     */
    val waitingForShizuku = !serverRunning && !unavailable && !paused &&
        hidingFor == null && rotatingFor == null && !forcingDark &&
        (hiding || rotationWaiting || darkWaiting)

    // On Android 7 keep the original order of the three messages. With separate channels,
    // a waiting list must never mask a rotation lock or force dark already in effect.
    val showHidingWatch = !waitingForShizuku && hiding && (!channels || !applied)
    val showRotationWatch = !waitingForShizuku && rotationWaiting && (!channels || !forcingDark)

    val channel = when {
        !channels || unavailable || paused || hidingFor != null || applied -> HidingChannel.HIDING
        waitingForShizuku || hiding || rotationWaiting || darkWaiting -> HidingChannel.IDLE
        else -> HidingChannel.HIDING
    }

    enum class Change { FOREGROUND, UPDATE, DETACH, REMOVE }

    fun changeFrom(previous: HidingChannel?): Change = when {
        channels && unavailable -> if (previous == channel) Change.DETACH else Change.REMOVE
        previous == channel -> Change.UPDATE
        else -> Change.FOREGROUND
    }
}
