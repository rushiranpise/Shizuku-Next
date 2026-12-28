package moe.shizuku.manager.manage

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.Intent
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.ShizukuSystemApis
import moe.shizuku.manager.utils.ShizukuStateMachine
import moe.shizuku.manager.utils.UserHandleCompat
import moe.shizuku.manager.utils.runShellCommand

/**
 * Every installed package, asked of whichever side can answer.
 *
 * The app's own package manager is not a complete answer, and it fails quietly: from Android 11 a
 * package this app has not named in advance is invisible to it, so `getInstalledPackages` returns
 * a list that simply does not contain some of what is installed. On the device this was written
 * for that was 39 user-installed apps missing while every system package was present - a list
 * that looks fine and is wrong, on a screen whose whole job is to enumerate what is installed.
 *
 * The shell has no such filter, and this app is already holding one, so the list is asked for
 * there first. That is the same route the Apps tab takes for its own listing, and the same one
 * [ShizukuSystemApis] uses to reach `IPackageManager` at all.
 *
 * The local package manager is the fallback rather than the starting point: on a phone with no
 * Shizuku running there is nothing else, and a short list beats no list.
 */
/**
 * A package that is not installed, tagged with the user it is gone from.
 *
 * A removed package has no application record, so it has no uid to tell a work copy from the
 * owner's. The tag is what keys the row, filters its profile, and opens the right detail screen.
 */
class RemovedPackageInfo(val removedUser: Int) : PackageInfo()

object InstalledPackages {

    private const val TAG = "InstalledPackages"

    /**
     * The installed packages matching [flags] for every Android user, from the shell when it is
     * up. This is the list every screen uses.
     *
     * A work profile is a second Android user, and its apps are not in the current user's list:
     * `getInstalledPackages` asked for [UserHandleCompat.myUserId] returned the owner's apps only,
     * which is why every list but the firewall showed no work apps. A work profile can also hold
     * the same package name as the owner, so the rows are keyed by the uid as well as the name.
     *
     * A shell that answers with nothing is treated as a shell that could not answer, not as a
     * device with nothing installed, which is why the fallback looks at both - the two are the
     * same answer from this side and only one of them is true. The fallback is this app's own
     * package manager, which can only see the current user, because there is nothing else to ask.
     */
    fun all(context: Context, flags: Int): List<PackageInfo> {
        val fromShell = shellAllUsers(flags)
        if (fromShell.isNotEmpty()) return fromShell

        Diag.info(TAG, "no shell to list the packages, asking this app's own")

        return runCatching { context.packageManager.getInstalledPackages(flags) }
            .onFailure { Diag.warn(TAG, "this app could not list the packages either") }
            .getOrDefault(emptyList())
    }

    /** Kept for the firewall, which asked for every user before the rest of the screens did. */
    fun allUsers(context: Context, flags: Int): List<PackageInfo> = all(context, flags)

    /** Every user's packages, deduplicated by the uid that tells two copies of an app apart. */
    private fun shellAllUsers(flags: Int): List<PackageInfo> {
        if (!ShizukuStateMachine.isRunning()) return emptyList()

        val packagesByUser = ShizukuSystemApis.getUsers().map { user ->
            user.id to ShizukuSystemApis.getInstalledPackagesAsShell(flags.toLong(), user.id)
        }
        return mergeUserPackages(packagesByUser)
    }

