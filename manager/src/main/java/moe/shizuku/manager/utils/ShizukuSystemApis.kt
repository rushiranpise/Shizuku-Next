package moe.shizuku.manager.utils

import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.RemoteException
import rikka.hidden.compat.PackageManagerApis
import rikka.hidden.compat.PermissionManagerApis
import rikka.hidden.compat.UserManagerApis
import rikka.hidden.compat.util.SystemServiceBinder
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.server.util.InstalledPackagesCompat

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

    /** The platform's user list, or null when the shell could not answer. */
    private fun readUsers(): List<UserInfoCompat>? {
        if (!ShizukuStateMachine.isRunning()) {
            return arrayListOf(UserInfoCompat(UserHandleCompat.myUserId(), "Owner"))
        }
        return runCatching {
            UserManagerApis.getUsers(true, true, true).map { UserInfoCompat(it.id, it.name) }
        }.getOrNull()
    }

    fun getUsers(useCache: Boolean = true): List<UserInfoCompat> {
        synchronized(users) {
            val stale = System.currentTimeMillis() - usersAt > USERS_TTL_MS
            if (!useCache || users.isEmpty() || stale) {
                val fresh = readUsers()
                if (fresh != null) {
                    users.clear()
                    users.addAll(fresh)
                    usersAt = System.currentTimeMillis()
                } else if (users.isEmpty()) {
                    // Nothing cached and no shell: the current user is the only safe answer.
                    // A failed refresh with a cache is not allowed to replace it, or a work
                    // profile that was just created would vanish from every list.
                    users.add(UserInfoCompat(UserHandleCompat.myUserId(), "Owner"))
                    usersAt = System.currentTimeMillis()
                }
            }
            return users
        }
    }

    fun getUsersOrNull(): List<UserInfoCompat>? {
        if (!ShizukuStateMachine.isRunning()) return null
        return runCatching {
            UserManagerApis.getUsers(true, true, true).map { ui ->
                UserInfoCompat(ui.id, ui.name)
            }
        }.getOrNull()
    }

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
     * `PackageManagerApis` always goes through the service this object wrapped in `init`, so the
     * answer is the shell's whichever process is asking.
     */
    fun getInstalledPackagesAsShell(flags: Long, userId: Int): List<PackageInfo> {
        if (!ShizukuStateMachine.isRunning()) return emptyList()
        return runCatching {
            PackageManagerApis.getInstalledPackagesNoThrow(flags, userId)
        }.getOrElse { emptyList() }
    }

    fun getInstalledPackagesAsShellOrNull(flags: Long, userId: Int): List<PackageInfo>? {
        if (!ShizukuStateMachine.isRunning()) return null
        return runCatching {
            PackageManagerApis.getInstalledPackages(flags, userId)?.list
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

    /** True when the grant was sent to the system, false when Shizuku is not running and nothing was. */
    fun grantRuntimePermission(packageName: String, permissionName: String, userId: Int): Boolean {
        if (!ShizukuStateMachine.isRunning()) {
            return false
        }
        try {
            PermissionManagerApis.grantRuntimePermission(packageName, permissionName, userId)
        } catch (tr: RemoteException) {
            throw RuntimeException(tr.message, tr)
        }
        return true
    }

    /** True when the revoke was sent to the system, false when Shizuku is not running and nothing was. */
    fun revokeRuntimePermission(packageName: String, permissionName: String, userId: Int): Boolean {
        if (!ShizukuStateMachine.isRunning()) {
            return false
        }
        try {
            PermissionManagerApis.revokeRuntimePermission(packageName, permissionName, userId)
        } catch (tr: RemoteException) {
            throw RuntimeException(tr.message, tr)
        }
        return true
    }
}
