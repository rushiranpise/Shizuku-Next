package moe.shizuku.manager.start

/**
 * When a forced start stops trusting `adb_wifi_enabled` and asks again.
 *
 * The setting can read 1 while the framework has refused to start the wireless server, which is
 * what happens on Android 17 without a connected Wi-Fi network. A write of 1 is a no-op, so the
 * only way to make the framework check again is to take it to 0 and back. A grace period keeps a
 * start that is already working from being bounced just as its port appears.
 */
internal object ForcedWirelessRule {
    /** About fifteen seconds of the twenty-millisecond read loop. */
    const val ALREADY_ON_GRACE_PASSES = 750

    fun shouldBounceAlreadyOn(writes: Int, passes: Int, bounced: Boolean): Boolean =
        !bounced && writes == 0 && passes >= ALREADY_ON_GRACE_PASSES
}