    /**
     * Builds one list from each user's package records.
     *
     * A record without `FLAG_INSTALLED` only says the package is not installed for that user, so it
     * is kept aside while other users are read. It becomes one row only if no user has an installed
     * copy, which keeps a package installed for nobody visible. Removed packages have no
     * application record and stay keyed by the user they were removed from.
     */
    internal fun mergeUserPackages(
        packagesByUser: List<Pair<Int, List<PackageInfo>>>
    ): List<PackageInfo> {
        val seen = mutableSetOf<String>()
        val packages = mutableListOf<PackageInfo>()
        val installed = mutableSetOf<String>()
        val notInstalled = mutableMapOf<String, PackageInfo>()
        packagesByUser.forEach { (userId, packagesForUser) ->
            packagesForUser.forEach inner@{ pi ->
                val uid = pi.applicationInfo?.uid
                if (uid == null) {
                    // A package with no application record is one that was removed. It has no
                    // uid, so the user it was removed from is carried on the row instead.
                    val removed = RemovedPackageInfo(userId)
                    removed.packageName = pi.packageName
                    removed.versionName = pi.versionName
                    removed.versionCode = pi.versionCode
                    removed.firstInstallTime = pi.firstInstallTime
                    removed.lastUpdateTime = pi.lastUpdateTime
                    if (seen.add("${pi.packageName}#removed@$userId")) packages += removed
                    return@inner
                }
                if ((pi.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_INSTALLED == 0) {
                    notInstalled.putIfAbsent(pi.packageName, pi)
                    return@inner
                }
                installed += pi.packageName
                if (seen.add("${pi.packageName}#$uid")) packages += pi
            }
        }
        notInstalled.values.filterTo(packages) { it.packageName !in installed }
        return packages
    }

    /**
     * One package, or null when neither side knows it.
     *
     * For the callers that already have a package name - the detail screens - and need its record
     * rather than the whole list.
     */
    fun one(
        context: Context,
        packageName: String,
        flags: Int,
        userId: Int = UserHandleCompat.myUserId()
    ): PackageInfo? {
        val fromShell = ShizukuSystemApis.getPackageInfoAsShell(
            packageName, flags.toLong(), userId
        )
        if (fromShell != null) return fromShell

        // The local package manager only knows the user this process runs as.
        if (userId != UserHandleCompat.myUserId()) return null
        return runCatching { context.packageManager.getPackageInfo(packageName, flags) }.getOrNull()
    }

    /**
     * The categories that count as something in the launcher.
     *
     * Leanback as well as the phone's own, because a television's list is empty without it and
     * this app runs there too.
     */
    private val LauncherCategories = listOf(
        "android.intent.category.LAUNCHER",
        "android.intent.category.LEANBACK_LAUNCHER"
    )

    /**
     * The packages with something in the launcher, or null when there is no shell to ask.
     *
     * The same visibility filter applies to this question as to the list itself, and it fails the
     * same way: `getLaunchIntentForPackage` answers null for a package this app cannot see, so
     * every app the shell handed over would be filed as one with no launcher icon - which is what
     * "hidden" means in these lists. Forty apps wearing a label that is not true is worse than the
     * list being short.
     *
     * One command for the whole device rather than a question per app, which is also the cheaper
     * way round: the per-app version was two calls for each of eight hundred packages.
     */
    fun launchable(): Set<String>? {
        if (!ShizukuStateMachine.isRunning()) return null

        val found = mutableSetOf<String>()
        LauncherCategories.forEach { category ->
            val command = "cmd package query-activities --brief" +
                " -a android.intent.action.MAIN -c $category"
            val output = runShellCommand(command) ?: return null

            output.lineSequence()
                .map { it.trim() }
                // The component lines are the ones with a slash in them; everything else is the
                // command's own framing - the count on the first line, the matching on the rest.
                .filter { it.contains('/') }
                .map { it.substringBefore('/') }
                .filter { it.isNotEmpty() }
                .forEach { found += it }
        }

        return found
    }

    /**
     * The launcher entries of every user, keyed the way a stored mode is keyed.
     *
     * [launchable] asks for the user the command runs as, because `cmd package query-activities`
     * answers for that user unless it is told otherwise. A work profile is a second user, so its
     * apps were all missing from that answer, and the rotation list - which keeps only the apps
     * that can come to the front - showed the personal copy of an app and never the work one.
     *
     * A package name on its own does not tell the two copies apart, so this returns the
     * [FirewallKey] the saved rotation modes use.
     */
    fun launchableKeys(): Set<String>? {
        if (!ShizukuStateMachine.isRunning()) return null

        val found = mutableSetOf<String>()
        var readAny = false
        ShizukuSystemApis.getUsers().forEach { user ->
            LauncherCategories.forEach categoryLoop@ { category ->
                val command = "cmd package query-activities --brief" +
                    " -a android.intent.action.MAIN -c $category --user ${user.id}"
                // One user whose query fails must not hide the entries the other users gave:
                // the list keeps what it could read, and is only unknown when nothing worked.
                val output = runShellCommand(command)
                if (output == null) {
                    Diag.warn(TAG, "no launcher entries for user ${user.id} from $category")
                    return@categoryLoop
                }
                readAny = true

                output.lineSequence()
                    .map { it.trim() }
                    .filter { it.contains('/') }
                    .map { it.substringBefore('/') }
                    .filter { it.isNotEmpty() }
                    .forEach { found += FirewallKey.of(user.id, it) }
            }
        }

        return if (readAny) found else null
    }

    /**
     * The apps of [apps] with nothing in the launcher, keyed the way a stored mode is keyed.
     *
     * Asked of the shell where it can be, and one package at a time only when it cannot - the
     * fallback is what this did everywhere before, and it is wrong in the same way for the same
     * reason. The rows are keyed by [FirewallKey] rather than by name: a work profile has its own
     * launcher entries, so a work-only app was being marked hidden because the personal copy's
     * entries were the only ones asked for.
     */
    fun launcherless(context: Context, apps: List<PackageInfo>): Set<String> {
        return launcherlessByKey(context, apps.associate { it.firewallKey() to it.packageName })
    }

    /**
     * The keys of the packages in [packages] that have nothing in the launcher, where [packages]
     * maps each row's firewall key to its package name. For rows that come from a service or
     * activity record rather than a package record.
     */
    fun launcherlessByKey(context: Context, packages: Map<String, String>): Set<String> {
        val launchable = launchableKeys()
        if (launchable != null) {
            return packages.keys.filterNot { it in launchable }.toSet()
        }

        val pm = context.packageManager
        return packages.filterNot { (_, packageName) ->
            runCatching {
                pm.getLaunchIntentForPackage(packageName) != null ||
                    pm.queryIntentActivities(
                        Intent(Intent.ACTION_MAIN)
                            .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
                            .setPackage(packageName),
                        0
                    ).isNotEmpty()
            }.getOrDefault(true)
        }.keys
    }
}
