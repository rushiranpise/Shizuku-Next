package moe.shizuku.manager.utils

import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.RemoteException
import android.os.SystemClock
import rikka.hidden.compat.PackageManagerApis
import rikka.hidden.compat.PermissionManagerApis
import rikka.hidden.compat.UserManagerApis
import rikka.hidden.compat.util.SystemServiceBinder
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper
import rikka.shizuku.server.util.InstalledPackagesCompat
import rikka.shizuku.server.util.UsersCompat

object ShizukuSystemApis {

    init {
        SystemServiceBinder.setOnGetBinderListener {
            return@setOnGetBinderListener ShizukuBinderWrapper(it)
        }
    }

    private val users = arrayListOf<UserInfoCompat>()
    private var usersAt = 0L

    /** How long the user list is trusted before the platform is asked again. */
    private const val USERS_TTL_MS = 30_000L

    /**
     * The platform's user list, or null when the shell could not answer.
     *
     * Not through `UserManagerApis`, which knows one form of the call and fails on Android 17,
     * where it has another: a work profile was then missing from every list.
     */
    private fun readUsers(): List<UserInfoCompat>? {
        if (!ShizukuStateMachine.isRunning()) return null
        return runCatching {
            UsersCompat.getUsersFromService(
                ShizukuBinderWrapper(SystemServiceHelper.getSystemService("user"))
            ).map { UserInfoCompat(it.id, it.name) }.also { check(it.isNotEmpty()) { "No users" } }
        }.onFailure {
            Diag.warn("ShizukuSystemApis", "The shell could not list the users", it)
        }.getOrNull()
    }

    fun getUsers(useCache: Boolean = true): List<UserInfoCompat> {
        synchronized(users) {
            val stale = SystemClock.elapsedRealtime() - usersAt > USERS_TTL_MS
            if (!useCache || users.isEmpty() || stale) {
                // A failed refresh is not allowed to replace the cache, or a work profile that was
                // just created would vanish from every list.
                readUsers()?.let { fresh ->
                    users.clear()
                    users.addAll(fresh)
                    usersAt = SystemClock.elapsedRealtime()
                }
            }
            if (users.isEmpty()) {
                // Nothing cached and no shell: the current user is the only safe answer, and not
                // one to remember.
                return listOf(UserInfoCompat(UserHandleCompat.myUserId(), "Owner"))
            }
            return users.toList()
        }
    }

    fun getUsersOrNull(): List<UserInfoCompat>? = readUsers()

    fun getUserInfo(userId: Int): UserInfoCompat {
        return getUsers(useCache = true).firstOrNull { it.id == userId } ?: UserInfoCompat(
            UserHandleCompat.myUserId(),
            "Unknown"
        )
    }

    /**
     * One user's record, read as the shell.
     *
     * Success with a null record means the user does not exist, which is the only confirmation a
     * firewall entry for that user can be pruned on. A failed lookup keeps it.
     */
    fun queryUserInfoAsShell(userId: Int): Result<UserInfoCompat?> {
        if (!ShizukuStateMachine.isRunning()) {
            return Result.failure(IllegalStateException("Shizuku is not running"))
        }
        return runCatching {
            UserManagerApis.getUserInfo(userId)?.let { UserInfoCompat(it.id, it.name) }
        }
    }

    fun getInstalledPackages(flags: Long, userId: Int): List<PackageInfo> {
        return if (!ShizukuStateMachine.isRunning()) {
            ArrayList()
        } else try {
            InstalledPackagesCompat.getInstalledPackages(flags, userId)
        } catch (tr: RemoteException) {
            throw RuntimeException(tr.message, tr)
        } catch (tr: ReflectiveOperationException) {
            throw RuntimeException(tr.message, tr)
        }
    }

    /**
     * Every installed package, as the shell sees it.
     *
     * Deliberately not [getInstalledPackages] above, which is a different thing wearing a similar
     * name: that one goes through `InstalledPackagesCompat`, whose first act is to try the
     * *caller's* package manager. Inside the server that is the system's, and privileged; inside
     * this app it is the app's own, and filtered - which is how a list of what is installed came
     * back missing 39 user apps while being able to explain none of them.
     *
     * Asked of the service itself, wrapped to go through Shizuku, so the answer is the shell's whichever
     * process is asking.
     */
    fun getInstalledPackagesAsShell(flags: Long, userId: Int): List<PackageInfo> {
        return getInstalledPackagesAsShellOrNull(flags, userId).orEmpty()
    }

    fun getInstalledPackagesAsShellOrNull(flags: Long, userId: Int): List<PackageInfo>? {
        if (!ShizukuStateMachine.isRunning()) return null
        return runCatching {
            InstalledPackagesCompat.getInstalledPackagesFromService(
                ShizukuBinderWrapper(SystemServiceHelper.getSystemService("package")), flags, userId
            )
        }.onFailure {
            Diag.warn("ShizukuSystemApis", "The shell could not list the packages of user $userId", it)
        }.getOrNull()
    }

    /**
     * One package's record, read as the shell.
     *
     * The companion to the list above, and needed for the same reason: a list the shell handed
     * over can name a package this app's own package manager cannot look up, so the detail behind
     * a row has to be read the way the row was.
     */
    fun getPackageInfoAsShell(packageName: String, flags: Long, userId: Int): PackageInfo? {
        if (!ShizukuStateMachine.isRunning()) return null
        return runCatching {
            PackageManagerApis.getPackageInfoNoThrow(packageName, flags, userId)
        }.getOrNull()
    }

    fun queryPackageInfoAsShell(
        packageName: String,
        flags: Long,
        userId: Int
    ): Result<PackageInfo?> {
        if (!ShizukuStateMachine.isRunning()) {
            return Result.failure(IllegalStateException("Shizuku is not running"))
        }
        return runCatching {
            PackageManagerApis.getPackageInfo(packageName, flags, userId)
        }
    }

    fun checkPermission(permName: String, pkgName: String, userId: Int): Int {
        return if (!ShizukuStateMachine.isRunning()) {
            PackageManager.PERMISSION_DENIED
        } else try {
            PermissionManagerApis.checkPermission(permName, pkgName, userId)
        } catch (tr: RemoteException) {
            throw RuntimeException(tr.message, tr)
        }
    }

    fun grantRuntimePermission(packageName: String, permissionName: String, userId: Int) {
        if (!ShizukuStateMachine.isRunning()) {
            return
        }
        try {
            PermissionManagerApis.grantRuntimePermission(packageName, permissionName, userId)
        } catch (tr: RemoteException) {
            throw RuntimeException(tr.message, tr)
        }
    }

    fun revokeRuntimePermission(packageName: String, permissionName: String, userId: Int) {
        if (!ShizukuStateMachine.isRunning()) {
            return
        }
        try {
            PermissionManagerApis.revokeRuntimePermission(packageName, permissionName, userId)
        } catch (tr: RemoteException) {
            throw RuntimeException(tr.message, tr)
        }
    }
}
