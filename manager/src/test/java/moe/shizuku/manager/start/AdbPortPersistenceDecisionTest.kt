package moe.shizuku.manager.start

import moe.shizuku.manager.ShizukuSettings.StartMethod
import moe.shizuku.manager.shell.ShellBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdbPortPersistenceDecisionTest {
    private class FakeAccess(var current: PortReading?) : PortAccess {
        val writes = mutableListOf<Int>()
        var reads = 0
        var exit = 0
        var afterWrite: (Int) -> PortReading? = { PortReading(it) }

        override fun read(): PortReading? {
            reads++
            return current
        }

        override fun write(port: Int): Int {
            writes.add(port)
            current = afterWrite(port)
            return exit
        }

        fun review(backend: ShellBackend = ShellBackend.ROOT) =
            PortReview(backend, checkNotNull(read()), this)
    }

    @Test
    fun wouldNotTreatAnUnreadablePropertyAsOff() {
        for (text in listOf("", "   ", "denied", "-1", "65536", "5555 5556")) {
            assertNull(parsePort(text))
        }
        assertEquals(0, parsePort("0"))
        assertEquals(5555, parsePort("5555\n"))
        assertEquals(65535, parsePort("65535"))
    }

    @Test
    fun inspectingAndCancellingNeverWrite() {
        for (value in listOf(null, 0, 5555)) {
            val access = FakeAccess(PortReading(value))
            for (backend in ShellBackend.entries) {
                assertEquals(value, access.review(backend).reading.port)
            }
            assertTrue(access.writes.isEmpty())
        }
    }

    @Test
    fun anExistingExternalPortIsNotRewritten() {
        val access = FakeAccess(PortReading(5555))
        assertEquals(PortResult(PortOutcome.VERIFIED, 5555), access.review().commit(5555, false))
        assertTrue(access.writes.isEmpty())
    }

    @Test
    fun unknownValueRequiresAdditionalConsentEvenToDisable() {
        for (target in listOf(0, 5555)) {
            val access = FakeAccess(PortReading(null))
            assertEquals(PortOutcome.INVALID, access.review().commit(target, false).outcome)
            assertTrue(access.writes.isEmpty())
            assertEquals(PortResult(PortOutcome.VERIFIED, target), access.review().commit(target, true))
            assertEquals(listOf(target), access.writes)
        }
    }

    @Test
    fun onlyAConfirmedChangeCanWriteAndOnlyOnce() {
        for (backend in ShellBackend.entries) {
            val access = FakeAccess(PortReading(5555))
            val review = access.review(backend)
            assertEquals(PortResult(PortOutcome.VERIFIED, 5556), review.commit(5556, false))
            assertEquals(3, access.reads)
            assertEquals(PortOutcome.CONSUMED, review.commit(0, false).outcome)
            assertEquals(listOf(5556), access.writes)
            assertEquals(PortResult(PortOutcome.VERIFIED, 0), access.review(backend).commit(0, false))
            assertEquals(listOf(5556, 0), access.writes)
        }
    }

    @Test
    fun invalidPortOrLostAccessCannotWrite() {
        for (backend in ShellBackend.entries) {
            val access = FakeAccess(PortReading(5555))
            for (invalid in listOf(-1, 65536)) {
                assertEquals(PortOutcome.INVALID, access.review(backend).commit(invalid, false).outcome)
            }
            val review = access.review(backend)
            access.current = null
            assertEquals(PortOutcome.UNAVAILABLE, review.commit(0, false).outcome)
            assertTrue(access.writes.isEmpty())
        }
    }

    @Test
    fun anExternalChangeInvalidatesConfirmation() {
        for ((old, updated) in listOf(5555 to 5566, 0 to null, null to 5555)) {
            val access = FakeAccess(PortReading(old))
            val review = access.review()
            access.current = PortReading(updated)
            assertEquals(PortResult(PortOutcome.CHANGED, updated), review.commit(0, true))
            assertTrue(access.writes.isEmpty())
        }
    }

    @Test
    fun failedOrUnverifiedWritesNeverRetryOrClaimSuccess() {
        for ((exit, actual, expected) in listOf(
            Triple(1, null, PortOutcome.REFUSED),
            Triple(1, 5555, PortOutcome.REFUSED),
            Triple(-1, null, PortOutcome.UNKNOWN),
            Triple(0, null, PortOutcome.UNKNOWN),
            Triple(0, 0, PortOutcome.REFUSED)
        )) {
            val access = FakeAccess(PortReading(0))
            access.exit = exit
            access.afterWrite = { PortReading(actual) }
            assertEquals(PortResult(expected, actual), access.review().commit(5555, false))
            assertEquals(listOf(5555), access.writes)
            assertEquals(3, access.reads)
        }
    }

    @Test
    fun transportFailureStillChecksWhetherTheWriteTook() {
        val access = FakeAccess(PortReading(0))
        access.afterWrite = { error("connection lost") }
        assertEquals(PortOutcome.UNKNOWN, access.review().commit(5555, false).outcome)
        assertEquals(3, access.reads)
        assertEquals(listOf(5555), access.writes)
    }

    @Test
    fun `a radio that drops wifi for a hotspot needs the classic port`() {
        assertTrue(classicPortFallback(hotspotDisplacesClient = true, selinuxNotEnforced = false))
    }

    @Test
    fun `selinux not enforced needs the classic port without asking a hotspot first`() {
        // The head unit whose platform claims its radio does both, or will not say.
        assertTrue(classicPortFallback(hotspotDisplacesClient = false, selinuxNotEnforced = true))
        assertTrue(classicPortFallback(hotspotDisplacesClient = null, selinuxNotEnforced = true))
    }

    @Test
    fun `a shell server on an enforcing phone cannot write or show the persistent port`() {
        assertFalse(canShizukuWritePersistPort(2000, selinuxNotEnforced = false))
        assertFalse(
            canOfferPersistAdbPort(
                rootAvailable = false,
                runningStartMethod = StartMethod.WIRELESS,
                shizukuUid = 2000,
                selinuxNotEnforced = false,
                lastVerifiedPort = -1
            )
        )
        assertFalse(
            canOfferPersistAdbPort(
                rootAvailable = false,
                runningStartMethod = StartMethod.USB,
                shizukuUid = 2000,
                selinuxNotEnforced = false,
                lastVerifiedPort = 0
            )
        )
    }

    @Test
    fun `root, a privileged server, permissive selinux, or a saved port offers the row`() {
        assertTrue(canOfferPersistAdbPort(true, StartMethod.WIRELESS, 2000, false, -1))
        assertTrue(canOfferPersistAdbPort(false, StartMethod.ROOT, 2000, false, -1))
        assertTrue(canOfferPersistAdbPort(false, StartMethod.SYSTEM, 2000, false, -1))
        assertTrue(canOfferPersistAdbPort(false, StartMethod.WIRELESS, 0, false, -1))
        assertTrue(canOfferPersistAdbPort(false, StartMethod.WIRELESS, 1000, false, -1))
        assertTrue(canOfferPersistAdbPort(false, StartMethod.WIRELESS, 2000, true, -1))
        assertTrue(canOfferPersistAdbPort(false, StartMethod.WIRELESS, 2000, false, 5555))
    }

    @Test
    fun `a phone whose radio does both and whose selinux is enforced is left alone`() {
        assertFalse(classicPortFallback(hotspotDisplacesClient = false, selinuxNotEnforced = false))
        assertFalse(classicPortFallback(hotspotDisplacesClient = null, selinuxNotEnforced = false))
    }
}
