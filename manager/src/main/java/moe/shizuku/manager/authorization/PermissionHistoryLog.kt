package moe.shizuku.manager.authorization

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import moe.shizuku.manager.ShizukuApplication

/**
 * The app-wide permission history, kept in the app's own private storage.
 *
 * The file is not in the backup rules, which only list `settings.xml`, so it stays on the device
 * and is not copied to the cloud or to a new phone. It holds package names, user ids and times,
 * and nothing else.
 *
 * Nothing here touches the file on the calling thread. [record] returns at once, [read]
 * suspends, and [clear] returns the job that runs on the history's own scope; see
 * [AsyncPermissionHistory] for the ordering they keep.
 */
object PermissionHistoryLog {

    private const val FILE_NAME = "permission_history.log"

    // Opened on the history's own thread the first time it is needed, so even finding the app's
    // files directory stays off the main thread.
    private val store: Lazy<PermissionHistoryStore?> = lazy {
        runCatching { PermissionHistoryStore(File(ShizukuApplication.appContext.filesDir, FILE_NAME)) }
            .getOrNull()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val history = AsyncPermissionHistory(store, Dispatchers.IO.limitedParallelism(1))

    fun record(uid: Int, packageName: String, action: PermissionAction) =
        history.record(uid, packageName, action)

    suspend fun read(): List<PermissionEvent> = history.read()

    fun clear(): Job = history.clear()
}
