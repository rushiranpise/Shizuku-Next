package moe.shizuku.manager.service

import android.os.Build

internal enum class HidingChannel(val id: String, val notificationId: Int) {
    HIDING("hiding", 1452),
    IDLE("hiding_idle", 1456)
}

/**
 * Choose the message and its channel from the same pass of the shared watch. Two that are equal
 * would look the same.
 */
internal data class HidingNotification(
    private val sdk: Int,
    val hidingFor: String?,
    val paused: Boolean,
    val unavailable: Boolean,
    private val hiding: Boolean,
    val rotatingFor: String?,
    private val rotationWaiting: Boolean,
    val forcingDark: Boolean,
    private val darkWaiting: Boolean
) {
    private val channels = sdk >= Build.VERSION_CODES.O
    private val applied = rotatingFor != null || forcingDark

    // On Android 7 keep the original order of the three messages. With separate channels,
    // a waiting list must never mask a rotation lock or force dark already in effect.
    val showHidingWatch = hiding && (!channels || !applied)
    val showRotationWatch = rotationWaiting && (!channels || !forcingDark)

    val channel = when {
        !channels || unavailable || paused || hidingFor != null || applied -> HidingChannel.HIDING
        hiding || rotationWaiting || darkWaiting -> HidingChannel.IDLE
        else -> HidingChannel.HIDING
    }

    enum class Change { FOREGROUND, UPDATE, DETACH, REMOVE }

    fun changeFrom(previous: HidingChannel?): Change = when {
        channels && unavailable -> if (previous == channel) Change.DETACH else Change.REMOVE
        previous == channel -> Change.UPDATE
        else -> Change.FOREGROUND
    }
}
