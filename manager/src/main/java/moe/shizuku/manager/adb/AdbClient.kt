package moe.shizuku.manager.adb

import android.util.Log
import moe.shizuku.manager.adb.AdbProtocol.ADB_AUTH_RSAPUBLICKEY
import moe.shizuku.manager.adb.AdbProtocol.ADB_AUTH_SIGNATURE
import moe.shizuku.manager.adb.AdbProtocol.ADB_AUTH_TOKEN
import moe.shizuku.manager.adb.AdbProtocol.A_AUTH
import moe.shizuku.manager.adb.AdbProtocol.A_CLSE
import moe.shizuku.manager.adb.AdbProtocol.A_CNXN
import moe.shizuku.manager.adb.AdbProtocol.A_MAXDATA
import moe.shizuku.manager.adb.AdbProtocol.A_OKAY
import moe.shizuku.manager.adb.AdbProtocol.A_OPEN
import moe.shizuku.manager.adb.AdbProtocol.A_STLS
import moe.shizuku.manager.adb.AdbProtocol.A_STLS_VERSION
import moe.shizuku.manager.adb.AdbProtocol.A_VERSION
import moe.shizuku.manager.adb.AdbProtocol.A_WRTE
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.ktx.logd
import moe.shizuku.manager.utils.EnvironmentUtils
import rikka.core.util.BuildUtils
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.net.InetSocketAddress
import javax.net.ssl.SSLSocket

private const val TAG = "AdbClient"
private const val CONNECT_TIMEOUT_MS = 5_000
private const val MAX_PACKET_DATA = 1024 * 1024

/** A peer that accepts and then says nothing must not hold the attempt forever. */
private const val READ_TIMEOUT_MS = 30_000

/** The size of the challenge adbd sends to be signed, which is the size of the digest it stands for. */
private const val AUTH_TOKEN_SIZE = 20

/**
 * A connection to adbd on [port].
 *
 * With [requireTls] only a connection that upgrades to TLS is accepted. The older way of proving
 * who is calling is to sign whatever the other side sends, with a key this phone's adbd trusts - so
 * an app that got hold of a port this one expects the wireless server on could pass on adbd's own
 * challenge and walk in with the answer. Over TLS there is nothing of use to pass on.
 */
