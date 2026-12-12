package moe.shizuku.manager.utils

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * Everything left in this stream, or an [IOException] once there is more of it than [limit].
 *
 * For a file somebody picked. Reading one whole means holding it in memory, and nothing about a
 * picked file says how large it is - least of all a compressed one, where a few kilobytes on disk
 * can be gigabytes here. Every format this app reads this way has a size a real one never reaches.
 */
@Throws(IOException::class)
fun InputStream.readAtMost(limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (true) {
        val read = read(buffer)
        if (read < 0) return out.toByteArray()
        if (read > limit - out.size()) throw IOException("more than $limit bytes")
        out.write(buffer, 0, read)
    }
}
