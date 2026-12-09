package moe.shizuku.manager.manage

import android.content.Context

/**
 * The whole autostart list as one switch: on means its apps are denied the op, off means every one
 * of them is allowed again and the list is kept for when it goes back on.
 *
 * This is the gate the autostart screen's own switch has, moved out of the screen so a tile and a
 * widget can work the same switch. The rule is the screen's, unchanged: off only reads as off once
 * every app on the list was actually allowed again, because reporting a list as disarmed while the
 * platform is still denying some of it is a switch that lies (issue #101). One that could not be
 * put back leaves the gate on, and the caller is told.
 */
object AutoStartGate {

    /** The key the gate's own record is kept under, which is the feature's name. */
    private const val KEY = "AUTOSTART"

    /** The op behind autostart: the blunter half of RUN_IN_BACKGROUND. */
    const val OP = "RUN_ANY_IN_BACKGROUND"

    fun isOn(): Boolean = BlockedGates.isEnabled(KEY)

    /**
     * Arms or disarms the list, answering whether it ended up in the state that was asked for.
     *
     * Called off the main thread: every app on the list is one shell call.
     */
    fun setOn(context: Context, on: Boolean): Boolean {
        if (on) {
            val applied = mutableListOf<String>()
            val failed = mutableListOf<String>()
            BlockedGates.kept(KEY).forEach { key ->
                val ok = PackageTools.setOpBlocked(
                    context, FirewallKey.packageOf(key), OP, true, FirewallKey.userIdOf(key)
                )
                (if (ok) applied else failed).add(key)
            }
            if (failed.isNotEmpty()) {
                // A gate is one switch, so a half-armed list is not reported as on. What did
                // take is put back, and the list stays for the next try.
                applied.forEach { key ->
                    PackageTools.setOpBlocked(
                        context, FirewallKey.packageOf(key), OP, false, FirewallKey.userIdOf(key)
                    )
                }
                BlockedGates.setEnabled(KEY, false)
                return false
            }
            BlockedGates.setEnabled(KEY, true)
            return true
        }

        // The list is keyed by user, so a work profile app is allowed again under its own user.
        val denied = PackageTools.readOpDeniedInstalledKeys(context, OP)
        val stayed = denied.filterNot { key ->
            PackageTools.setOpBlocked(
                context, FirewallKey.packageOf(key), OP, false, FirewallKey.userIdOf(key)
            )
        }
        return if (stayed.isEmpty()) {
            BlockedGates.setKept(KEY, denied)
            BlockedGates.setEnabled(KEY, false)
            true
        } else {
            // Some app the platform would not let go of: the list is still in force, and saying
            // otherwise would be the same lie as before.
            BlockedGates.setEnabled(KEY, true)
            false
        }
    }
}
