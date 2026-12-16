package app.ferry.net

import org.bouncycastle.crypto.CryptoException
import org.bouncycastle.crypto.agreement.jpake.JPAKEParticipant
import org.bouncycastle.crypto.agreement.jpake.JPAKEPrimeOrderGroups
import org.bouncycastle.crypto.agreement.jpake.JPAKERound1Payload
import org.bouncycastle.crypto.agreement.jpake.JPAKERound2Payload
import org.bouncycastle.crypto.agreement.jpake.JPAKERound3Payload
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.HKDFParameters
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.math.BigInteger
import java.net.Socket
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

enum class Role(val id: String) { SENDER("ferry-sender"), RECEIVER("ferry-receiver") }

/** What kind of secret the sender is proving it knows. */
enum class PairMode(val byte: Int) { QR('Q'.code), TYPED('C'.code) }

class HandshakeFailed(message: String) : IOException(message)

/** Message types inside the encrypted channel. */
object Frame {
    const val HELLO = 1      // sender → receiver: what's coming (JSON)
    const val HELLO_ACK = 2  // receiver → sender: pre-flight result (JSON)
    const val DEPART = 3     // sender → receiver: Pip just left, arrive in N ms
    const val START = 4      // sender → receiver: user tapped start
    const val DATA = 5       // tar bytes
    const val END = 6        // sender → receiver: manifest JSON, no more data
    const val RESULT = 7     // receiver → sender: verification report JSON
    const val CANCEL = 8
    const val PING = 9
    const val PONG = 10
}

class Incoming(val type: Int, val buffer: ByteArray, val offset: Int, val length: Int) {
    fun bytes(): ByteArray = buffer.copyOfRange(offset, offset + length)
    fun text(): String = String(buffer, offset, length, Charsets.UTF_8)
}

/**
 * J-PAKE over the raw socket, then AES-256-GCM frames with a separate key and
 * nonce counter per direction. Frames are length-prefixed: [u32 len][ciphertext+tag].
 */