class AdbClient(
    private val host: String,
    private val port: Int,
    private val key: AdbKey,
    private val requireTls: Boolean = isTlsPort(port)
) : Closeable {

    companion object {
        /**
         * Whether adbd speaks TLS on [port]: every port but the classic one, on a phone that has
         * wireless debugging. The classic port is the one the system says adbd is on, or the one
         * the setting names, which is where this app has adbd listen and what is left to go by
         * where the property cannot be read.
         */
        private fun isTlsPort(port: Int): Boolean = EnvironmentUtils.isTlsSupported() &&
            port != EnvironmentUtils.getAdbTcpPort() && port != ShizukuSettings.getTcpPort()
    }

    private var socket: Socket? = null
    private var plainInputStream: DataInputStream? = null
    private var plainOutputStream: DataOutputStream? = null

    private var useTls = false

    /** Whether this connection upgraded to TLS, which is what the wireless port asks for. */
    internal val usesTls: Boolean get() = useTls

    private var tlsSocket: SSLSocket? = null
    private var tlsInputStream: DataInputStream? = null
    private var tlsOutputStream: DataOutputStream? = null

    private val inputStream get() = checkNotNull(if (useTls) tlsInputStream else plainInputStream) { "Not connected" }
    private val outputStream get() = checkNotNull(if (useTls) tlsOutputStream else plainOutputStream) { "Not connected" }

    fun connect() {
        // A retry starts from a plain socket. Left over from a failed TLS attempt, useTls and
        // the TLS streams would send the first command down the old, dead socket.
        close()

        // Assigned to the field before it is used: close() has to reach the same socket, and a
        // connection that fails halfway must not leave it open.
        val newSocket = Socket()
        socket = newSocket
        try {
            doConnect(newSocket)
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    private fun doConnect(newSocket: Socket) {
        newSocket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
        newSocket.soTimeout = READ_TIMEOUT_MS
        newSocket.tcpNoDelay = true
        plainInputStream = DataInputStream(newSocket.getInputStream())
        plainOutputStream = DataOutputStream(newSocket.getOutputStream())

        write(A_CNXN, A_VERSION, A_MAXDATA, "host::")

        var message = read()
        if (message.command == A_STLS) {
            if (!BuildUtils.atLeast29) {
                error("Connect to adb with TLS is not supported before Android 9")
            }
            write(A_STLS, A_STLS_VERSION, 0)

            val sslContext = key.sslContext
            val tls = sslContext.socketFactory.createSocket(newSocket, host, port, true) as SSLSocket
            // Saved before the handshake, so close() can reach it when the handshake fails.
            tlsSocket = tls
            tls.soTimeout = READ_TIMEOUT_MS
            tls.startHandshake()
            Log.d(TAG, "Handshake succeeded.")

            tlsInputStream = DataInputStream(tls.inputStream)
            tlsOutputStream = DataOutputStream(tls.outputStream)
            useTls = true

            message = read()
        } else if (requireTls) {
            error("the wireless debugging port did not ask for TLS")
        } else if (message.command == A_AUTH) {
            // Only the auth type is worth asking about, because the command was answered by the
            // branch this sits in. The guard that was here asked about both, and joined them with
            // &&: the command half could never be true inside a branch that had just matched it,
            // so the whole test was dead and any A_AUTH reply was signed - including one whose
            // arg0 was not the token request at all.
            if (message.arg0 != ADB_AUTH_TOKEN) error("not A_AUTH ADB_AUTH_TOKEN")
            // Anything else is not a challenge, and this key does not sign things it cannot name.
            if (message.data?.size != AUTH_TOKEN_SIZE) error("not an ADB auth token")
            write(A_AUTH, ADB_AUTH_SIGNATURE, 0, key.sign(message.data))

            message = read()
            if (message.command != A_CNXN) {
                write(A_AUTH, ADB_AUTH_RSAPUBLICKEY, 0, key.adbPublicKey)
                message = read()
            }
        }

        if (message.command != A_CNXN) error("not A_CNXN")
    }

    fun command(cmd: String, listener: ((ByteArray) -> Unit)? = null) {
        val localId = 1
        write(A_OPEN, localId, 0, cmd)

        var message = read()
        when (message.command) {
            A_OKAY -> {
                while (true) {
                    message = read()
                    val remoteId = message.arg0
                    if (message.command == A_WRTE) {
                        if (message.data_length > 0) {
                            listener?.invoke(message.data!!)
                        }
                        write(A_OKAY, localId, remoteId)
                    } else if (message.command == A_CLSE) {
                        write(A_CLSE, localId, remoteId)
                        break
                    } else {
                        error("not A_WRTE or A_CLSE")
                    }
                }
            }
            A_CLSE -> {
                val remoteId = message.arg0
                write(A_CLSE, localId, remoteId)
            }
            else -> {
                error("not A_OKAY or A_CLSE")
            }
        }
    }

    private fun write(command: Int, arg0: Int, arg1: Int, data: ByteArray? = null) = write(AdbMessage(command, arg0, arg1, data))

    private fun write(command: Int, arg0: Int, arg1: Int, data: String) = write(AdbMessage(command, arg0, arg1, data))

    private fun write(message: AdbMessage) {
        outputStream.write(message.toByteArray())
        outputStream.flush()
        Log.d(TAG, "write ${message.toStringShort()}")
    }

    private fun read(): AdbMessage {
        val buffer = ByteBuffer.allocate(AdbMessage.HEADER_LENGTH).order(ByteOrder.LITTLE_ENDIAN)

        inputStream.readFully(buffer.array(), 0, 24)

        val command = buffer.int
        val arg0 = buffer.int
        val arg1 = buffer.int
        val dataLength = buffer.int
        val checksum = buffer.int
        val magic = buffer.int
        require(command == (magic xor -0x1)) {
            "bad message header: cmd=$command magic=$magic"
        }
        require(dataLength in 0..MAX_PACKET_DATA) {
            "invalid adb payload length: $dataLength"
        }
        val data = ByteArray(dataLength)
        if (dataLength > 0) {
            inputStream.readFully(data, 0, dataLength)
        }
        val message = AdbMessage(command, arg0, arg1, dataLength, checksum, magic, data)
        message.validateOrThrow()
        Log.d(TAG, "read ${message.toStringShort()}")
        return message
    }

    override fun close() {
        runCatching { plainInputStream?.close() }
        plainInputStream = null
        runCatching { plainOutputStream?.close() }
        plainOutputStream = null
        runCatching { socket?.close() }
        socket = null

        // Not guarded by useTls: a socket created before a failed handshake never set the flag,
        // and it still has to be closed.
        runCatching { tlsInputStream?.close() }
        tlsInputStream = null
        runCatching { tlsOutputStream?.close() }
        tlsOutputStream = null
        runCatching { tlsSocket?.close() }
        tlsSocket = null
        useTls = false
    }
}