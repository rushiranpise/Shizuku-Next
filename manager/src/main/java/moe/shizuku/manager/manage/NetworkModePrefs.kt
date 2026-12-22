package moe.shizuku.manager.manage

import moe.shizuku.manager.ShizukuSettings

/** The stored settings of the network mode tile and screen. */
object NetworkModePrefs {

    fun cycle(): List<NetworkMode> =
        NetworkModeCycle.decode(ShizukuSettings.getNetworkModeCycle())

    fun saveCycle(cycle: List<NetworkMode>) {
        ShizukuSettings.setNetworkModeCycle(NetworkModeCycle.encode(cycle))
    }

    fun target(): TargetSim =
        TargetSim.fromValue(ShizukuSettings.getNetworkModeTargetSim())

    fun saveTarget(target: TargetSim) {
        ShizukuSettings.setNetworkModeTargetSim(target.value)
    }
}
