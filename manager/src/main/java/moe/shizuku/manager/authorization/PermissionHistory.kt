package moe.shizuku.manager.authorization

import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What was decided about one app's access to Shizuku. */
enum class PermissionAction(val code: String) {
    /** Access was granted until it is taken back. */
    GRANTED("G"),

    /** Access was granted to one process only, and ends with it. */
    GRANTED_ONCE("O"),

    /** A request was turned down. */
    DENIED("D"),

    /** Access that had been granted was taken away. */
    REVOKED("R");

    companion object {
        fun fromCode(code: String): PermissionAction? = entries.firstOrNull { it.code == code }
    }
}

/** One line of the history: which app, what happened, and when. */
data class PermissionEvent(
    val timeMillis: Long,
    val uid: Int,
    val packageName: String,
    val action: PermissionAction
)

/**
 * The on-disk form of the permission history, and the rules for keeping it small.
 *
 * It is a list of facts the person already acted on, kept so they can look back and see which
 * apps were let in and when. It decides nothing: no code reads it to allow or refuse access, so
 * a damaged or edited file can at worst show a wrong line, never change what an app may do.
 *
 * One event per line, `time<TAB>uid<TAB>action<TAB>package`, oldest first. A line that does not
 * parse is dropped rather than failing the file, and a package name is only accepted in the
 * form Android allows, so nothing read back can carry a tab or a line break into the file again.
 */
object PermissionHistoryCodec {

    /** The most events kept. The oldest go first, so the file can never grow without bound. */
    const val MAX_EVENTS = 200

    private const val SEPARATOR = '\t'

    // Letters, digits, underscore and dot are all a package name can hold.
    private val PACKAGE_NAME = Regex("^[A-Za-z0-9_.]{1,255}$")

    fun isValidPackageName(name: String): Boolean = PACKAGE_NAME.matches(name)

    fun encode(events: List<PermissionEvent>): String =
        events.asSequence()
            .filter { isValidPackageName(it.packageName) }
            .joinToString(separator = "\n", postfix = "\n") {
                "${it.timeMillis}$SEPARATOR${it.uid}$SEPARATOR${it.action.code}$SEPARATOR${it.packageName}"
            }
            .let { if (it == "\n") "" else it }

    fun decode(text: String): List<PermissionEvent> =
        text.lineSequence()
            .mapNotNull(::parseLine)
            .toList()
            .takeLast(MAX_EVENTS)

    /** [events] with [event] added at the end and the oldest dropped past [max]. */
    fun append(
        events: List<PermissionEvent>,
        event: PermissionEvent,
        max: Int = MAX_EVENTS
    ): List<PermissionEvent> {
        if (!isValidPackageName(event.packageName)) return events
        return (events + event).takeLast(max)
    }

    private fun parseLine(line: String): PermissionEvent? {
        val parts = line.split(SEPARATOR)
        if (parts.size != 4) return null
        val time = parts[0].toLongOrNull()?.takeIf { it >= 0 } ?: return null
        val uid = parts[1].toIntOrNull()?.takeIf { it >= 0 } ?: return null
        val action = PermissionAction.fromCode(parts[2]) ?: return null
        val name = parts[3].takeIf(::isValidPackageName) ?: return null
        return PermissionEvent(time, uid, name, action)
    }
}

/**
 * The history in one private file.
 *
 * Writing it is best effort. A full disk or a failed rename must never get in the way of the
 * grant or the answer the person just gave, so every failure here is swallowed and the history
 * simply misses that line.
 */
class PermissionHistoryStore(
    private val file: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val max: Int = PermissionHistoryCodec.MAX_EVENTS,
    // Moves the finished temporary file over the history. A rename replaces the old file in one
    // step on Android's file systems, so the history is either the old one or the new one and
    // never missing. It is a parameter so a test can make it fail.
    private val replace: (from: File, to: File) -> Boolean = { from, to -> from.renameTo(to) }
) {

    @Synchronized
    fun record(uid: Int, packageName: String, action: PermissionAction) {
        runCatching {
            val updated = PermissionHistoryCodec.append(
                readOldestFirst(),
                PermissionEvent(clock(), uid, packageName, action),
                max
            )
            write(updated)
        }
    }

    /** The events, newest first, which is the order the screen shows them in. */
    @Synchronized
    fun read(): List<PermissionEvent> = readOldestFirst().asReversed()

    @Synchronized
    fun clear() {
        runCatching { file.delete() }
    }

    private fun readOldestFirst(): List<PermissionEvent> =
        runCatching { if (file.isFile) PermissionHistoryCodec.decode(file.readText()) else emptyList() }
            .getOrDefault(emptyList())

    // Written beside the file and renamed over it, so a crash half way leaves the old history
    // whole instead of a truncated one. If the rename fails the old file is left exactly as it
    // was: it is never deleted to make room, because that would lose every earlier event, not
    // only the new one. The temporary file is removed and the failure is thrown to the caller,
    // which drops that one event.
    private fun write(events: List<PermissionEvent>) {
        val temp = File(file.parentFile, file.name + ".tmp")
        try {
            temp.writeText(PermissionHistoryCodec.encode(events))
            if (!replace(temp, file)) throw IOException("could not replace ${file.name}")
        } catch (e: Throwable) {
            temp.delete()
            throw e
        }
    }
}

/**
 * The history's file work, kept off the main thread and in the order it was asked for.
 *
 * Every call goes through [dispatcher], which must run one task at a time, first in first out
 * (`Dispatchers.IO.limitedParallelism(1)` does). That gives two guarantees the screens rely on:
 * a [record] is written before any [read] or [clear] asked for after it, and two [record]s are
 * written in the order they were made, so a grant and a revoke a moment apart cannot swap.
 *
 * [record] and [clear] return at once and cannot fail the caller; both run on the history's own
 * scope. [read] suspends until its turn has come and gone. [clear] returns the [Job] that does
 * the work, so a screen can wait for it to finish without making the deletion itself
 * cancellable.
 */
class AsyncPermissionHistory(
    private val store: Lazy<PermissionHistoryStore?>,
    private val dispatcher: CoroutineDispatcher
) {
    // The scope outlives any screen: a decision made in a dialog that closes at once is still
    // written. A failure in one write is not allowed to stop the ones after it.
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    fun record(uid: Int, packageName: String, action: PermissionAction) {
        scope.launch { store.value?.record(uid, packageName, action) }
    }

    suspend fun read(): List<PermissionEvent> =
        withContext(dispatcher) { store.value?.read().orEmpty() }

    fun clear(): Job = scope.launch { store.value?.clear() }
}
