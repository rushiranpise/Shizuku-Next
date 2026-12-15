package moe.shizuku.manager.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivilegedPathTest {

    @Test
    fun `a directory holds what is under it and not itself or a neighbour`() {
        assertTrue(PrivilegedFilesService.contains("/sdcard/a", "/sdcard/a/b"))
        assertTrue(PrivilegedFilesService.contains("/", "/sdcard"))
        assertFalse(PrivilegedFilesService.contains("/sdcard/a", "/sdcard/a"))
        assertFalse(PrivilegedFilesService.contains("/sdcard/a", "/sdcard/ab"))
    }

    @Test
    fun `the names on the way are the ones that were given`() {
        assertEquals(listOf("b", "c"), PrivilegedFilesService.linkedNames("/sdcard/a/", "/sdcard/a/./b/c"))
        assertNull(PrivilegedFilesService.linkedNames("/sdcard/a", "/sdcard/a/../b"))
        assertNull(PrivilegedFilesService.linkedNames("/sdcard/a", "/sdcard/b"))
    }
}
