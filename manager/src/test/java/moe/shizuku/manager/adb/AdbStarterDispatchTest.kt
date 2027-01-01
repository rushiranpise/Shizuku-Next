package moe.shizuku.manager.adb

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AdbStarterDispatchTest {
    private val commands = mutableListOf<Boolean>()

    @Test fun ordinaryStartDoesNotWait() = runBlocking {
        dispatchAdbStarter(true, { commands.add(it); false }, { error("wait") }, { error("retry") })
        assertEquals(listOf(true), commands)
    }

    @Test fun manualRestartNeverJoins() = runBlocking {
        dispatchAdbStarter(false, { commands.add(it) }, { error("wait") }, { error("retry") })
        assertEquals(listOf(false), commands)
    }

    @Test fun peerBinderPreventsASecondLaunch() = runBlocking {
        dispatchAdbStarter(true, { commands.add(it) }, { true }, { error("retry") })
        assertEquals(listOf(true), commands)
    }

    @Test fun unavailablePeerAllowsOnlyOneIndependentRetry() = runBlocking {
        dispatchAdbStarter(true, { commands.add(it) }, { false }, { true })
        assertEquals(listOf(true, false), commands)
    }

    @Test fun stopOrReplacementWhileWaitingPreventsRetry() {
        assertThrows(CancellationException::class.java) {
            runBlocking { dispatchAdbStarter(true, { commands.add(it) }, { false }, { false }) }
        }
        assertEquals(listOf(true), commands)
    }
}
