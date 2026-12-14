package moe.shizuku.manager.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class DiagTailTest {

    private fun tail(text: String, size: Int) = String(Diag.tail(text.toByteArray(), size))

    @Test
    fun `a file that fits is kept whole`() {
        assertEquals("one\ntwo\n", tail("one\ntwo\n", 8))
    }

    @Test
    fun `a line that was cut goes with what was cut off`() {
        assertEquals("three\n", tail("one\ntwo\nthree\n", 8))
    }

    @Test
    fun `a line that starts at the cut is kept`() {
        assertEquals("two\nthree\n", tail("one\ntwo\nthree\n", 10))
    }

    @Test
    fun `one line longer than the room leaves nothing`() {
        assertEquals("", tail("a long line\n", 4))
    }
}
