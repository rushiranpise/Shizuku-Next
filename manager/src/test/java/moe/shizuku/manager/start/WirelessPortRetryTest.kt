package moe.shizuku.manager.start

import java.io.EOFException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.CancellationException
import javax.net.ssl.SSLException
import moe.shizuku.manager.adb.AdbPairingRequiredException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When a start turns to a fresh wireless port, and when it must not.
 *
 * The cost of getting this wrong runs both ways: a start that does not look again gives up on a
 * port adbd has since replaced, and one that looks again after the starter went out starts a second
 * server over the first.
 */
class WirelessPortRetryTest {

    @Test
    fun `a wireless port nothing answers on is searched for again`() {
        assertEquals(
            PortRetryDecision.SEARCH_AGAIN,
            decideBeforeConnect(wireless = true, listening = false, searchesUsed = 0)
        )
    }

    @Test
    fun `a port that answers is used as it is`() {
        assertEquals(
            PortRetryDecision.USE_AS_IS,
            decideBeforeConnect(wireless = true, listening = true, searchesUsed = 0)
        )
    }

    @Test
    fun `the classic port is never searched for`() {
        assertEquals(
            PortRetryDecision.USE_AS_IS,
            decideBeforeConnect(wireless = false, listening = false, searchesUsed = 0)
        )
    }

    @Test
    fun `once the searches are used the port is left to say what is wrong`() {
        assertEquals(
            PortRetryDecision.USE_AS_IS,
            decideBeforeConnect(wireless = true, listening = false, searchesUsed = MAX_FRESH_PORT_SEARCHES)
        )
    }

    @Test
    fun `a failed connection to a wireless port asks for another one, up to the limit`() {
        for (used in 0 until MAX_FRESH_PORT_SEARCHES) {
            assertEquals(
                PortRetryDecision.SEARCH_AGAIN,
                decideAfterConnectFailure(true, false, ConnectFailureKind.REFUSED_OR_CLOSED, used)
            )
            assertEquals(
                PortRetryDecision.SEARCH_AGAIN,
                decideAfterConnectFailure(true, false, ConnectFailureKind.TLS, used)
            )
        }
        assertEquals(
            PortRetryDecision.GIVE_UP,
            decideAfterConnectFailure(
                true, false, ConnectFailureKind.REFUSED_OR_CLOSED, MAX_FRESH_PORT_SEARCHES
            )
        )
    }

    @Test
    fun `nothing is retried once the starter has gone out`() {
        assertEquals(
            PortRetryDecision.GIVE_UP,
            decideAfterConnectFailure(true, true, ConnectFailureKind.REFUSED_OR_CLOSED, 0)
        )
    }

    @Test
    fun `a rejected key is not a reason to look for another port`() {
        assertEquals(
            PortRetryDecision.GIVE_UP,
            decideAfterConnectFailure(true, false, ConnectFailureKind.PAIRING, 0)
        )
        assertEquals(
            PortRetryDecision.GIVE_UP,
            decideAfterConnectFailure(true, false, ConnectFailureKind.OTHER, 0)
        )
    }

    @Test
    fun `a classic port has no other port to find`() {
        assertEquals(
            PortRetryDecision.GIVE_UP,
            decideAfterConnectFailure(false, false, ConnectFailureKind.REFUSED_OR_CLOSED, 0)
        )
    }

    @Test
    fun `failures are told apart by what they say about the port`() {
        assertEquals(ConnectFailureKind.REFUSED_OR_CLOSED, classifyConnectFailure(ConnectException("refused")))
        assertEquals(ConnectFailureKind.REFUSED_OR_CLOSED, classifyConnectFailure(EOFException()))
        assertEquals(ConnectFailureKind.REFUSED_OR_CLOSED, classifyConnectFailure(SocketTimeoutException()))
        assertEquals(ConnectFailureKind.TLS, classifyConnectFailure(SSLException("handshake")))
        assertEquals(ConnectFailureKind.OTHER, classifyConnectFailure(IllegalStateException()))
    }

    @Test
    fun `a handshake that failed for another reason is not pairing`() {
        assertEquals(
            ConnectFailureKind.TLS,
            classifyConnectFailure(SSLException("SSLV3_ALERT_HANDSHAKE_FAILURE"))
        )
    }

    @Test
    fun `the device refusing the key is pairing`() {
        val refused = SSLException("SSLV3_ALERT_CERTIFICATE_UNKNOWN")
        assertEquals(
            ConnectFailureKind.PAIRING,
            classifyConnectFailure(AdbPairingRequiredException(refused.message, refused))
        )
        assertTrue(isPairingRejection("tlsv1 alert: CERTIFICATE_UNKNOWN"))
        assertTrue(isPairingRejection("tlsv1 alert: bad certificate"))
        assertFalse(isPairingRejection("SSLV3_ALERT_HANDSHAKE_FAILURE"))
        assertFalse(isPairingRejection("Connection closed by peer"))
        assertFalse(isPairingRejection(null))
    }

    @Test
    fun `only the preferred attempt can switch on port discovery or a connection failure`() {
        val noPort = WirelessPortUnavailableException("no port")
        assertTrue(canFallBackToWireless(true, false, false, noPort))
        assertFalse(canFallBackToWireless(false, false, false, noPort))
        assertTrue(canFallBackToWireless(true, false, true, ConnectException()))
        assertTrue(canFallBackToWireless(true, false, true, SSLException("handshake failure")))
        assertFalse(canFallBackToWireless(true, false, false, EOFException()))
    }

    @Test
    fun `authorization cancellation and post dispatch failure cannot switch the method`() {
        assertFalse(canFallBackToWireless(true, false, true, SecurityException("denied")))
        assertFalse(canFallBackToWireless(true, false, true, CancellationException()))
        assertFalse(canFallBackToWireless(true, false, true, SSLException("CERTIFICATE_UNKNOWN")))
        assertFalse(canFallBackToWireless(true, false, true, AdbPairingRequiredException(null, null)))
        assertFalse(canFallBackToWireless(true, true, true, EOFException()))
        assertFalse(canFallBackToWireless(true, true, true, TimeoutException("no binder")))
    }
}
