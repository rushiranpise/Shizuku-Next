package moe.shizuku.manager.utils

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BoundedReadTest {

    @Test
    fun `a stream up to the limit is read whole`() {
        assertEquals(50_000, ByteArray(50_000).inputStream().readAtMost(50_000).size)
    }

    @Test
    fun `one byte more is refused`() {
        assertThrows(IOException::class.java) { ByteArray(50_001).inputStream().readAtMost(50_000) }
    }
}