class SecureChannel private constructor(
    private val socket: Socket,
    private val input: DataInputStream,
    private val output: DataOutputStream,
    sendKey: ByteArray,
    recvKey: ByteArray,
    val sasWords: Pair<String, String>,
    private val role: Role,
    /** Shared secret from J-PAKE. Never sent; used to key the extra data connections. */
    private val master: ByteArray,
) : AutoCloseable {

    private val sendKeySpec = SecretKeySpec(sendKey, "AES")
    private val recvKeySpec = SecretKeySpec(recvKey, "AES")
    private val sendCipher = Cipher.getInstance("AES/GCM/NoPadding")
    private val recvCipher = Cipher.getInstance("AES/GCM/NoPadding")
    private var sendCounter = 0L
    private var recvCounter = 0L
    private val sendLock = Any()
    private val plainBuf = ByteArray(MAX_FRAME + 1)
    private val cipherBuf = ByteArray(MAX_FRAME + 1 + 16)
    private val recvCipherBuf = ByteArray(MAX_FRAME + 1 + 16)
    private val recvPlainBuf = ByteArray(MAX_FRAME + 1 + 16)

    fun send(type: Int, payload: ByteArray = EMPTY, off: Int = 0, len: Int = payload.size) {
        require(len <= MAX_FRAME)
        synchronized(sendLock) {
            plainBuf[0] = type.toByte()
            System.arraycopy(payload, off, plainBuf, 1, len)
            sendCipher.init(Cipher.ENCRYPT_MODE, sendKeySpec, GCMParameterSpec(128, nonce(sendCounter++)))
            val n = sendCipher.doFinal(plainBuf, 0, len + 1, cipherBuf, 0)
            output.writeInt(n)
            output.write(cipherBuf, 0, n)
            if (type != Frame.DATA) output.flush()
        }
    }

    fun flush() = synchronized(sendLock) { output.flush() }

    /** Reads one frame. The returned payload buffer is reused by the next call. */
    fun receive(): Incoming {
        val n = input.readInt()
        if (n < 17 || n > MAX_FRAME + 1 + 16) throw IOException("Bad frame")
        input.readFully(recvCipherBuf, 0, n)
        recvCipher.init(Cipher.DECRYPT_MODE, recvKeySpec, GCMParameterSpec(128, nonce(recvCounter++)))
        // Throws AEADBadTagException if anything was changed in transit.
        val m = recvCipher.doFinal(recvCipherBuf, 0, n, recvPlainBuf, 0)
        return Incoming(recvPlainBuf[0].toInt(), recvPlainBuf, 1, m - 1)
    }

    fun setReadTimeout(ms: Int) { socket.soTimeout = ms }

    val remoteAddress: java.net.InetAddress get() = socket.inetAddress
    val remotePort: Int get() = socket.port

    /**
     * Sender: opens extra data connection [index] alongside this one. It carries no
     * handshake of its own: both sides derive its keys from the J-PAKE secret, and the
     * header proves it belongs to this session. A stranger can connect, but can't send
     * a single frame that decrypts.
     */
    fun openData(socket: Socket, index: Int): SecureChannel {
        check(role == Role.SENDER)
        val (din, dout) = streams(socket)
        dout.write(DATA_MAGIC)
        dout.write(hkdf(master, "ferry v1 session", 16))
        dout.writeByte(index)
        dout.flush()
        return dataChannel(socket, din, dout, index)
    }

    /** Receiver: checks an incoming data connection's header. Returns its index and channel. */
    fun acceptData(socket: Socket): Pair<Int, SecureChannel> {
        check(role == Role.RECEIVER)
        val (din, dout) = streams(socket)
        socket.soTimeout = 10_000
        val magic = ByteArray(4).also { din.readFully(it) }
        val session = ByteArray(16).also { din.readFully(it) }
        val index = din.readUnsignedByte()
        if (!magic.contentEquals(DATA_MAGIC) || !java.security.MessageDigest.isEqual(session, hkdf(master, "ferry v1 session", 16)) || index >= MAX_STREAMS) {
            throw HandshakeFailed("Not part of this transfer")
        }
        socket.soTimeout = 0
        return index to dataChannel(socket, din, dout, index)
    }

    private fun dataChannel(socket: Socket, din: DataInputStream, dout: DataOutputStream, index: Int): SecureChannel {
        val s2r = hkdf(master, "ferry v1 data $index sender->receiver", 32)
        val r2s = hkdf(master, "ferry v1 data $index receiver->sender", 32)
        val (send, recv) = if (role == Role.SENDER) s2r to r2s else r2s to s2r
        return SecureChannel(socket, din, dout, send, recv, sasWords, role, master)
    }

    override fun close() {
        runCatching { socket.close() }
    }

    private fun nonce(counter: Long): ByteArray {
        val n = ByteArray(12)
        for (i in 0 until 8) n[4 + i] = (counter ushr (56 - 8 * i)).toByte()
        return n
    }

    companion object {
        const val MAX_FRAME = 256 * 1024
        private val EMPTY = ByteArray(0)
        const val MAX_STREAMS = 8
        private val MAGIC = byteArrayOf('F'.code.toByte(), 'R'.code.toByte(), 'Y'.code.toByte(), 1)
        private val DATA_MAGIC = byteArrayOf('F'.code.toByte(), 'R'.code.toByte(), 'D'.code.toByte(), 1)

        /** Sender side: says which secret it holds, then runs J-PAKE. */
        fun connect(socket: Socket, mode: PairMode, password: String): SecureChannel {
            val (din, dout) = streams(socket)
            dout.write(MAGIC)
            dout.writeByte(mode.byte)
            dout.flush()
            return handshake(socket, din, dout, Role.SENDER, password)
        }

        /** Receiver side: reads the mode and picks the matching secret. */
        fun accept(socket: Socket, passwordFor: (PairMode) -> String?): SecureChannel {
            val (din, dout) = streams(socket)
            socket.soTimeout = 15_000
            val magic = ByteArray(4)
            din.readFully(magic)
            if (!magic.contentEquals(MAGIC)) throw HandshakeFailed("Not a Ferry phone")
            val modeByte = din.readUnsignedByte()
            val mode = PairMode.entries.firstOrNull { it.byte == modeByte } ?: throw HandshakeFailed("Unknown mode")
            val password = passwordFor(mode) ?: throw HandshakeFailed("That code has expired")
            val ch = handshake(socket, din, dout, Role.RECEIVER, password)
            socket.soTimeout = 0
            return ch
        }

        internal fun streams(socket: Socket): Pair<DataInputStream, DataOutputStream> {
            socket.tcpNoDelay = true
            // Big socket buffers keep the Wi‑Fi link full while the other end is busy writing to storage.
            socket.receiveBufferSize = 4 shl 20
            socket.sendBufferSize = 4 shl 20
            return DataInputStream(BufferedInputStream(socket.getInputStream(), 1 shl 18)) to
                DataOutputStream(BufferedOutputStream(socket.getOutputStream(), 1 shl 18))
        }

        private fun handshake(socket: Socket, din: DataInputStream, dout: DataOutputStream, role: Role, password: String): SecureChannel {
            val other = if (role == Role.SENDER) Role.RECEIVER else Role.SENDER
            val me = JPAKEParticipant(role.id, password.toCharArray(), JPAKEPrimeOrderGroups.NIST_3072, SHA256Digest(), SecureRandom())
            try {
                // Round 1
                val r1 = me.createRound1PayloadToSend()
                dout.writeUTF(r1.participantId); writeBig(dout, r1.gx1); writeBig(dout, r1.gx2)
                writeBigs(dout, r1.knowledgeProofForX1); writeBigs(dout, r1.knowledgeProofForX2); dout.flush()
                val p1 = JPAKERound1Payload(din.readUTF(), readBig(din), readBig(din), readBigs(din), readBigs(din))
                if (p1.participantId != other.id) throw HandshakeFailed("Unexpected peer")
                me.validateRound1PayloadReceived(p1)

                // Round 2
                val r2 = me.createRound2PayloadToSend()
                dout.writeUTF(r2.participantId); writeBig(dout, r2.a); writeBigs(dout, r2.knowledgeProofForX2s); dout.flush()
                me.validateRound2PayloadReceived(JPAKERound2Payload(din.readUTF(), readBig(din), readBigs(din)))

                // Key confirmation: fails here if the passwords differ.
                val keying = me.calculateKeyingMaterial()
                val r3 = me.createRound3PayloadToSend(keying)
                dout.writeUTF(r3.participantId); writeBig(dout, r3.macTag); dout.flush()
                me.validateRound3PayloadReceived(JPAKERound3Payload(din.readUTF(), readBig(din)), keying)

                val ikm = keying.toByteArray()
                val s2r = hkdf(ikm, "ferry v1 sender->receiver", 32)
                val r2s = hkdf(ikm, "ferry v1 receiver->sender", 32)
                val sas = hkdf(ikm, "ferry v1 words", 2)
                val (sendKey, recvKey) = if (role == Role.SENDER) s2r to r2s else r2s to s2r
                return SecureChannel(socket, din, dout, sendKey, recvKey, Pairing.sasWords(sas), role, hkdf(ikm, "ferry v1 master", 32))
            } catch (e: CryptoException) {
                throw HandshakeFailed("The code didn't match")
            } catch (e: EOFException) {
                throw HandshakeFailed("The code didn't match")
            }
        }

        internal fun hkdf(ikm: ByteArray, info: String, len: Int): ByteArray {
            val g = HKDFBytesGenerator(SHA256Digest())
            g.init(HKDFParameters(ikm, null, info.toByteArray()))
            return ByteArray(len).also { g.generateBytes(it, 0, len) }
        }

        private fun writeBig(out: DataOutputStream, v: BigInteger) {
            val b = v.toByteArray()
            out.writeShort(b.size); out.write(b)
        }

        private fun readBig(input: DataInputStream): BigInteger {
            val n = input.readUnsignedShort()
            if (n == 0 || n > 1024) throw HandshakeFailed("Bad handshake")
            return BigInteger(ByteArray(n).also { input.readFully(it) })
        }

        private fun writeBigs(out: DataOutputStream, v: Array<BigInteger>) {
            out.writeByte(v.size); v.forEach { writeBig(out, it) }
        }

        private fun readBigs(input: DataInputStream): Array<BigInteger> {
            val n = input.readUnsignedByte()
            if (n > 4) throw HandshakeFailed("Bad handshake")
            return Array(n) { readBig(input) }
        }
    }
}
