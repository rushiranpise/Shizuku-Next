package moe.shizuku.manager.manage

import androidx.annotation.StringRes
import moe.shizuku.manager.R

@StringRes
fun NetworkMode.labelRes(): Int = when (this) {
    NetworkMode.UNKNOWN -> R.string.tab_network_mode
    NetworkMode.FOUR_G_ONLY -> R.string.network_mode_four_g_only
    NetworkMode.FIVE_G_ONLY -> R.string.network_mode_five_g_only
    NetworkMode.PREFERRED_5G -> R.string.network_mode_preferred_5g
    NetworkMode.PREFERRED_4G -> R.string.network_mode_preferred_4g
    NetworkMode.PREFERRED_3G -> R.string.network_mode_preferred_3g
    NetworkMode.TWO_G_ONLY -> R.string.network_mode_two_g_only
}

@StringRes
fun NetworkMode.descriptionRes(): Int = when (this) {
    NetworkMode.UNKNOWN -> R.string.network_mode_read_failed
    NetworkMode.FOUR_G_ONLY -> R.string.network_mode_four_g_only_summary
    NetworkMode.FIVE_G_ONLY -> R.string.network_mode_five_g_only_summary
    NetworkMode.PREFERRED_5G -> R.string.network_mode_preferred_5g_summary
    NetworkMode.PREFERRED_4G -> R.string.network_mode_preferred_4g_summary
    NetworkMode.PREFERRED_3G -> R.string.network_mode_preferred_3g_summary
    NetworkMode.TWO_G_ONLY -> R.string.network_mode_two_g_only_summary
}

@StringRes
fun TargetSim.labelRes(): Int = when (this) {
    TargetSim.AUTO -> R.string.network_mode_target_auto
    TargetSim.SIM_1 -> R.string.network_mode_target_sim_1
    TargetSim.SIM_2 -> R.string.network_mode_target_sim_2
    TargetSim.BOTH -> R.string.network_mode_target_both
}

@StringRes
fun TargetSim.summaryRes(): Int? = when (this) {
    TargetSim.AUTO -> R.string.network_mode_target_auto_summary
    TargetSim.BOTH -> R.string.network_mode_target_both_summary
    TargetSim.SIM_1, TargetSim.SIM_2 -> null
}
