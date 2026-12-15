package moe.shizuku.manager.authorization

import java.io.File
import moe.shizuku.manager.ShizukuApplication

/**
 * The app-wide permission history, kept in the app's own private storage.
 *
 * The file is not in the backup rules, which only list `settings.xml`, so it stays on the device
 * and is not copied to the cloud or to a new phone. It holds package names, user ids and times,
 * and nothing else.
 */
object PermissionHistoryLog {

    private const val FILE_NAME = "permission_history.log"

    private val store: PermissionHistoryStore? by lazy {
        runCatching { PermissionHistoryStore(File(ShizukuApplication.appContext.filesDir, FILE_NAME)) }
            .getOrNull()
    }

    fun record(uid: Int, packageName: String, action: PermissionAction) {
        store?.record(uid, packageName, action)
    }

    fun read(): List<PermissionEvent> = store?.read().orEmpty()

    fun clear() {
        store?.clear()
    }
}
