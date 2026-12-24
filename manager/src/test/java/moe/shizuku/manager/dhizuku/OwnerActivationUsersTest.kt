package moe.shizuku.manager.dhizuku

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Device Owner guard depends on this seeing Secure Folder and the other profile kinds. */
class OwnerActivationUsersTest {
    @Test
    fun onlyTheMainUserMeansNothingElse() {
        val out = "Users:\n\tUserInfo{0:Austin Folsom:4c13} running\n"
        assertEquals(emptyList<String>(), OwnerActivation.parseOtherUsers(out, 0))
    }

    @Test
    fun secureFolderAndOtherProfilesAreListed() {
        val out =
            "Users:\n" +
                "\tUserInfo{0:Owner:c13} running\n" +
                "\tUserInfo{95:Dual Messenger:1030} running\n" +
                "\tUserInfo{150:Secure Folder:1010} running\n" +
                "\tUserInfo{11:Private space:4000} running\n"
        assertEquals(
            listOf("Dual Messenger (95)", "Secure Folder (150)", "Private space (11)"),
            OwnerActivation.parseOtherUsers(out, 0)
        )
    }

    @Test
    fun unreadableOutputIsUnknownNotEmpty() {
        assertNull(OwnerActivation.parseOtherUsers("Error: Can't find service", 0))
    }

    /** A remote process says "not exited yet" with IllegalArgumentException; that must not crash. */
    @Test
    fun remoteNotExitedKeepsWaiting() {
        var calls = 0
        val proc =
            FakeProcess {
                calls++
                if (calls < 3) throw IllegalArgumentException("process hasn't exited")
                7
            }
        assertTrue(OwnerActivation.awaitExit(proc, 2_000))
        assertEquals(3, calls)
    }

    @Test
    fun deadServerStopsWaiting() {
        val proc = FakeProcess { throw RuntimeException("binder died") }
        assertFalse(OwnerActivation.awaitExit(proc, 2_000))
    }

    private class FakeProcess(private val exit: () -> Int) : Process() {
        override fun waitFor(): Int = exit()

        override fun exitValue(): Int = exit()

        override fun destroy() {}

        override fun getOutputStream(): OutputStream =
            object : OutputStream() {
                override fun write(b: Int) {}
            }

        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
    }
}
