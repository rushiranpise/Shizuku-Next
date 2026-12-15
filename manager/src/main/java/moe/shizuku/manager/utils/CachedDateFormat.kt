package moe.shizuku.manager.utils

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * A [SimpleDateFormat] that can be shared: one per thread, since it is neither safe across threads
 * nor cheap to make for every line.
 *
 * In the time zone the phone has now, which can change under a process that is still running.
 */
class CachedDateFormat(private val pattern: String) {

    // Not ThreadLocal.withInitial, which is newer than the oldest Android this runs on.
    private val formats = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat(pattern, Locale.US)
    }

    private fun current(): SimpleDateFormat =
        formats.get()!!.apply { timeZone = TimeZone.getDefault() }

    fun format(date: Date): String = current().format(date)

    fun parse(text: String): Date? = current().parse(text)
}
