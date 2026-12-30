package moe.shizuku.manager.ui.screen

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import moe.shizuku.manager.manage.FirewallKey
import moe.shizuku.manager.manage.firewallKey
import moe.shizuku.manager.utils.UserHandleCompat

/**
 * The facts about one row's app that decide which kind filter it belongs to.
 *
 * [key] is the app's firewall key rather than its package name: a work-profile copy has the same
 * package name as the personal one and is a row of its own.
 */
internal data class AppKindRow(val key: String, val appInfo: ApplicationInfo?)

/** The row's app facts, read from a package record. */
internal fun PackageInfo.toAppKindRow(): AppKindRow =
    AppKindRow(firewallKey(), applicationInfo)

/**
 * The kind of each row in an app list, worked out once from the rows themselves.
 *
 * Every set is keyed by firewall key, so a work-profile copy is classified on its own and not
 * by whatever the personal copy of the same package is. [hiddenKeys] holds the keys with nothing
 * in the launcher, which the list reads once per load rather than per row.
 */
internal class AppKinds private constructor(
    private val systemKeys: Set<String>,
    private val userKeys: Set<String>,
    private val disabledKeys: Set<String>,
    private val personalKeys: Set<String>,
    private val hiddenKeys: Set<String>,
    /** How many rows the list has. */
    val total: Int,
    /** How many of the rows are in the profile of the person holding the phone. */
    val personalCount: Int
) {
    /** True when the list has any row outside the owner's profile. */
    val hasWork: Boolean get() = personalCount < total

    /** Whether an app with [key] belongs to [kind]. */
    fun matches(kind: ManageFilter, key: String): Boolean = when (kind) {
        ManageFilter.ALL -> true
        ManageFilter.USER -> key in userKeys
        ManageFilter.SYSTEM -> key in systemKeys
        ManageFilter.DISABLED -> key in disabledKeys
        ManageFilter.HIDDEN -> key in hiddenKeys
        ManageFilter.PERSONAL -> key in personalKeys
        ManageFilter.WORK -> key !in personalKeys
    }

    /** How many of the rows in [rowKeys] belong to [kind]. */
    fun count(kind: ManageFilter, rowKeys: List<String>): Int {
        if (kind == ManageFilter.ALL) return rowKeys.size
        return rowKeys.count { matches(kind, it) }
    }

    /**
     * The kind chips to show: all of them, or the two profile chips only when the list really
     * spans more than one profile. [hiddenAvailable] is false on lists that only hold apps with
     * a launcher entry, where a Hidden filter could never match anything.
     */
    fun options(selected: ManageFilter, hiddenAvailable: Boolean = true): List<ManageFilter> =
        ManageFilter.entries.filter {
            (hiddenAvailable || it != ManageFilter.HIDDEN) &&
                (hasWork || it == selected ||
                    (it != ManageFilter.PERSONAL && it != ManageFilter.WORK))
        }

    companion object {
        /** Reads [rows] once. [hiddenKeys] is empty on lists that do not mark hidden apps. */
        fun of(rows: List<AppKindRow>, hiddenKeys: Set<String> = emptySet()): AppKinds {
            val myUserId = UserHandleCompat.myUserId()
            val systemKeys = rows.filter {
                (it.appInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM != 0
            }.mapTo(mutableSetOf()) { it.key }
            val userKeys = rows.filter {
                it.appInfo != null && it.key !in systemKeys
            }.mapTo(mutableSetOf()) { it.key }
            val disabledKeys = rows.filter {
                val ai = it.appInfo ?: return@filter false
                !ai.enabled || (ai.flags and ApplicationInfo.FLAG_SUSPENDED) != 0
            }.mapTo(mutableSetOf()) { it.key }
            val personalKeys = rows.filter {
                FirewallKey.userIdOf(it.key) == myUserId
            }.mapTo(mutableSetOf()) { it.key }
            val personalCount = rows.count { FirewallKey.userIdOf(it.key) == myUserId }
            return AppKinds(
                systemKeys, userKeys, disabledKeys, personalKeys,
                hiddenKeys, rows.size, personalCount
            )
        }
    }
}
