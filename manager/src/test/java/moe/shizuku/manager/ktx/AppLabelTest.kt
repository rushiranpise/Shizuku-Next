package moe.shizuku.manager.ktx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLabelTest {

    @Test
    fun `an ordinary name is left as it is`() {
        assertEquals("My App 2", "My App 2".asAppLabel("pkg"))
    }

    @Test
    fun `a name cannot start a line or turn one around`() {
        assertEquals("A B", "A\n\n\tB".asAppLabel("pkg"))
        assertEquals("AB", "A‮B⁩".asAppLabel("pkg"))
    }

    @Test
    fun `a name with nothing to read is the package`() {
        assertEquals("pkg", " ‏\n".asAppLabel("pkg"))
        assertEquals("pkg", null.asAppLabel("pkg"))
    }

    @Test
    fun `a name is not a paragraph`() {
        assertTrue("x".repeat(5000).asAppLabel("pkg").length < 100)
    }
}
