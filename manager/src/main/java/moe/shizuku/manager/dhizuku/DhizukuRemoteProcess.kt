package moe.shizuku.manager.dhizuku

import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.util.Log
import com.rosan.dhizuku.aidl.IDhizukuRemoteProcess
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * A process started for a Dhizuku client, exposed through IDhizukuRemoteProcess.
 * Kotlin port of Dhizuku-API's RemoteProcess.
 */
class DhizukuRemoteProcess(private val process: Process) : IDhizukuRemoteProcess.Stub() {
    private var outFd: ParcelFileDescriptor? = null
    private var inFd: ParcelFileDescriptor? = null
    private var errFd: ParcelFileDescriptor? = null

    @Synchronized
    override fun getOutputStream(): ParcelFileDescriptor {
        outFd?.let { return it }
        val fd = parcelable(process.outputStream)
        outFd = fd
        return fd
    }

    @Synchronized
    override fun getInputStream(): ParcelFileDescriptor {
        inFd?.let { return it }
        val fd = parcelable(process.inputStream)
        inFd = fd
        return fd
    }

    @Synchronized
    override fun getErrorStream(): ParcelFileDescriptor {
        errFd?.let { return it }
        val fd = parcelable(process.errorStream)
        errFd = fd
        return fd
    }

    override fun exitValue(): Int = process.exitValue()

    override fun destroy() {
        process.destroy()
    }

    override fun alive(): Boolean =
        try {
            exitValue()
            false
        } catch (_: IllegalThreadStateException) {
            true
        } catch (_: IllegalArgumentException) {
            true
        }

    override fun waitFor(): Int {
        try {
            return process.waitFor()
        } catch (e: InterruptedException) {
            throw RuntimeException(e)
        }
    }

    override fun waitForTimeout(timeout: Long, unitName: String?): Boolean {
        val unit = TimeUnit.valueOf(unitName ?: return false)
        val startTime = System.nanoTime()
        var rem = unit.toNanos(timeout)
        do {
            try {
                exitValue()
                return true
            } catch (_: IllegalThreadStateException) {
                if (rem > 0) {
                    try {
                        Thread.sleep(minOf(TimeUnit.NANOSECONDS.toMillis(rem) + 1, 100L))
                    } catch (e: InterruptedException) {
                        throw RuntimeException(e)
                    }
                }
            } catch (_: IllegalArgumentException) {
                if (rem > 0) {
                    try {
                        Thread.sleep(minOf(TimeUnit.NANOSECONDS.toMillis(rem) + 1, 100L))
                    } catch (e: InterruptedException) {
                        throw RuntimeException(e)
                    }
                }
            }
            rem = unit.toNanos(timeout) - (System.nanoTime() - startTime)
        } while (rem > 0)
        return false
    }

    companion object {
        private const val TAG = "DhizukuRemoteProcess"

        private val TRANSFER_EXECUTOR: ExecutorService =
            Executors.newCachedThreadPool { runnable ->
                Thread(runnable, "DhizukuRemoteProcess-transfer").apply { isDaemon = true }
            }

        fun parcelable(stream: InputStream): ParcelFileDescriptor =
            try {
                val pipe = ParcelFileDescriptor.createPipe()
                transfer(stream, ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]))
                pipe[0]
            } catch (e: IOException) {
                throw RuntimeException(e)
            }

        fun parcelable(stream: OutputStream): ParcelFileDescriptor =
            try {
                val pipe = ParcelFileDescriptor.createPipe()
                transfer(ParcelFileDescriptor.AutoCloseInputStream(pipe[0]), stream)
                pipe[1]
            } catch (e: IOException) {
                throw RuntimeException(e)
            }

        fun transfer(input: InputStream, output: OutputStream) {
            TRANSFER_EXECUTOR.execute {
                val buf = ByteArray(8 * 1024)
                try {
                    while (true) {
                        val len = input.read(buf)
                        if (len <= 0) break
                        output.write(buf, 0, len)
                        output.flush()
                    }
                } catch (e: IOException) {
                    Log.e(TAG, "stream transfer failed", e)
                } finally {
                    runCatching { input.close() }.onFailure { Log.e(TAG, "failed to close the input stream", it) }
                    runCatching { output.close() }.onFailure { Log.e(TAG, "failed to close the output stream", it) }
                }
            }
        }
    }
}
