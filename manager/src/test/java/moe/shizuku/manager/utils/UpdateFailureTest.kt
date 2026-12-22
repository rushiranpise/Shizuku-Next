package moe.shizuku.manager.utils

import moe.shizuku.manager.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The process-scoped failure the root of the UI collects. */
class UpdateFailureTest {

    @After
    fun clear() {
        UpdateFailures.current.value?.let { UpdateFailures.consume(it) }
    }

    @Test
    fun `a failure keeps its message and release page until consumed`() {
        val page = "https://github.com/rushiranpise/Shizuku-Next/releases/tag/v14.0.47-next"
        UpdateFailures.report(R.string.update_failed, page)
        assertEquals(
            UpdateFailure(R.string.update_failed, page),
            UpdateFailures.current.value
        )

        UpdateFailures.consume(UpdateFailure(R.string.update_failed, page))
        assertNull(UpdateFailures.current.value)
    }

    @Test
    fun `dismissing an older dialog does not clear a newer failure`() {
        val older = UpdateFailure(R.string.update_download_failed, "https://example.test/old")
        val newer = UpdateFailure(R.string.update_failed, "https://example.test/new")
        UpdateFailures.report(older)
        UpdateFailures.report(newer)

        UpdateFailures.consume(older)

        assertEquals(newer, UpdateFailures.current.value)
    }

    @Test
    fun `a newer failure replaces an older one`() {
        UpdateFailures.report(R.string.update_download_failed, "https://example.test/old")
        UpdateFailures.report(R.string.update_failed, "https://example.test/new")
        assertEquals(
            UpdateFailure(R.string.update_failed, "https://example.test/new"),
            UpdateFailures.current.value
        )
    }

    @Test
    fun `a UI reporter receives the failure instead of the fallback`() {
        val failure = UpdateFailure(R.string.update_failed, "https://example.test/release")
        val reported = mutableListOf<UpdateFailure>()
        val fallback = mutableListOf<UpdateFailure>()

        reportUpdateFailure(failure, { reported += it }, { fallback += it })

        assertEquals(listOf(failure), reported)
        assertEquals(emptyList<UpdateFailure>(), fallback)
    }

    @Test
    fun `without a UI reporter the fallback still shows the failure`() {
        val failure = UpdateFailure(R.string.update_failed, "https://example.test/release")
        val fallback = mutableListOf<UpdateFailure>()

        reportUpdateFailure(failure, null) { fallback += it }

        assertEquals(listOf(failure), fallback)
    }
}
